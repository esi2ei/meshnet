#!/usr/bin/env python3
"""Indexes only finalized Anchor OrderSettled events emitted by the configured escrow program."""
from __future__ import annotations
import base64, hashlib, hmac, json, os, sqlite3, time, urllib.request
from pathlib import Path

RPC=os.environ.get("SOLANA_RPC_URL","https://api.devnet.solana.com")
PROGRAM_ID=os.environ.get("MESHNET_ESCROW_PROGRAM_ID","")
MINT=os.environ.get("MESHNET_ESCROW_USDC_MINT","")
API=os.environ.get("MESHNET_CONTROL_PLANE_INTERNAL_URL","http://control-plane:8080").rstrip("/")
SECRET=os.environ.get("MESHNET_SETTLEMENT_INGEST_SECRET","").encode()
POLL=int(os.environ.get("MESHNET_SETTLEMENT_POLL_SECONDS","12"))
DISC=hashlib.sha256(b"event:OrderSettled").digest()[:8]

def b58(data: bytes) -> str:
    alphabet="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    number=int.from_bytes(data,"big"); result=""
    while number:
        number,rem=divmod(number,58); result=alphabet[rem]+result
    zeros=len(data)-len(data.lstrip(b"\0"))
    return "1"*zeros+(result or ("" if zeros else "1"))

def rpc(method,params):
    body=json.dumps({"jsonrpc":"2.0","id":1,"method":method,"params":params},separators=(",",":")).encode()
    req=urllib.request.Request(RPC,data=body,headers={"Content-Type":"application/json"})
    with urllib.request.urlopen(req,timeout=20) as r:
        response=json.loads(r.read(8*1024*1024).decode())
    if "error" in response: raise RuntimeError("Solana RPC error: "+str(response["error"])[:200])
    return response["result"]

def find_order_settled(logs):
    stack=[]
    for line in logs or []:
        if line.startswith("Program ") and " invoke [" in line:
            try:
                parts=line.split()
                program=parts[1]
                depth=int(line.rsplit("[",1)[1].rstrip("]"))
                stack=stack[:max(0,depth-1)]
                stack.append(program)
            except Exception: pass
            continue
        if line.startswith("Program ") and (line.endswith(" success") or " failed: " in line):
            try:
                program=line.split()[1]
                if stack and stack[-1]==program: stack.pop()
            except Exception: pass
            continue
        if not line.startswith("Program data: ") or not stack or stack[-1]!=PROGRAM_ID:
            continue
        try:
            raw=base64.b64decode(line.split(": ",1)[1],validate=True)
            # Anchor event layout: discriminator, order Pubkey, enum u8, amount u64 LE, mint Pubkey.
            if len(raw)!=81 or raw[:8]!=DISC: continue
            order=b58(raw[8:40]); status=raw[40]; amount=int.from_bytes(raw[41:49],"little")
            mint=b58(raw[49:81])
            if status not in (1,2) or amount<=0: continue
            return {"orderPda":order,"status":"RELEASED" if status==1 else "REFUNDED","amountBaseUnits":amount,"mint":mint}
        except Exception: continue
    return None

def post_event(event):
    if event.get("mint") != MINT:
        raise RuntimeError("finalized settlement event mint does not match configured escrow mint")
    payload={**event,"programId":PROGRAM_ID}
    body=json.dumps(payload,separators=(",",":"),sort_keys=True).encode()
    signature=hmac.new(SECRET,body,hashlib.sha256).hexdigest()
    req=urllib.request.Request(API+"/internal/solana/settlement",data=body,method="POST",
        headers={"Content-Type":"application/json","X-Settlement-Signature":signature})
    with urllib.request.urlopen(req,timeout=10) as response:
        if response.status!=200: raise RuntimeError("control-plane rejected finalized settlement event")
        return json.loads(response.read(16384).decode())

def main():
    if not PROGRAM_ID or not MINT or len(SECRET)<32 or not RPC.startswith("https://"):
        raise SystemExit("Set escrow program ID, canonical cluster mint, settlement secret and HTTPS RPC URL")
    path=Path("/data/seen-settlements.sqlite3")
    db=sqlite3.connect(path); db.execute("CREATE TABLE IF NOT EXISTS seen(signature TEXT PRIMARY KEY,seen_at INTEGER NOT NULL)"); db.commit()
    print("MeshNet finalized escrow indexer started",flush=True)
    while True:
        try:
            before=None
            # Paginate finalized signatures so a short outage does not silently skip older settlements.
            for _page in range(20):
                options={"limit":1000,"commitment":"finalized"}
                if before: options["before"]=before
                signatures=rpc("getSignaturesForAddress",[PROGRAM_ID,options]) or []
                if not signatures: break
                stop=False
                for item in reversed(signatures):
                    sig=item.get("signature")
                    if not sig: continue
                    if db.execute("SELECT 1 FROM seen WHERE signature=?",(sig,)).fetchone():
                        stop=True
                        continue
                    tx=rpc("getTransaction",[sig,{"encoding":"json","commitment":"finalized","maxSupportedTransactionVersion":0}])
                    # A finalized signature can briefly appear before an RPC node serves its transaction.
                    # Do not mark a missing transaction as seen; retry it in the next cycle.
                    if tx is None:
                        continue
                    if tx.get("meta") and tx["meta"].get("err") is None:
                        event=find_order_settled(tx["meta"].get("logMessages") or [])
                        if event:
                            event.update({"txSignature":sig,"slot":int(tx.get("slot",0)),"blockTime":int(tx.get("blockTime") or 0)})
                            result=post_event(event)
                            print(f"indexed {event['status']} order {event['orderPda']} at slot {event['slot']} ({'idempotent' if result.get('idempotent') else 'new'})",flush=True)
                    db.execute("INSERT OR IGNORE INTO seen(signature,seen_at) VALUES(?,?)",(sig,int(time.time()))); db.commit()
                if stop or len(signatures)<1000: break
                before=signatures[-1].get("signature")
        except Exception as exc:
            print("indexer cycle error: "+type(exc).__name__,flush=True)
        time.sleep(max(5,POLL))

if __name__=="__main__": main()
