#!/usr/bin/env python3
"""Restricted HTTP CONNECT egress gateway with expiring signed quotas and cumulative usage receipts."""
from __future__ import annotations
import base64, hashlib, hmac, ipaddress, json, os, re, select, socket, socketserver, ssl, threading, time, urllib.request

TOKEN_SECRET=os.environ.get("MESHNET_GATEWAY_TOKEN_SECRET","").encode()
INGEST_SECRET=os.environ.get("MESHNET_GATEWAY_INGEST_SECRET","").encode()
API_URL=os.environ.get("MESHNET_CONTROL_PLANE_INTERNAL_URL","http://control-plane:8080").rstrip("/")
PORT=int(os.environ.get("MESHNET_GATEWAY_PORT","3128"))
BIND_HOST=os.environ.get("MESHNET_GATEWAY_BIND_HOST","0.0.0.0")
TLS_CERT=os.environ.get("MESHNET_GATEWAY_TLS_CERT","")
TLS_KEY=os.environ.get("MESHNET_GATEWAY_TLS_KEY","")
REPORT_INTERVAL=256*1024
ACTIVE=set(); ACTIVE_LOCK=threading.Lock()

def b64u_decode(value):
    return base64.urlsafe_b64decode(value+"="*((4-len(value)%4)%4))

def parse_token(token):
    try:
        p,s=token.split(".",1); payload=b64u_decode(p); supplied=b64u_decode(s)
        expected=hmac.new(TOKEN_SECRET,payload,hashlib.sha256).digest()
        if len(TOKEN_SECRET)<32 or not hmac.compare_digest(supplied,expected): return None
        data=json.loads(payload)
        if data.get("v")!=1 or int(data["exp"])<int(time.time()) or int(data["maxBytes"])<=0: return None
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",data["sid"]): return None
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",data["sub"]): return None
        if not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",data["gid"]): return None
        return data
    except Exception: return None

def resolve_public(host,port):
    if not re.fullmatch(r"(?=.{1,253}$)[A-Za-z0-9.-]+",host) or host.startswith(".") or ".." in host:
        raise ValueError("invalid hostname")
    results=socket.getaddrinfo(host,port,type=socket.SOCK_STREAM)
    addresses=[]
    for item in results:
        ip=ipaddress.ip_address(item[4][0])
        if not ip.is_global:
            raise ValueError("private, loopback, link-local or reserved destination denied")
        addresses.append((item[4][0],item[0]))
    if not addresses: raise ValueError("DNS returned no address")
    return addresses[0]  # Pin the address already checked above; no second DNS lookup.

def internal_post(path, payload):
    body=json.dumps(payload,separators=(",",":"),sort_keys=True).encode()
    signature=hmac.new(INGEST_SECRET,body,hashlib.sha256).hexdigest()
    req=urllib.request.Request(API_URL+path,data=body,method="POST",
        headers={"Content-Type":"application/json","X-Gateway-Signature":signature})
    with urllib.request.urlopen(req,timeout=3) as response:
        if response.status!=200: raise RuntimeError("gateway control-plane report rejected")
        return json.loads(response.read(16384).decode())

def report_usage(session, sequence, up, down, finished=False):
    return internal_post("/internal/gateway/usage",{"sessionId":session["sid"],"groupId":session["gid"],
        "deviceId":session["sub"],"sequence":sequence,"bytesUp":up,"bytesDown":down,"finished":finished})

def send_all(sock, data):
    view=memoryview(data)
    while view:
        _,writable,exceptional=select.select([], [sock], [sock], 5)
        if exceptional or not writable: raise OSError("upstream socket write timeout")
        sent=sock.send(view)
        if sent<=0: raise OSError("upstream socket closed")
        view=view[sent:]

def pump(client, upstream, session, initial=b""):
    client.setblocking(False); upstream.setblocking(False)
    up=down=0; sequence=0; last_report=time.monotonic(); total_limit=int(session["maxBytes"])
    sockets=[client,upstream]
    try:
        if initial:
            if len(initial)>total_limit: initial=initial[:total_limit]
            send_all(upstream,initial); up+=len(initial)
        while True:
            remaining=total_limit-up-down
            if remaining<=0: break
            readable,_,exceptional=select.select(sockets,[],sockets,1.0)
            if exceptional: break
            if not readable:
                if (time.monotonic()-last_report)>10 and (up+down)>0:
                    sequence+=1; report_usage(session,sequence,up,down,False); last_report=time.monotonic()
                continue
            for source in readable:
                target=upstream if source is client else client
                allowance=min(65536,remaining)
                try: chunk=source.recv(allowance)
                except (BlockingIOError, InterruptedError): continue
                if not chunk: return up,down
                send_all(target,chunk)
                if source is client: up+=len(chunk)
                else: down+=len(chunk)
                if up+down >= (sequence+1)*REPORT_INTERVAL:
                    sequence+=1; report_usage(session,sequence,up,down,False); last_report=time.monotonic()
                remaining=total_limit-up-down
                if remaining<=0: break
    finally:
        sequence+=1
        try: report_usage(session,sequence,up,down,True)
        except Exception: pass
    return up,down

class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        client=self.request; upstream=None; session=None; claimed=False
        client.settimeout(5); header=bytearray()
        try:
            while b"\r\n\r\n" not in header and len(header)<16384:
                chunk=client.recv(2048)
                if not chunk: return
                header.extend(chunk)
            delimiter=header.find(b"\r\n\r\n")
            if delimiter<0: raise ValueError("request headers too large")
            head=bytes(header[:delimiter]); initial=bytes(header[delimiter+4:])
            lines=head.split(b"\r\n"); request=lines[0].decode("ascii").split()
            if len(request)!=3 or request[0]!="CONNECT" or request[2] not in ("HTTP/1.1","HTTP/1.0"):
                client.sendall(b"HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n"); return
            authority=request[1]
            if authority.count(":")!=1: raise ValueError("host:port required")
            host,port_text=authority.rsplit(":",1); port=int(port_text)
            if port not in (80,443): raise ValueError("only TCP 80 and 443 are permitted")
            headers={}
            for line in lines[1:]:
                if not line: break
                k,sep,v=line.partition(b":")
                if sep: headers[k.decode("ascii").strip().lower()]=v.decode("ascii").strip()
            auth=headers.get("proxy-authorization","")
            if not auth.startswith("Bearer "): raise ValueError("proxy token required")
            session=parse_token(auth[7:])
            if not session: raise ValueError("invalid or expired quota token")
            with ACTIVE_LOCK:
                if session["sid"] in ACTIVE: raise ValueError("gateway token already in use")
                ACTIVE.add(session["sid"])
            internal_post("/internal/gateway/claim",{"sessionId":session["sid"],"groupId":session["gid"],"deviceId":session["sub"]})
            claimed=True
            ip,family=resolve_public(host,port)
            upstream=socket.socket(family,socket.SOCK_STREAM); upstream.settimeout(8); upstream.connect((ip,port)); upstream.settimeout(None)
            client.sendall(b"HTTP/1.1 200 Connection Established\r\nProxy-Agent: MeshNet-Gateway\r\n\r\n")
            client.settimeout(None)
            pump(client,upstream,session,initial)
        except Exception as exc:
            try: client.sendall(b"HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
            except OSError: pass
            if claimed and session:
                try: report_usage(session,1,0,0,True)
                except Exception: pass
            if os.environ.get("MESHNET_GATEWAY_DEBUG")=="1": print(type(exc).__name__,str(exc)[:160],flush=True)
        finally:
            if upstream:
                try: upstream.close()
                except OSError: pass
            if session:
                with ACTIVE_LOCK: ACTIVE.discard(session["sid"])

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address=True
    daemon_threads=True
    def __init__(self, address, handler):
        self.tls_context=None
        if os.environ.get("MESHNET_GATEWAY_TLS_ENABLED","false").lower()=="true":
            if not TLS_CERT or not TLS_KEY or not os.path.isfile(TLS_CERT) or not os.path.isfile(TLS_KEY):
                raise RuntimeError("gateway TLS requires both existing certificate and private-key files")
            context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.minimum_version=ssl.TLSVersion.TLSv1_2
            context.load_cert_chain(TLS_CERT,TLS_KEY)
            self.tls_context=context
        super().__init__(address,handler)
    def get_request(self):
        sock,address=super().get_request()
        if self.tls_context:
            try: sock=self.tls_context.wrap_socket(sock,server_side=True)
            except Exception:
                sock.close(); raise
        return sock,address

if __name__=="__main__":
    if len(TOKEN_SECRET)<32 or len(INGEST_SECRET)<32: raise SystemExit("gateway secrets must each be at least 32 bytes")
    with Server((BIND_HOST,PORT),Handler) as server:
        transport="TLS" if server.tls_context else "plain (bind only to localhost/private network)"
        print(f"MeshNet restricted CONNECT gateway listening on {BIND_HOST}:{PORT} using {transport}",flush=True)
        server.serve_forever()
