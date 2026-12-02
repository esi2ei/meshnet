#!/usr/bin/env python3
"""End-to-end control-plane integration test against ephemeral SQLite and P-256 clients."""
from __future__ import annotations
import base64, hashlib, hmac, json, os, secrets, socket, sys, tempfile, threading, time, unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'infra'/'control-plane'))
import db as db_module
import server as api


def b64u(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode().rstrip('=')

def b58(raw: bytes) -> str:
    alphabet='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
    n=int.from_bytes(raw,'big'); out=''
    while n: n,r=divmod(n,58); out=alphabet[r]+out
    return '1'*(len(raw)-len(raw.lstrip(b'\0')))+(out or ('1' if not raw else ''))

class SignedClient:
    def __init__(self, base: str):
        self.base=base
        self.private=ec.generate_private_key(ec.SECP256R1())
        self.der=self.private.public_key().public_bytes(serialization.Encoding.DER,serialization.PublicFormat.SubjectPublicKeyInfo)
        self.public=b64u(self.der)
        self.device=b64u(hashlib.sha256(self.der).digest()[:16])
    def request(self, method, path, data=None, enrollment_token=None, expected=200, nonce=None, timestamp=None):
        body=json.dumps(data or {},separators=(',',':'),sort_keys=True).encode() if method in ('POST','PUT','DELETE') and data is not None else b''
        headers={'Accept':'application/json','Content-Type':'application/json'}
        if enrollment_token is not None:
            headers['Authorization']='Bearer '+enrollment_token
        else:
            ts=str(int(time.time())) if timestamp is None else str(timestamp); nonce=nonce or b64u(secrets.token_bytes(24)); digest=hashlib.sha256(body).hexdigest()
            payload=f'v1\n{ts}\n{nonce}\n{method}\n{path}\n{digest}'.encode()
            signature=self.private.sign(b'meshnet-detached-v1|meshnet.api.request.v1|'+payload,ec.ECDSA(hashes.SHA256()))
            headers.update({'X-Mesh-Device':self.device,'X-Mesh-Timestamp':ts,'X-Mesh-Nonce':nonce,'X-Mesh-Signature':b64u(signature)})
        req=Request(self.base+path,data=body if method in ('POST','PUT','DELETE') else None,method=method,headers=headers)
        try:
            with urlopen(req,timeout=5) as response: status=response.status; raw=response.read()
        except HTTPError as exc: status=exc.code; raw=exc.read()
        if status!=expected: raise AssertionError(f'{method} {path}: expected {expected}, got {status}: {raw[:500]!r}')
        return json.loads(raw or b'{}')
    def enroll(self, token, expected=201):
        return self.request('POST','/v1/devices/enroll',
            {'deviceId':self.device,'publicKey':self.public},enrollment_token=token,expected=expected)
    def sign_detached(self, domain: str, payload: bytes) -> str:
        signed=b'meshnet-detached-v1|'+domain.encode('ascii')+b'|'+payload
        return b64u(self.private.sign(signed,ec.ECDSA(hashes.SHA256())))


def signed_message_mutation(client: SignedClient, group_id: str, message_id: str,
                            kind: str, expected_revision: int, ciphertext: str | None = None,
                            expected_status: int = 200):
    """Build the detached author signature required by the message mutation API."""
    created_at_ms = int(time.time() * 1000)
    revision = expected_revision + 1
    canonical = "|".join((
        "meshnet.message.mutation.v1", group_id, message_id, client.device,
        str(revision), kind, str(created_at_ms)
    )).encode("utf-8")
    signed_bytes = b"meshnet-detached-v1|meshnet.message.mutation.v1|" + canonical
    signature = client.private.sign(signed_bytes, ec.ECDSA(hashes.SHA256()))
    data = {
        "kind": kind,
        "expectedRevision": expected_revision,
        "actorId": client.device,
        "revision": revision,
        "createdAtMs": created_at_ms,
        "mutationSignature": b64u(signature),
    }
    if ciphertext is not None:
        data["ciphertext"] = ciphertext
    return client.request(
        "POST", f"/v1/groups/{group_id}/messages/{message_id}/mutations",
        data, expected=expected_status
    )


def issue_enrollment_token(base, ttl=900):
    body=json.dumps({'ttlSeconds':ttl},separators=(',',':'),sort_keys=True).encode()
    req=Request(base+'/internal/enrollment-tokens',data=body,method='POST',
        headers={'Authorization':'Bearer '+os.environ['MESHNET_ENROLLMENT_SECRET'],'Content-Type':'application/json'})
    with urlopen(req,timeout=5) as response:
        return json.loads(response.read())['token']



def signed_prekey_signature(client: SignedClient, key_id: int, public_key: bytes, ed25519_public_key: bytes) -> str:
    payload=(b"meshnet-prekey-v1\n"+client.device.encode("ascii")+b"\n"+
             str(key_id).encode("ascii")+b"\n"+public_key+b"\n"+ed25519_public_key)
    signature=client.private.sign(
        b"meshnet-detached-v1|meshnet.signed-prekey.v1|"+payload,
        ec.ECDSA(hashes.SHA256()))
    return b64u(signature)

def signed_one_time_prekey_signature(client: SignedClient, key_id: int, public_key: bytes) -> str:
    payload=(b"meshnet-otk-v1\n"+client.device.encode("ascii")+b"\n"+
             str(key_id).encode("ascii")+b"\n"+public_key)
    signature=client.private.sign(
        b"meshnet-detached-v1|meshnet.one-time-prekey.v1|"+payload,
        ec.ECDSA(hashes.SHA256()))
    return b64u(signature)


class WebSocketTestPeer:
    """Minimal RFC6455 client for the control-plane signalling integration test."""
    def __init__(self, client: SignedClient, group_id: str, room_id: str, expected_status=101):
        self.sock=socket.create_connection(("127.0.0.1", int(client.base.rsplit(":",1)[1])), timeout=5)
        self.sock.settimeout(5)
        self.path=f"/v1/groups/{group_id}/calls/{room_id}/signal"
        key=base64.b64encode(secrets.token_bytes(16)).decode("ascii")
        timestamp=str(int(time.time())); nonce=b64u(secrets.token_bytes(24))
        payload=api.request_signing_payload(timestamp,nonce,"GET",self.path,b"")
        signature=client.private.sign(b"meshnet-detached-v1|meshnet.api.request.v1|"+payload,ec.ECDSA(hashes.SHA256()))
        headers={
            "Host":f"127.0.0.1:{client.base.rsplit(':',1)[1]}",
            "Upgrade":"websocket","Connection":"Upgrade","Sec-WebSocket-Key":key,"Sec-WebSocket-Version":"13",
            "X-Mesh-Device":client.device,"X-Mesh-Timestamp":timestamp,"X-Mesh-Nonce":nonce,"X-Mesh-Signature":b64u(signature),
        }
        raw=(f"GET {self.path} HTTP/1.1\r\n"+"".join(f"{k}: {v}\r\n" for k,v in headers.items())+"\r\n").encode("ascii")
        self.sock.sendall(raw)
        response=bytearray()
        while b"\r\n\r\n" not in response and len(response)<8192:
            chunk=self.sock.recv(2048)
            if not chunk: break
            response.extend(chunk)
        status=int(bytes(response).split(b" ",2)[1])
        if status != expected_status:
            self.sock.close()
            raise AssertionError(f"WebSocket expected HTTP {expected_status}, got {status}: {bytes(response[:500])!r}")

    def send(self, payload):
        raw=json.dumps(payload,separators=(",",":"),sort_keys=True).encode()
        mask=secrets.token_bytes(4); length=len(raw)
        if length<126: header=bytes([0x81,0x80|length])
        elif length<=65535: header=bytes([0x81,0x80|126])+length.to_bytes(2,"big")
        else: header=bytes([0x81,0x80|127])+length.to_bytes(8,"big")
        self.sock.sendall(header+mask+bytes(value^mask[i%4] for i,value in enumerate(raw)))

    def recv(self):
        first=self._read_exact(2)
        if not first: return None
        opcode=first[0]&0x0f; length=first[1]&0x7f
        if length==126: length=int.from_bytes(self._read_exact(2),"big")
        elif length==127: length=int.from_bytes(self._read_exact(8),"big")
        payload=self._read_exact(length)
        if opcode==8: return None
        if opcode==9:
            self.sock.sendall(bytes([0x8a,len(payload)])+payload)
            return self.recv()
        if opcode!=1: return self.recv()
        return json.loads(payload.decode())

    def _read_exact(self, count):
        chunks=bytearray()
        while len(chunks)<count:
            try: part=self.sock.recv(count-len(chunks))
            except (ConnectionResetError, socket.timeout): return b""
            if not part: return b""
            chunks.extend(part)
        return bytes(chunks)

    def close(self):
        try: self.sock.close()
        except OSError: pass


class ControlPlaneIntegrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp=tempfile.TemporaryDirectory(prefix='meshnet-api-test-')
        secret=lambda:secrets.token_urlsafe(48)
        os.environ.update({
          'DATABASE_URL':'sqlite:///'+str(Path(cls.tmp.name)/'test.sqlite3'),
          'MESHNET_ENROLLMENT_SECRET':secret(), 'MESHNET_TURN_SHARED_SECRET':secret(),
          'MESHNET_TURN_HOST':'turn.test.invalid','MESHNET_TURN_TLS_ENABLED':'true',
          'MESHNET_GATEWAY_ENABLED':'true','MESHNET_GATEWAY_TOKEN_SECRET':secret(),
          'MESHNET_GATEWAY_INGEST_SECRET':secret(),'MESHNET_GATEWAY_SESSION_MAX_BYTES':'1000000',
          'MESHNET_GATEWAY_TOKEN_TTL':'300','MESHNET_GATEWAY_HOST':'proxy.test.invalid',
          'MESHNET_GATEWAY_PORT':'3128','MESHNET_SETTLEMENT_INGEST_SECRET':secret(),
          'MESHNET_ESCROW_PROGRAM_ID':'MeshNetEscrowTestProgram11111111111111111111111',
          'MESHNET_ESCROW_USDC_MINT':'TestUsdcMint111111111111111111111111111111111',
        })
        api.DB=db_module.Database(os.environ['DATABASE_URL']); api.DB.initialize()
        cls.httpd=api.Server(('127.0.0.1',0),api.Handler)
        cls.thread=threading.Thread(target=cls.httpd.serve_forever,daemon=True); cls.thread.start()
        cls.base=f'http://127.0.0.1:{cls.httpd.server_address[1]}'
    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown(); cls.httpd.server_close(); cls.thread.join(timeout=2); cls.tmp.cleanup()

    def test_end_to_end_service_paths(self):
        owner,member2,member3,outsider=(SignedClient(self.base) for _ in range(4))
        for client in (owner,member2,member3,outsider):
            token=issue_enrollment_token(self.base)
            token_hash=hashlib.sha256(token.encode()).hexdigest()
            self.assertEqual(client.enroll(token)['state'],'ACTIVE')
            with api.DB.session() as conn:
                stored=api.DB.fetchone(conn,"SELECT token_hash FROM enrollment_tokens WHERE token_hash=?",(token_hash,))
            self.assertIsNotNone(stored)
            self.assertNotEqual(stored['token_hash'],token)
        # An invite is bound to one registration and cannot be replayed for another device.
        one_time=issue_enrollment_token(self.base)
        self.assertEqual(SignedClient(self.base).enroll(one_time)['state'],'ACTIVE')
        replay=SignedClient(self.base).enroll(one_time,expected=401)
        self.assertIn('already used',replay['error'])
        expired=issue_enrollment_token(self.base)
        expired_hash=hashlib.sha256(expired.encode()).hexdigest()
        with api.DB.session(write=True) as conn:
            api.DB.execute(conn,"UPDATE enrollment_tokens SET expires_at=? WHERE token_hash=?",(int(time.time())-1,expired_hash))
        self.assertIn('expired',SignedClient(self.base).enroll(expired,expected=401)['error'])
        group='testGroup_01'
        self.assertEqual(owner.request('POST','/v1/groups',{'groupId':group,'quorumPercent':67},expected=201)['owner'],owner.device)
        owner.request('POST',f'/v1/groups/{group}/members/{member2.device}',{'role':'arbitrator'})
        owner.request('POST',f'/v1/groups/{group}/members/{member3.device}',{'role':'arbitrator'})
        members=owner.request('GET',f'/v1/groups/{group}/members')['members']
        self.assertEqual({item['deviceId'] for item in members},{owner.device,member2.device,member3.device})
        public_keys={item['deviceId']:item['publicKey'] for item in members}
        self.assertEqual(public_keys,{owner.device:owner.public,member2.device:member2.public,member3.device:member3.public})
        self.assertEqual(outsider.request('GET',f'/v1/groups/{group}/members',expected=403)['error'],'active group membership required')
        owner.request('DELETE',f'/v1/groups/{group}/members/{member3.device}')
        members=owner.request('GET',f'/v1/groups/{group}/members')['members']
        self.assertNotIn(member3.device,{item['deviceId'] for item in members})
        owner.request('POST',f'/v1/groups/{group}/members/{member3.device}',{'role':'arbitrator'})

        # Signed-prekey publication and atomic one-time-key consumption.
        spk=secrets.token_bytes(32); edkey=secrets.token_bytes(32)
        forged={'signedPreKey':{'keyId':1,'publicKey':b64u(spk),'ed25519PublicKey':b64u(edkey),'signature':b64u(secrets.token_bytes(64))},
                'oneTimePreKeys':[{'keyId':7,'publicKey':b64u(otk := secrets.token_bytes(32)),
                                  'signature':signed_one_time_prekey_signature(member2,7,otk)}]}
        member2.request('PUT',f'/v1/devices/{member2.device}/prekeys',forged,expected=403)
        valid={'signedPreKey':{'keyId':1,'publicKey':b64u(spk),'ed25519PublicKey':b64u(edkey),
                               'signature':signed_prekey_signature(member2,1,spk,edkey)},
               'oneTimePreKeys':[{'keyId':7,'publicKey':b64u(otk := secrets.token_bytes(32)),
                                'signature':signed_one_time_prekey_signature(member2,7,otk)}]}
        member2.request('PUT',f'/v1/devices/{member2.device}/prekeys',valid)
        self_status=member2.request('GET',f'/v1/devices/{member2.device}/prekey-status')
        self.assertEqual(self_status['unconsumedOneTimePrekeys'],1)
        denied_status=owner.request('GET',f'/v1/devices/{member2.device}/prekey-status',expected=403)
        public_bundle=owner.request('GET',f'/v1/groups/{group}/devices/{member2.device}/identity-bundle')
        self.assertEqual(public_bundle['deviceId'],member2.device)
        self.assertEqual(public_bundle['signedPreKey']['ed25519PublicKey'],b64u(edkey))
        owner.request('GET',f'/v1/groups/{group}/devices/{member2.device}/identity-bundle')
        unchanged=member2.request('GET',f'/v1/devices/{member2.device}/prekey-status')
        self.assertEqual(unchanged['unconsumedOneTimePrekeys'],1)
        first=owner.request('GET',f'/v1/groups/{group}/devices/{member2.device}/prekey-bundle')
        second=owner.request('GET',f'/v1/groups/{group}/devices/{member2.device}/prekey-bundle')
        self.assertIsNotNone(first['oneTimePreKey']); self.assertIsNone(second['oneTimePreKey'])
        self.assertEqual(first['signedPreKey']['ed25519PublicKey'], b64u(edkey))
        self.assertEqual(first['signedPreKey']['devicePublicKey'], member2.public)

        # Ciphertext persistence, edit CAS, delete and event stream.
        message='message_0001'; cipher=b64u(b'ciphertext-one')
        owner.request('POST',f'/v1/groups/{group}/messages',{'messageId':message,'ciphertext':cipher},expected=201)
        edited=b64u(b'ciphertext-two')
        signed_message_mutation(owner, group, message, 'EDIT', 1, edited)
        signed_message_mutation(owner, group, message, 'DELETE', 2)
        owner.request('GET',f'/v1/groups/{group}/events?after=0')
        signed_message_mutation(owner, group, message, 'EDIT', 2, edited, expected_status=410)

        # Frozen roster / immutable votes / deterministic governance result.
        # The arbitration panel and the dispute parties are separate frozen identities.
        owner.request('POST',f'/v1/groups/{group}/members/{outsider.device}',{'role':'member'})
        proposal='proposal_01'
        owner.request('POST',f'/v1/groups/{group}/proposals',{
            'proposalId':proposal,'kind':'ARBITRATION','title':'Resolve test dispute',
            'payloadHash':hashlib.sha256(b'dispute').hexdigest(),'endsAt':int(time.time())+3600,
            'arbitrators':[owner.device,member2.device,member3.device],
            'casePartyIds':[outsider.device],'quorumPercent':67},expected=201)
        owner.request('POST',f'/v1/groups/{group}/proposals/{proposal}/votes',{'choice':'YES'})
        member2.request('POST',f'/v1/groups/{group}/proposals/{proposal}/votes',{'choice':'YES'})
        result=member3.request('POST',f'/v1/groups/{group}/proposals/{proposal}/votes',{'choice':'NO'})
        self.assertEqual(result['status'],'APPROVED')
        member3.request('POST',f'/v1/groups/{group}/proposals/{proposal}/votes',{'choice':'YES'},expected=409)

        # Ephemeral TURN credentials match Coturn's documented REST HMAC convention.
        turn=owner.request('POST',f'/v1/groups/{group}/turn-credentials',{})['iceServers'][0]
        expected=base64.b64encode(hmac.new(os.environ['MESHNET_TURN_SHARED_SECRET'].encode(),turn['username'].encode(),hashlib.sha1).digest()).decode()
        self.assertEqual(turn['credential'],expected); self.assertTrue(any(u.startswith('turns:') for u in turn['urls']))

        # Group-level quota, single-use proxy token, monotonic usage and terminal finish.
        owner.request('POST',f'/v1/groups/{group}/gateway/config',{'enabled':True,'dailyQuotaBytes':2000000})
        gateway=owner.request('POST',f'/v1/groups/{group}/gateway/credentials',{})
        payload_part,signature_part=gateway['token'].split('.')
        token_payload=json.loads(base64.urlsafe_b64decode(payload_part+'='*((4-len(payload_part)%4)%4)))
        self.assertEqual(token_payload['maxBytes'],1000000)
        self.assertEqual(gateway['proxy'],'proxy.test.invalid:3128')
        def internal(path,data):
            body=json.dumps(data,separators=(',',':'),sort_keys=True).encode()
            sig=hmac.new(os.environ['MESHNET_GATEWAY_INGEST_SECRET'].encode(),body,hashlib.sha256).hexdigest()
            req=Request(self.base+path,data=body,method='POST',headers={'Content-Type':'application/json','X-Gateway-Signature':sig})
            with urlopen(req,timeout=5) as resp:return json.loads(resp.read())
        sid=token_payload['sid']
        internal('/internal/gateway/claim',{'sessionId':sid,'groupId':group,'deviceId':owner.device})
        with self.assertRaises(HTTPError):
            body=json.dumps({'sessionId':sid,'groupId':group,'deviceId':owner.device},separators=(',',':'),sort_keys=True).encode()
            sig=hmac.new(os.environ['MESHNET_GATEWAY_INGEST_SECRET'].encode(),body,hashlib.sha256).hexdigest()
            req=Request(self.base+'/internal/gateway/claim',data=body,method='POST',headers={'X-Gateway-Signature':sig})
            urlopen(req,timeout=5)
        internal('/internal/gateway/usage',{'sessionId':sid,'groupId':group,'deviceId':owner.device,'sequence':1,'bytesUp':100,'bytesDown':200,'finished':False})
        terminal=internal('/internal/gateway/usage',{'sessionId':sid,'groupId':group,'deviceId':owner.device,'sequence':2,'bytesUp':150,'bytesDown':400,'finished':True})
        self.assertEqual(terminal['totalBytes'],550); self.assertTrue(terminal['finished'])
        duplicate=internal('/internal/gateway/usage',{'sessionId':sid,'groupId':group,'deviceId':owner.device,'sequence':2,'bytesUp':150,'bytesDown':400,'finished':True})
        self.assertTrue(duplicate['idempotent'])

        # Finalized event ingestion is authenticated, bound to the configured program/mint and immutable.
        program,mint,order,tx=map(b58,(secrets.token_bytes(32),secrets.token_bytes(32),secrets.token_bytes(32),secrets.token_bytes(64)))
        os.environ['MESHNET_ESCROW_PROGRAM_ID']=program; os.environ['MESHNET_ESCROW_USDC_MINT']=mint
        payload={'programId':program,'mint':mint,'orderPda':order,'txSignature':tx,'status':'RELEASED','amountBaseUnits':1234567,'slot':123,'blockTime':int(time.time())}
        body=json.dumps(payload,separators=(',',':'),sort_keys=True).encode()
        sig=hmac.new(os.environ['MESHNET_SETTLEMENT_INGEST_SECRET'].encode(),body,hashlib.sha256).hexdigest()
        req=Request(self.base+'/internal/solana/settlement',data=body,method='POST',headers={'X-Settlement-Signature':sig})
        with urlopen(req,timeout=5) as response:self.assertTrue(json.loads(response.read())['accepted'])
        status=owner.request('GET',f'/v1/settlements/{order}')
        self.assertEqual(status['status'],'RELEASED')


    def test_signed_request_replay_and_group_membership_revocation(self):
        owner, outsider = SignedClient(self.base), SignedClient(self.base)
        for client in (owner, outsider):
            client.enroll(issue_enrollment_token(self.base))
        group = "secureGroup_01"
        create = {"groupId": group, "quorumPercent": 50}
        timestamp = int(time.time())
        nonce = b64u(secrets.token_bytes(24))
        owner.request("POST", "/v1/groups", create, expected=201, nonce=nonce, timestamp=timestamp)
        owner.request("POST", "/v1/groups", create, expected=409, nonce=nonce, timestamp=timestamp)
        outsider.request("GET", f"/v1/groups/{group}/events?after=0", expected=403)
        outsider.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "unauth_msg_01", "ciphertext": b64u(b"not-authorized")
        }, expected=403)

        member = SignedClient(self.base)
        member.enroll(issue_enrollment_token(self.base))
        owner.request("POST", f"/v1/groups/{group}/members/{member.device}", {"role": "member"})
        member.request("GET", f"/v1/groups/{group}/events?after=0")
        owner.request("DELETE", f"/v1/groups/{group}/members/{member.device}", {}, expected=200)
        member.request("GET", f"/v1/groups/{group}/events?after=0", expected=403)
        member.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "revoked_msg_01", "ciphertext": b64u(b"revoked")
        }, expected=403)


    def test_new_or_rejoined_member_cannot_fetch_pre_membership_events(self):
        owner, late = SignedClient(self.base), SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base))
        late.enroll(issue_enrollment_token(self.base))
        group = "membershipFence_01"
        owner.request("POST", "/v1/groups", {"groupId": group, "quorumPercent": 50}, expected=201)

        owner.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "before_join_01", "ciphertext": b64u(b"historical ciphertext")
        }, expected=201)
        historical = owner.request("GET", f"/v1/groups/{group}/events?after=0")["events"]
        self.assertTrue(historical)
        previous_sequence = max(int(event["seq"]) for event in historical)

        owner.request("POST", f"/v1/groups/{group}/members/{late.device}", {"role": "member"})
        member = next(row for row in owner.request("GET", f"/v1/groups/{group}/members")["members"]
                      if row["deviceId"] == late.device)
        self.assertGreaterEqual(member["joinedAfterSeq"], previous_sequence)
        self.assertEqual(late.request("GET", f"/v1/groups/{group}/events?after=0")["events"], [])

        owner.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "after_join_01", "ciphertext": b64u(b"new member may see this")
        }, expected=201)
        visible = late.request("GET", f"/v1/groups/{group}/events?after=0")["events"]
        self.assertEqual([row["message_id"] for row in visible], ["after_join_01"])

        owner.request("DELETE", f"/v1/groups/{group}/members/{late.device}", {}, expected=200)
        owner.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "during_absence_01", "ciphertext": b64u(b"not visible after rejoin")
        }, expected=201)
        owner.request("POST", f"/v1/groups/{group}/members/{late.device}", {"role": "member"})
        rejoined = next(row for row in owner.request("GET", f"/v1/groups/{group}/members")["members"]
                        if row["deviceId"] == late.device)
        self.assertGreater(rejoined["joinedAfterSeq"], member["joinedAfterSeq"])
        self.assertEqual(late.request("GET", f"/v1/groups/{group}/events?after=0")["events"], [])
        owner.request("POST", f"/v1/groups/{group}/messages", {
            "messageId": "after_rejoin_01", "ciphertext": b64u(b"fresh membership only")
        }, expected=201)
        rejoin_visible = late.request("GET", f"/v1/groups/{group}/events?after=0")["events"]
        self.assertEqual([row["message_id"] for row in rejoin_visible], ["after_rejoin_01"])

    def test_enrollment_invite_is_single_consumer_under_concurrency(self):
        token = issue_enrollment_token(self.base)
        clients = [SignedClient(self.base) for _ in range(8)]
        start = threading.Barrier(len(clients))
        outcomes = []
        lock = threading.Lock()

        def consume(client):
            body=json.dumps({"deviceId":client.device,"publicKey":client.public},separators=(",",":"),sort_keys=True).encode()
            req=Request(self.base+"/v1/devices/enroll",data=body,method="POST",headers={
                "Authorization":"Bearer "+token,"Content-Type":"application/json"})
            start.wait(timeout=5)
            try:
                with urlopen(req,timeout=10) as response:
                    result=(response.status,json.loads(response.read()))
            except HTTPError as exc:
                result=(exc.code,json.loads(exc.read() or b"{}"))
            with lock: outcomes.append(result)

        threads=[threading.Thread(target=consume,args=(client,)) for client in clients]
        for thread in threads: thread.start()
        for thread in threads: thread.join(timeout=15)
        self.assertTrue(all(not thread.is_alive() for thread in threads), "invite consumers did not finish")
        self.assertEqual([status for status,_ in outcomes].count(201),1,outcomes)
        self.assertEqual([status for status,_ in outcomes].count(401),7,outcomes)

    def test_prekey_bundle_one_time_key_is_consumed_once_under_concurrency(self):
        owner, recipient, second = SignedClient(self.base), SignedClient(self.base), SignedClient(self.base)
        for client in (owner, recipient, second): client.enroll(issue_enrollment_token(self.base))
        group="prekeyRace_01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        owner.request("POST",f"/v1/groups/{group}/members/{recipient.device}",{"role":"member"})
        owner.request("POST",f"/v1/groups/{group}/members/{second.device}",{"role":"member"})
        spk=secrets.token_bytes(32); edkey=secrets.token_bytes(32)
        recipient.request("PUT",f"/v1/devices/{recipient.device}/prekeys",{
            "signedPreKey":{"keyId":11,"publicKey":b64u(spk),"ed25519PublicKey":b64u(edkey),
                            "signature":signed_prekey_signature(recipient,11,spk,edkey)},
            "oneTimePreKeys":[{"keyId":19,"publicKey":b64u(otk := secrets.token_bytes(32)),
                                "signature":signed_one_time_prekey_signature(recipient,19,otk)}]})
        start=threading.Barrier(2); bundles=[]; errors=[]; lock=threading.Lock()
        def fetch(client):
            start.wait(timeout=5)
            try: result=client.request("GET",f"/v1/groups/{group}/devices/{recipient.device}/prekey-bundle")
            except Exception as exc: result=exc
            with lock:
                (errors if isinstance(result,Exception) else bundles).append(result)
        threads=[threading.Thread(target=fetch,args=(x,)) for x in (owner,second)]
        for t in threads:t.start()
        for t in threads:t.join(timeout=15)
        self.assertTrue(all(not t.is_alive() for t in threads))
        self.assertFalse(errors,errors)
        self.assertEqual(len(bundles),2)
        self.assertEqual(sum(bundle["oneTimePreKey"] is not None for bundle in bundles),1,bundles)

    def test_gateway_usage_rejects_coercible_boolean_and_quota_overrun(self):
        owner=SignedClient(self.base); owner.enroll(issue_enrollment_token(self.base))
        group="quotaCheck_01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        owner.request("POST",f"/v1/groups/{group}/gateway/config",{"enabled":True,"dailyQuotaBytes":2_000_000})
        credentials=owner.request("POST",f"/v1/groups/{group}/gateway/credentials",{})
        payload_part,_=credentials["token"].split(".")
        encoded=payload_part+"="*((4-len(payload_part)%4)%4)
        sid=json.loads(base64.urlsafe_b64decode(encoded))["sid"]
        def internal(path,data):
            body=json.dumps(data,separators=(",",":"),sort_keys=True).encode()
            signature=hmac.new(os.environ["MESHNET_GATEWAY_INGEST_SECRET"].encode(),body,hashlib.sha256).hexdigest()
            req=Request(self.base+path,data=body,method="POST",headers={"X-Gateway-Signature":signature})
            with urlopen(req,timeout=5) as response:return json.loads(response.read())
        internal("/internal/gateway/claim",{"sessionId":sid,"groupId":group,"deviceId":owner.device})
        def usage(data,expected):
            body=json.dumps(data,separators=(",",":"),sort_keys=True).encode()
            signature=hmac.new(os.environ["MESHNET_GATEWAY_INGEST_SECRET"].encode(),body,hashlib.sha256).hexdigest()
            req=Request(self.base+"/internal/gateway/usage",data=body,method="POST",headers={"X-Gateway-Signature":signature})
            try:
                with urlopen(req,timeout=5) as response: status=response.status
            except HTTPError as exc: status=exc.code
            self.assertEqual(status,expected,data)
        base={"sessionId":sid,"groupId":group,"deviceId":owner.device,"sequence":1,"bytesUp":10,"bytesDown":20}
        usage({**base,"finished":"false"},400)
        usage({**base,"finished":False},200)
        usage({**base,"sequence":2,"bytesUp":credentials["maxBytes"]-10,"bytesDown":21,"finished":True},429)



    def test_e2ee_readiness_is_all_member_fail_closed_and_hides_key_material(self):
        owner, member, outsider = SignedClient(self.base), SignedClient(self.base), SignedClient(self.base)
        for client in (owner, member, outsider): client.enroll(issue_enrollment_token(self.base))
        group = "e2eeReady_01"
        owner.request("POST", "/v1/groups", {"groupId": group, "quorumPercent": 50}, expected=201)
        owner.request("POST", f"/v1/groups/{group}/members/{member.device}", {"role": "member"})

        initial = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertFalse(initial["allReady"])
        self.assertEqual(initial["readyCount"], 0)
        denied = outsider.request("GET", f"/v1/groups/{group}/e2ee-readiness", expected=403)
        self.assertIn("active group membership", denied["error"])

        for client in (owner, member):
            curve, ed = secrets.token_bytes(32), secrets.token_bytes(32)
            client.request("PUT", f"/v1/devices/{client.device}/prekeys", {
                "signedPreKey": {"keyId": 3, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                                 "signature": signed_prekey_signature(client, 3, curve, ed)},
                "oneTimePreKeys": [{"keyId": i, "publicKey": b64u(key := secrets.token_bytes(32)),
                                    "signature": signed_one_time_prekey_signature(client, i, key)} for i in (31, 32)]
            })
        ready = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertTrue(ready["allReady"])
        self.assertEqual(ready["readyCount"], 2)
        self.assertTrue(all(set(row) == {"deviceId", "role", "joinedAfterSeq", "identityPublished", "availableOneTimePrekeys", "ready"}
                            for row in ready["members"]))
        self.assertEqual({row["joinedAfterSeq"] for row in ready["members"]}, {0})
        self.assertNotIn("publicKey", json.dumps(ready))

        # Consuming the only available key changes the readiness result immediately.
        owner.request("GET", f"/v1/groups/{group}/devices/{member.device}/prekey-bundle")
        owner.request("GET", f"/v1/groups/{group}/devices/{member.device}/prekey-bundle")
        after_consume = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertFalse(after_consume["allReady"])
        self.assertEqual(next(row for row in after_consume["members"] if row["deviceId"] == member.device)["availableOneTimePrekeys"], 0)

    def test_unsigned_or_substituted_one_time_prekeys_are_rejected(self):
        owner = SignedClient(self.base)
        peer = SignedClient(self.base)
        for client in (owner, peer): client.enroll(issue_enrollment_token(self.base))
        group = "otkVerify_01"
        owner.request("POST", "/v1/groups", {"groupId": group, "quorumPercent": 50}, expected=201)
        owner.request("POST", f"/v1/groups/{group}/members/{peer.device}", {"role": "member"})
        curve, ed, otk = secrets.token_bytes(32), secrets.token_bytes(32), secrets.token_bytes(32)
        body = {"signedPreKey": {"keyId": 1, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                "signature": signed_prekey_signature(peer, 1, curve, ed)},
                "oneTimePreKeys": [{"keyId": 4, "publicKey": b64u(otk),
                "signature": signed_one_time_prekey_signature(peer, 4, otk)}]}
        # Relay substitution without the enrolled device's signature is rejected.
        substituted = json.loads(json.dumps(body))
        substituted["oneTimePreKeys"][0]["publicKey"] = b64u(secrets.token_bytes(32))
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", substituted, expected=403)
        unsigned = json.loads(json.dumps(body))
        unsigned["oneTimePreKeys"][0].pop("signature")
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", unsigned, expected=403)
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", body, expected=200)
        # A key ID cannot be rebound to another key, even when the new key is validly signed.
        changed = secrets.token_bytes(32)
        rebound = json.loads(json.dumps(body))
        rebound["oneTimePreKeys"][0] = {"keyId": 4, "publicKey": b64u(changed),
            "signature": signed_one_time_prekey_signature(peer, 4, changed)}
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", rebound, expected=409)
        bundle = owner.request("GET", f"/v1/groups/{group}/devices/{peer.device}/prekey-bundle")
        self.assertEqual(bundle["oneTimePreKey"]["signature"], body["oneTimePreKeys"][0]["signature"])
        self.assertTrue(owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")["allReady"] is False)

    def test_legacy_unsigned_otk_is_quarantined_then_device_authenticated(self):
        owner, peer = SignedClient(self.base), SignedClient(self.base)
        for client in (owner, peer): client.enroll(issue_enrollment_token(self.base))
        group = "legacyOtk_01"
        owner.request("POST", "/v1/groups", {"groupId": group, "quorumPercent": 50}, expected=201)
        owner.request("POST", f"/v1/groups/{group}/members/{peer.device}", {"role": "member"})
        curve, ed = secrets.token_bytes(32), secrets.token_bytes(32)
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", {
            "signedPreKey": {"keyId": 2, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                "signature": signed_prekey_signature(peer, 2, curve, ed)}, "oneTimePreKeys": []})
        legacy_key = secrets.token_bytes(32)
        with api.DB.session(write=True) as conn:
            api.DB.execute(conn,
                "INSERT INTO one_time_prekeys(device_id,key_id,public_key_b64,signature_b64,published_at,consumed_at) VALUES(?,?,?,?,?,NULL)",
                (peer.device, 55, b64u(legacy_key), None, int(time.time())))
        status = peer.request("GET", f"/v1/devices/{peer.device}/prekey-status")
        self.assertEqual(status["unconsumedOneTimePrekeys"], 0)
        self.assertFalse(owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")["allReady"])
        self.assertIsNone(owner.request("GET", f"/v1/groups/{group}/devices/{peer.device}/prekey-bundle")["oneTimePreKey"])

        first = {"signedPreKey": {"keyId": 2, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                    "signature": signed_prekey_signature(peer, 2, curve, ed)},
                 "oneTimePreKeys": [{"keyId": 55, "publicKey": b64u(legacy_key),
                    "signature": signed_one_time_prekey_signature(peer, 55, legacy_key)}]}
        result = peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", first)
        self.assertEqual(result["oneTimePreKeysAccepted"], 1)
        self.assertEqual(peer.request("GET", f"/v1/devices/{peer.device}/prekey-status")["unconsumedOneTimePrekeys"], 1)

        # ECDSA signatures are randomized: re-publishing identical key material is idempotent.
        retry = {"signedPreKey": {"keyId": 2, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                    "signature": signed_prekey_signature(peer, 2, curve, ed)},
                 "oneTimePreKeys": [{"keyId": 55, "publicKey": b64u(legacy_key),
                    "signature": signed_one_time_prekey_signature(peer, 55, legacy_key)}]}
        self.assertEqual(peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", retry)["oneTimePreKeysAccepted"], 0)
        changed = secrets.token_bytes(32)
        retry["oneTimePreKeys"] = [{"keyId": 55, "publicKey": b64u(changed),
            "signature": signed_one_time_prekey_signature(peer, 55, changed)}]
        peer.request("PUT", f"/v1/devices/{peer.device}/prekeys", retry, expected=409)

    def test_virtual_100_device_e2ee_roster_and_parallel_prekey_fanout(self):
        devices = [SignedClient(self.base) for _ in range(100)]
        for client in devices:
            client.enroll(issue_enrollment_token(self.base))
        owner = devices[0]
        group = "virtualMesh32_01"
        owner.request("POST", "/v1/groups", {"groupId": group, "quorumPercent": 50}, expected=201)
        for member in devices[1:]:
            owner.request("POST", f"/v1/groups/{group}/members/{member.device}", {"role": "member"})

        def publish(client):
            curve, ed = secrets.token_bytes(32), secrets.token_bytes(32)
            return client.request("PUT", f"/v1/devices/{client.device}/prekeys", {
                "signedPreKey": {"keyId": 7, "publicKey": b64u(curve), "ed25519PublicKey": b64u(ed),
                                 "signature": signed_prekey_signature(client, 7, curve, ed)},
                "oneTimePreKeys": [{"keyId": 1001, "publicKey": b64u(key := secrets.token_bytes(32)),
                                    "signature": signed_one_time_prekey_signature(client, 1001, key)},
                                   {"keyId": 1002, "publicKey": b64u(key := secrets.token_bytes(32)),
                                    "signature": signed_one_time_prekey_signature(client, 1002, key)}]
            })
        with ThreadPoolExecutor(max_workers=8) as executor:
            list(executor.map(publish, devices))

        ready = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertEqual(ready["memberCount"], 100)
        self.assertEqual(ready["readyCount"], 100)
        self.assertTrue(ready["allReady"])

        def consume(member):
            return owner.request("GET", f"/v1/groups/{group}/devices/{member.device}/prekey-bundle")
        with ThreadPoolExecutor(max_workers=8) as executor:
            bundles = list(executor.map(consume, devices[1:]))
        consumed_keys = [bundle["oneTimePreKey"]["publicKey"] for bundle in bundles]
        self.assertEqual(len(consumed_keys), 99)
        self.assertEqual(len(set(consumed_keys)), 99)
        after = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertTrue(after["allReady"])
        self.assertEqual(after["memberCount"], 100)

        owner.request("DELETE", f"/v1/groups/{group}/members/{devices[-1].device}", expected=200)
        revoked = owner.request("GET", f"/v1/groups/{group}/e2ee-readiness")
        self.assertEqual(revoked["memberCount"], 99)
        self.assertTrue(revoked["allReady"])

    def test_websocket_signalling_relays_to_member_and_stops_after_revocation(self):
        owner, member, outsider = SignedClient(self.base), SignedClient(self.base), SignedClient(self.base)
        for client in (owner,member,outsider): client.enroll(issue_enrollment_token(self.base))
        group="signalGroup_01"; room="callRoom_0001"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        owner.request("POST",f"/v1/groups/{group}/members/{member.device}",{"role":"member"})
        owner_ws=WebSocketTestPeer(owner,group,room)
        member_ws=WebSocketTestPeer(member,group,room)
        try:
            with self.assertRaises(AssertionError): WebSocketTestPeer(outsider,group,room,expected_status=101)
            owner_ws.send({"type":"offer","to":member.device,"payload":{"sdp":"test-offer"}})
            relayed=member_ws.recv()
            self.assertEqual(relayed["type"],"offer")
            self.assertEqual(relayed["from"],owner.device)
            self.assertEqual(relayed["payload"]["sdp"],"test-offer")
            owner.request("DELETE",f"/v1/groups/{group}/members/{member.device}",{},expected=200)
            member_ws.send({"type":"ice","payload":{"candidate":"stale-after-revoke"}})
            self.assertIsNone(member_ws.recv(),"revoked WebSocket was still active")
        finally:
            owner_ws.close(); member_ws.close()



    def test_owner_linked_device_sybil_registry_and_signed_global_revocation(self):
        owner, linked, peer, outsider = (
            SignedClient(self.base), SignedClient(self.base), SignedClient(self.base), SignedClient(self.base)
        )
        for client in (owner, linked, peer, outsider):
            client.enroll(issue_enrollment_token(self.base))
        group="ownerRootGroup_01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        fingerprint=hashlib.sha256(base64.urlsafe_b64decode(linked.public+"="*((4-len(linked.public)%4)%4))).hexdigest()
        created=int(time.time()*1000); generation=1
        canonical="\n".join(("meshnet.owner-device-approval.v1",owner.device,linked.device,fingerprint,str(generation),str(created))).encode()
        owner.request("PUT",f"/v1/devices/{linked.device}/owner-link",{
            "fingerprint":fingerprint,"generation":generation,"createdAt":created,
            "signature":owner.sign_detached("meshnet.owner-device-approval.v1",canonical)
        })
        owner.request("POST",f"/v1/groups/{group}/members/{linked.device}",{"role":"member"})
        owner.request("POST",f"/v1/groups/{group}/members/{peer.device}",{"role":"member"})
        readiness=owner.request("GET",f"/v1/groups/{group}/sybil-readiness")
        self.assertTrue(readiness["eligible"])
        self.assertEqual(readiness["identityCount"],2)
        self.assertEqual(readiness["deviceCount"],3)
        self.assertEqual(owner.request("GET","/v1/devices/owned")["devices"][0]["deviceId"],linked.device)
        preview=owner.request("GET",f"/v1/devices/{linked.device}/revocation-preview")
        recipients=sorted([owner.device,peer.device])
        self.assertEqual(preview["recipients"],recipients)
        created=int(time.time()*1000); next_generation=2; event_id=b64u(secrets.token_bytes(18))
        payload=("meshnet-device-revocation-v1\n"+linked.device+"\n"+fingerprint+"\n"+
                 str(next_generation)+"\n"+str(created)+"\n"+"".join(x+"\n" for x in sorted(recipients))).encode()
        revoked=owner.request("POST",f"/v1/devices/{linked.device}/revoke",{
            "eventId":event_id,"generation":next_generation,"createdAt":created,"recipients":recipients,
            "signature":owner.sign_detached("meshnet-device-revocation-v1",payload)
        })
        self.assertEqual(revoked["state"],"REVOKED")
        self.assertEqual(revoked["deliveryPending"],2)

        # The owner sees durable per-device acknowledgement state, not just the initial pending count.
        status=owner.request("GET","/v1/devices/revocations/owned")
        self.assertEqual(len(status["events"]),1)
        event=status["events"][0]
        self.assertEqual(event["eventId"],event_id)
        self.assertEqual(event["state"],"PENDING")
        self.assertEqual((event["requiredRecipientCount"],event["acknowledgedCount"],event["pendingCount"]),(2,0,2))
        self.assertEqual({row["deviceId"] for row in event["recipients"]},set(recipients))
        self.assertTrue(all(row["status"]=="PENDING" for row in event["recipients"]))

        # Non-owners cannot see the event history, while its required peer can still fetch the notice.
        self.assertEqual(peer.request("GET","/v1/devices/revocations/owned")["events"],[])
        self.assertEqual(outsider.request("GET","/v1/devices/revocations/owned")["events"],[])
        peer_pending=peer.request("GET","/v1/devices/revocations/pending")["events"]
        self.assertEqual(len(peer_pending),1)
        peer.request("POST",f"/v1/devices/revocations/{event_id}/ack",{})
        owner.request("POST",f"/v1/devices/revocations/{event_id}/ack",{})
        self.assertEqual(owner.request("GET","/v1/devices/revocations/pending")["events"],[])

        status=owner.request("GET","/v1/devices/revocations/owned")["events"][0]
        self.assertEqual(status["state"],"COMPLETE")
        self.assertTrue(status["complete"])
        self.assertEqual((status["requiredRecipientCount"],status["acknowledgedCount"],status["pendingCount"]),(2,2,0))
        self.assertTrue(all(row["status"]=="ACKNOWLEDGED" and row["acknowledgedAt"] > 0 for row in status["recipients"]))

        # A missing delivery row cannot erase a recipient from the signed snapshot
        # or make a revocation appear complete.
        with api.DB.session(write=True) as conn:
            api.DB.execute(conn,
                "DELETE FROM device_revocation_deliveries WHERE event_id=? AND recipient_device_id=?",
                (event_id,peer.device))
        incomplete=owner.request("GET","/v1/devices/revocations/owned")["events"][0]
        self.assertEqual(incomplete["state"],"PENDING")
        self.assertFalse(incomplete["complete"])
        self.assertEqual((incomplete["requiredRecipientCount"],incomplete["acknowledgedCount"],incomplete["pendingCount"]),(2,1,1))
        missing=next(row for row in incomplete["recipients"] if row["deviceId"]==peer.device)
        self.assertEqual(missing["status"],"PENDING")
        self.assertIsNone(missing["acknowledgedAt"])

        with api.DB.session() as conn:
            row=api.DB.fetchone(conn,"SELECT state FROM devices WHERE device_id=?",(linked.device,))
        self.assertEqual(row["state"],"REVOKED")

    def test_owner_revocation_status_reports_no_active_recipients(self):
        owner, target = SignedClient(self.base), SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base))
        target.enroll(issue_enrollment_token(self.base))
        fingerprint=hashlib.sha256(base64.urlsafe_b64decode(target.public+"="*((4-len(target.public)%4)%4))).hexdigest()
        created=int(time.time()*1000); generation=1
        canonical="\n".join(("meshnet.owner-device-approval.v1",owner.device,target.device,fingerprint,str(generation),str(created))).encode()
        owner.request("PUT",f"/v1/devices/{target.device}/owner-link",{
            "fingerprint":fingerprint,"generation":generation,"createdAt":created,
            "signature":owner.sign_detached("meshnet.owner-device-approval.v1",canonical)
        })

        preview=owner.request("GET",f"/v1/devices/{target.device}/revocation-preview")
        self.assertEqual(preview["recipients"],[])
        created=int(time.time()*1000); next_generation=2; event_id=b64u(secrets.token_bytes(18))
        payload=("meshnet-device-revocation-v1\n"+target.device+"\n"+fingerprint+"\n"+
                 str(next_generation)+"\n"+str(created)+"\n").encode()
        revoked=owner.request("POST",f"/v1/devices/{target.device}/revoke",{
            "eventId":event_id,"generation":next_generation,"createdAt":created,"recipients":[],
            "signature":owner.sign_detached("meshnet-device-revocation-v1",payload)
        })
        self.assertEqual(revoked["deliveryPending"],0)
        event=owner.request("GET","/v1/devices/revocations/owned")["events"][0]
        self.assertEqual(event["eventId"],event_id)
        self.assertEqual(event["state"],"NO_RECIPIENTS")
        self.assertFalse(event["complete"])
        self.assertEqual((event["requiredRecipientCount"],event["acknowledgedCount"],event["pendingCount"]),(0,0,0))
        self.assertEqual(event["recipients"],[])

    def test_device_recovery_is_single_use_and_never_restores_group_membership(self):
        owner,new_device=SignedClient(self.base),SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base))
        recovery_id=b64u(secrets.token_bytes(18)); code=b64u(secrets.token_bytes(32))
        salt=secrets.token_bytes(16); iterations=210000
        derived=hashlib.pbkdf2_hmac("sha256",code.encode("ascii"),salt,iterations,dklen=32)
        salt64=b64u(salt); derived64=b64u(derived); expires=int(time.time()*1000)+3600000
        canonical="\n".join(("meshnet.device.recovery.grant.v1",owner.device,recovery_id,salt64,derived64,str(iterations),str(expires))).encode()
        owner.request("POST","/v1/devices/recovery-grants",{
            "recoveryId":recovery_id,"salt":salt64,"derivedHash":derived64,
            "iterations":iterations,"expiresAt":expires,
            "signature":owner.sign_detached("meshnet.device.recovery.grant.v1",canonical)
        },expected=201)
        payload=json.dumps({"recoveryId":recovery_id,"code":code,"deviceId":new_device.device,"publicKey":new_device.public},
                           separators=(",",":"),sort_keys=True).encode()
        request=Request(self.base+"/v1/devices/recover",data=payload,method="POST",
                        headers={"Content-Type":"application/json"})
        with urlopen(request,timeout=5) as response:
            result=json.loads(response.read())
        self.assertTrue(result["recoveryLinked"])
        self.assertFalse(result["groupMembershipRestored"])
        with self.assertRaises(HTTPError) as replay:
            with urlopen(request,timeout=5) as response: response.read()
        self.assertEqual(replay.exception.code,401)
        with api.DB.session() as conn:
            root=api.DB.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(new_device.device,))
            membership=api.DB.fetchone(conn,"SELECT COUNT(*) AS count FROM group_members WHERE device_id=?",(new_device.device,))
        self.assertEqual(root["root_device_id"],owner.device)
        self.assertEqual(membership["count"],0)

    def test_signed_relay_consent_withdrawal_and_multi_gateway_capacity_conservation(self):
        owner,manager=SignedClient(self.base),SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base)); manager.enroll(issue_enrollment_token(self.base))
        group="relayCapacityGroup01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        owner.request("POST",f"/v1/groups/{group}/members/{manager.device}",{"role":"manager"})
        now=int(time.time()*1000); offer_id="relayOffer_0001"; receipt="consentReceipt_0001"
        expires=now+3600000; max_bytes=1000000; policy="v1.legal.notice"
        canonical="|".join(("meshnet.relay.consent.v1",offer_id,owner.device,str(max_bytes),str(expires),policy,receipt,str(now))).encode()
        created=owner.request("POST",f"/v1/groups/{group}/relay-offers",{
            "offerId":offer_id,"maxBytes":max_bytes,"expiresAt":expires,"legalPolicyVersion":policy,
            "consentReceiptId":receipt,"consentedAt":now,
            "consentSignature":owner.sign_detached("meshnet.relay.consent.v1",canonical)
        },expected=201)
        self.assertEqual(created["state"],"ACTIVE")
        retry=owner.request("POST",f"/v1/groups/{group}/relay-offers",{
            "offerId":offer_id,"maxBytes":max_bytes,"expiresAt":expires,"legalPolicyVersion":policy,
            "consentReceiptId":receipt,"consentedAt":now,
            "consentSignature":owner.sign_detached("meshnet.relay.consent.v1",canonical)
        },expected=201)
        self.assertTrue(retry["idempotent"])
        now2=int(time.time()*1000)
        withdraw_payload="|".join(("meshnet.relay.consent.withdraw.v1",offer_id,owner.device,receipt,str(now2))).encode()
        withdrawn=owner.request("POST",f"/v1/groups/{group}/relay-offers/{offer_id}/withdraw",{
            "consentReceiptId":receipt,"withdrawnAt":now2,
            "signature":owner.sign_detached("meshnet.relay.consent.withdraw.v1",withdraw_payload)
        })
        self.assertEqual(withdrawn["state"],"WITHDRAWN")
        self.assertEqual(owner.request("GET",f"/v1/groups/{group}/relay-offers")["offers"],[])
        # A manager and owner publish signed, short-lived capacity leases.
        for client,quota in ((owner,500),(manager,600)):
            issued=int(time.time()*1000); expiry=issued+500000
            payload="|".join(("meshnet.relay.gateway-capacity.v1",client.device,str(quota),"0",str(issued),str(expiry))).encode()
            client.request("POST",f"/v1/groups/{group}/gateway/capacity",{
                "quotaBytes":quota,"assignedBytes":0,"issuedAt":issued,"expiresAt":expiry,
                "signature":client.sign_detached("meshnet.relay.gateway-capacity.v1",payload)
            })
        capacities=owner.request("GET",f"/v1/groups/{group}/gateway/capacity")["capacities"]
        self.assertEqual(len(capacities),2)
        allocation=owner.request("POST",f"/v1/groups/{group}/gateway/allocate",{
            "transferId":"transfer_0001","totalBytes":900
        },expected=201)
        self.assertTrue(allocation["conserved"])
        self.assertEqual(sum(x["assignedBytes"] for x in allocation["allocations"]),900)
        self.assertFalse(allocation["dataPlaneConfigured"])
        retry=owner.request("POST",f"/v1/groups/{group}/gateway/allocate",{
            "transferId":"transfer_0001","totalBytes":900
        },expected=201)
        self.assertTrue(retry["idempotent"])
        self.assertEqual(retry["allocations"],allocation["allocations"])
        # Capacity from an expired lease epoch is released for the next signed lease.
        with api.DB.session(write=True) as conn:
            api.DB.execute(conn,"UPDATE gateway_capacity_leases SET expires_at=? WHERE group_id=? AND gateway_device_id=?",
                           (api.now_s()*1000-1,group,owner.device))
        issued=int(time.time()*1000); expiry=issued+500000; quota=300
        renewed_payload="|".join(("meshnet.relay.gateway-capacity.v1",owner.device,str(quota),"0",str(issued),str(expiry))).encode()
        renewed=owner.request("POST",f"/v1/groups/{group}/gateway/capacity",{
            "quotaBytes":quota,"assignedBytes":0,"issuedAt":issued,"expiresAt":expiry,
            "signature":owner.sign_detached("meshnet.relay.gateway-capacity.v1",renewed_payload)
        })
        self.assertEqual(renewed["assignedBytes"],0)

    def test_bilateral_settlement_requires_matching_finalized_chain_event_for_ledger_confirmation(self):
        buyer,provider=SignedClient(self.base),SignedClient(self.base)
        buyer.enroll(issue_enrollment_token(self.base)); provider.enroll(issue_enrollment_token(self.base))
        group="settlementGroup_01"; buyer.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        buyer.request("POST",f"/v1/groups/{group}/members/{provider.device}",{"role":"member"})
        order=b58(secrets.token_bytes(32)); amount=500; evidence=hashlib.sha256(b"delivery-receipt").hexdigest()
        for client in (buyer,provider):
            created=int(time.time()*1000)
            payload="|".join(("meshnet.settlement.consent.v1",order,client.device,str(amount),evidence,str(created))).encode()
            response=client.request("POST",f"/v1/groups/{group}/settlements/{order}/consent",{
                "buyerDeviceId":buyer.device,"providerDeviceId":provider.device,
                "amountBaseUnits":amount,"evidenceHash":evidence,"createdAt":created,
                "signature":client.sign_detached("meshnet.settlement.consent.v1",payload)
            })
            if client is buyer:
                retry=client.request("POST",f"/v1/groups/{group}/settlements/{order}/consent",{
                    "buyerDeviceId":buyer.device,"providerDeviceId":provider.device,
                    "amountBaseUnits":amount,"evidenceHash":evidence,"createdAt":created,
                    "signature":client.sign_detached("meshnet.settlement.consent.v1",payload)
                })
                self.assertTrue(retry["idempotent"])
        self.assertEqual(response["state"],"BILATERALLY_CONSENTED")
        with api.DB.session() as conn:
            rows=api.DB.fetchall(conn,"SELECT state FROM wallet_ledger_entries WHERE order_id=?",(order,))
        self.assertEqual([r["state"] for r in rows],["PENDING","PENDING"])
        tx=b58(secrets.token_bytes(64))
        def ingest(amt,expected):
            event={"orderPda":order,"txSignature":tx,"status":"RELEASED","amountBaseUnits":amt,
                   "slot":123,"blockTime":int(time.time()),"mint":os.environ["MESHNET_ESCROW_USDC_MINT"],
                   "programId":os.environ["MESHNET_ESCROW_PROGRAM_ID"]}
            body=json.dumps(event,separators=(",",":"),sort_keys=True).encode()
            signature=hmac.new(os.environ["MESHNET_SETTLEMENT_INGEST_SECRET"].encode(),body,hashlib.sha256).hexdigest()
            req=Request(self.base+"/internal/solana/settlement",data=body,method="POST",
                        headers={"Content-Type":"application/json","X-Settlement-Signature":signature})
            try:
                with urlopen(req,timeout=5) as response:
                    status=response.status; payload=json.loads(response.read() or b"{}")
            except HTTPError as error:
                status=error.code; payload=json.loads(error.read() or b"{}")
            self.assertEqual(status,expected,payload)
            return payload
        wrong=ingest(amount+1,409)
        self.assertIn("does not match",wrong["error"])
        accepted=ingest(amount,200)
        self.assertTrue(accepted["accepted"])
        reconciliation=buyer.request("GET",f"/v1/groups/{group}/settlements/{order}/reconciliation")
        self.assertTrue(reconciliation["finalizedEventIndexed"])
        self.assertTrue(reconciliation["arithmeticallyBalanced"])
        self.assertEqual({x["state"] for x in reconciliation["entries"]},{"CONFIRMED"})
        ledger=provider.request("GET",f"/v1/groups/{group}/settlements/{order}/ledger")
        self.assertTrue(ledger["moneyMovementProven"])

    def test_arbitration_persists_private_evidence_appeal_and_replacement_round(self):
        owner,party1,party2,arb1,arb2=(SignedClient(self.base) for _ in range(5))
        for client in (owner,party1,party2,arb1,arb2): client.enroll(issue_enrollment_token(self.base))
        group="arbitrationGroup01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        for client,role in ((party1,"member"),(party2,"member"),(arb1,"arbitrator"),(arb2,"manager")):
            owner.request("POST",f"/v1/groups/{group}/members/{client.device}",{"role":role})
        proposal_id="arbitrationCase_01"; now=int(time.time()); ends=now+120
        panel=[owner.device,arb1.device,arb2.device]
        parties=[party1.device,party2.device]
        created=owner.request("POST",f"/v1/groups/{group}/proposals",{
            "proposalId":proposal_id,"kind":"ARBITRATION","title":"Test dispute",
            "payloadHash":hashlib.sha256(b"test dispute").hexdigest(),"endsAt":ends,
            "arbitrators":panel,"casePartyIds":parties,"appealDeadline":(ends+7*86400)*1000
        },expected=201)
        case=created["caseId"]
        raw=b"encrypted-evidence-ciphertext"; ciphertext=b64u(raw); digest=hashlib.sha256(raw).hexdigest()
        evidence_id="evidenceRecord_01"; visible=panel+parties
        uploaded=party1.request("POST",f"/v1/groups/{group}/cases/{case}/evidence",{
            "evidenceId":evidence_id,"digest":digest,"ciphertextB64":ciphertext,"visibleTo":visible
        },expected=201)
        self.assertTrue(uploaded["serverPlaintextAccess"] is False)
        expiry=int(time.time()*1000)+600000
        acl="|".join(("meshnet.dispute.evidence-acl.v1",evidence_id,owner.device,str(expiry),case)).encode()
        read=owner.request("POST",f"/v1/groups/{group}/cases/{case}/evidence/{evidence_id}/access",{
            "viewerId":owner.device,"expiresAt":expiry,
            "signature":owner.sign_detached("meshnet.dispute.evidence-acl.v1",acl)
        })
        self.assertEqual(read["ciphertextB64"],ciphertext)
        created_ms=int(time.time()*1000)
        appeal_payload="|".join(("meshnet.dispute.appeal.v1",case,evidence_id,digest,party1.device,str(created_ms))).encode()
        appeal=party1.request("POST",f"/v1/groups/{group}/cases/{case}/appeals",{
            "appealId":"appealRecord_01","evidenceId":evidence_id,"digest":digest,
            "createdAt":created_ms,"signature":party1.sign_detached("meshnet.dispute.appeal.v1",appeal_payload)
        },expected=201)
        self.assertEqual(appeal["state"],"APPEALED")
        with api.DB.session(write=True) as conn:
            past=api.now_s()-1
            api.DB.execute(conn,"UPDATE proposals SET ends_at=? WHERE proposal_id=?",(past,proposal_id))
            api.DB.execute(conn,"UPDATE arbitration_rounds SET deadline=? WHERE case_id=? AND round=1",(past,case))
        rounds=owner.request("GET",f"/v1/groups/{group}/arbitrations/{case}/rounds")["rounds"]
        self.assertEqual(rounds[0]["state"],"TIMED_OUT")
        replacement=owner.request("POST",f"/v1/groups/{group}/arbitrations/{case}/replace",{
            "expectedGeneration":1,"proposalId":"arbitrationCase_02",
            "arbitrators":panel,"endsAt":api.now_s()+3600
        },expected=201)
        self.assertEqual(replacement["round"],2)
        self.assertTrue(replacement["previousRoundImmutable"])



    def test_owner_root_enforces_ten_device_identity_limit(self):
        owner=SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base))
        group="ownerTenDeviceGroup"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        linked=[SignedClient(self.base) for _ in range(10)]
        for index,device in enumerate(linked):
            device.enroll(issue_enrollment_token(self.base))
            public_raw=base64.urlsafe_b64decode(device.public+"="*((4-len(device.public)%4)%4))
            fingerprint=hashlib.sha256(public_raw).hexdigest()
            created=int(time.time()*1000); generation=1
            canonical="\n".join(("meshnet.owner-device-approval.v1",owner.device,device.device,
                fingerprint,str(generation),str(created))).encode()
            expected=200 if index<9 else 409
            owner.request("PUT",f"/v1/devices/{device.device}/owner-link",{
                "fingerprint":fingerprint,"generation":generation,"createdAt":created,
                "signature":owner.sign_detached("meshnet.owner-device-approval.v1",canonical)
            },expected=expected)
            if index<9:
                owner.request("POST",f"/v1/groups/{group}/members/{device.device}",{"role":"member"})
        readiness=owner.request("GET",f"/v1/groups/{group}/sybil-readiness")
        self.assertTrue(readiness["eligible"])
        self.assertEqual(readiness["deviceCount"],10)
        self.assertEqual(readiness["identityCount"],1)
        self.assertEqual(len(owner.request("GET","/v1/devices/owned")["devices"]),9)

    def test_receiver_usage_requires_signed_gateway_observation_and_is_immutable(self):
        owner,receiver=SignedClient(self.base),SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base)); receiver.enroll(issue_enrollment_token(self.base))
        group="receiverUsageGroup01"
        owner.request("POST","/v1/groups",{"groupId":group,"quorumPercent":50},expected=201)
        owner.request("POST",f"/v1/groups/{group}/members/{receiver.device}",{"role":"member"})
        session_id=b64u(secrets.token_bytes(18))
        with api.DB.session(write=True) as conn:
            api.DB.execute(conn,
                "INSERT INTO gateway_sessions(session_id,group_id,device_id,max_bytes,bytes_up,bytes_down,last_sequence,state,expires_at,created_at) "
                "VALUES(?,?,?,?,?,?,?,?,?,?)",
                (session_id,group,receiver.device,1000,300,700,2,"FINISHED",api.now_s()+60,api.now_s()))
        transfer="receiverTransfer_01"; accepted=700; delivered=650
        canonical="|".join(("meshnet.receiver-usage.v1",transfer,receiver.device,
            str(accepted),str(delivered),session_id)).encode()
        detached=receiver.sign_detached("meshnet.receiver-usage.v1",canonical)
        payload={"transferId":transfer,"bytesAccepted":accepted,"bytesDelivered":delivered,"signature":detached}
        first=receiver.request("POST",f"/v1/groups/{group}/gateway/sessions/{session_id}/receiver-usage",payload,expected=201)
        self.assertTrue(first["signatureVerified"])
        self.assertFalse(first["payableByItself"])
        retry_payload={**payload,"signature":receiver.sign_detached("meshnet.receiver-usage.v1",canonical)}
        duplicate=receiver.request("POST",f"/v1/groups/{group}/gateway/sessions/{session_id}/receiver-usage",retry_payload,expected=201)
        self.assertTrue(duplicate["idempotent"])
        altered={**payload,"bytesDelivered":649}
        altered_canonical="|".join(("meshnet.receiver-usage.v1",transfer,receiver.device,
            str(accepted),"649",session_id)).encode()
        altered["signature"]=receiver.sign_detached("meshnet.receiver-usage.v1",altered_canonical)
        receiver.request("POST",f"/v1/groups/{group}/gateway/sessions/{session_id}/receiver-usage",altered,expected=409)
        overrun={**payload,"bytesAccepted":800,"bytesDelivered":701}
        overrun_canonical="|".join(("meshnet.receiver-usage.v1",transfer,receiver.device,
            "800","701",session_id)).encode()
        overrun["signature"]=receiver.sign_detached("meshnet.receiver-usage.v1",overrun_canonical)
        receiver.request("POST",f"/v1/groups/{group}/gateway/sessions/{session_id}/receiver-usage",overrun,expected=409)

    def test_identity_and_roadmap_schema_migrations_are_idempotent(self):
        owner=SignedClient(self.base)
        owner.enroll(issue_enrollment_token(self.base))
        # Re-running additive migrations must preserve enrolled identities and their root binding.
        api.DB.initialize()
        with api.DB.session() as conn:
            root=api.DB.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(owner.device,))
            device=api.DB.fetchone(conn,"SELECT public_key_b64,state FROM devices WHERE device_id=?",(owner.device,))
            tables={r["name"] for r in api.DB.fetchall(conn,
                "SELECT name FROM sqlite_master WHERE type='table'")}
        self.assertEqual(root["root_device_id"],owner.device)
        self.assertEqual(device["public_key_b64"],owner.public)
        self.assertEqual(device["state"],"ACTIVE")
        self.assertTrue({"owner_device_approvals","device_recovery_grants","device_revocation_events",
                         "relay_offers","gateway_capacity_leases","settlement_agreements",
                         "receiver_usage_attestations","wallet_ledger_entries","dispute_cases",
                         "dispute_evidence","dispute_appeals","arbitration_rounds"}.issubset(tables))


if __name__=='__main__': unittest.main(verbosity=2)
