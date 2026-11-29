#!/usr/bin/env python3
from __future__ import annotations
import base64, hashlib, hmac, json, os, secrets, socket, sys, threading, time, unittest
from pathlib import Path
from unittest.mock import patch
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'infra'/'gateway'))
sys.path.insert(0,str(ROOT/'infra'/'solana'))
import gateway
import settlement_indexer as indexer

def b58(raw: bytes) -> str:
    alphabet='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
    number=int.from_bytes(raw,'big'); result=''
    while number: number,r=divmod(number,58); result=alphabet[r]+result
    return '1'*(len(raw)-len(raw.lstrip(b'\0')))+(result or ('1' if not raw else ''))

class GatewayAndSettlementTests(unittest.TestCase):
    def test_gateway_token_authentication_and_expiry(self):
        secret=secrets.token_bytes(48); gateway.TOKEN_SECRET=secret
        payload={'v':1,'sid':'A'*24,'sub':'B'*24,'gid':'group_123','exp':int(time.time())+60,'maxBytes':1024}
        body=json.dumps(payload,separators=(',',':'),sort_keys=True).encode()
        token=base64.urlsafe_b64encode(body).decode().rstrip('=')+'.'+base64.urlsafe_b64encode(hmac.new(secret,body,hashlib.sha256).digest()).decode().rstrip('=')
        self.assertEqual(gateway.parse_token(token)['maxBytes'],1024)
        self.assertIsNone(gateway.parse_token(token+'x'))
        payload['exp']=int(time.time())-1
        body=json.dumps(payload,separators=(',',':'),sort_keys=True).encode()
        expired=base64.urlsafe_b64encode(body).decode().rstrip('=')+'.'+base64.urlsafe_b64encode(hmac.new(secret,body,hashlib.sha256).digest()).decode().rstrip('=')
        self.assertIsNone(gateway.parse_token(expired))

    def test_gateway_rejects_private_or_mixed_dns_answers(self):
        public=('93.184.216.34',0,0,0,('93.184.216.34',443))
        private=('10.0.0.7',0,0,0,('10.0.0.7',443))
        with patch('gateway.socket.getaddrinfo',return_value=[public]):
            addr,family=gateway.resolve_public('example.test',443)
            self.assertEqual(addr,'93.184.216.34')
        with patch('gateway.socket.getaddrinfo',return_value=[public,private]):
            with self.assertRaises(ValueError): gateway.resolve_public('example.test',443)

    def test_anchor_settlement_event_requires_configured_program_and_decodes_mint(self):
        program=b58(secrets.token_bytes(32)); indexer.PROGRAM_ID=program
        order=secrets.token_bytes(32); mint=secrets.token_bytes(32)
        # Anchor enum values: Open=0, Released=1, Refunded=2.
        raw=indexer.DISC+order+bytes([1])+(1234567).to_bytes(8,'little')+mint
        logs=[f'Program {program} invoke [1]','Program data: '+base64.b64encode(raw).decode(),f'Program {program} success']
        result=indexer.find_order_settled(logs)
        self.assertEqual(result['status'],'RELEASED')
        self.assertEqual(result['orderPda'],b58(order))
        self.assertEqual(result['mint'],b58(mint))
        raw_refund=indexer.DISC+order+bytes([2])+(1234567).to_bytes(8,'little')+mint
        refund=indexer.find_order_settled([f'Program {program} invoke [1]','Program data: '+base64.b64encode(raw_refund).decode(),f'Program {program} success'])
        self.assertEqual(refund['status'],'REFUNDED')
        bad=indexer.DISC+order+bytes([0])+(1234567).to_bytes(8,'little')+mint
        self.assertIsNone(indexer.find_order_settled([f'Program {program} invoke [1]','Program data: '+base64.b64encode(bad).decode(),f'Program {program} success']))


    def test_connect_pump_enforces_cumulative_byte_cap_and_finalizes_usage(self):
        client, client_remote = socket.socketpair()
        upstream, upstream_remote = socket.socketpair()
        session={"sid":"A"*24,"gid":"group_123","sub":"B"*24,"maxBytes":4}
        reports=[]; result=[]
        worker=threading.Thread(target=lambda: result.append(gateway.pump(client,upstream,session)))
        try:
            with patch.object(gateway,"report_usage",side_effect=lambda s,q,u,d,finished=False: reports.append((q,u,d,finished))):
                worker.start()
                client_remote.sendall(b"abcdefgh")
                forwarded=upstream_remote.recv(4)
                worker.join(timeout=5)
            self.assertFalse(worker.is_alive(),"gateway pump did not stop at the byte quota")
            self.assertEqual(forwarded,b"abcd")
            self.assertEqual(result,[(4,0)])
            self.assertTrue(reports)
            self.assertEqual(reports[-1][1:],(4,0,True))
        finally:
            for sock in (client,client_remote,upstream,upstream_remote):
                try:sock.close()
                except OSError:pass


if __name__=='__main__': unittest.main(verbosity=2)
