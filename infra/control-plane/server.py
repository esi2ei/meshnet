#!/usr/bin/env python3
"""MeshNet signed control plane: encrypted-message relay, membership, prekeys, governance, TURN and gateway accounting."""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import socket
import socketserver
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from db import Database

DB = Database()
MAX_BODY = 2 * 1024 * 1024
CLOCK_SKEW_SECONDS = 300
MAX_MESSAGE_CIPHERTEXT = 256 * 1024
MAX_SIGNAL_BYTES = 128 * 1024
ROOMS: dict[tuple[str, str], set["WebSocketPeer"]] = {}
ROOMS_LOCK = threading.RLock()


def now_s() -> int:
    return int(time.time())


def now_ms() -> int:
    return int(time.time() * 1000)


def b64u(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def b64u_decode(value: str) -> bytes:
    if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,200000}", value):
        raise ValueError("invalid base64url")
    return base64.urlsafe_b64decode(value + "=" * ((4 - len(value) % 4) % 4))


def p256_public_key(public_key_b64: str):
    raw = b64u_decode(public_key_b64)
    key = serialization.load_der_public_key(raw)
    if not isinstance(key, ec.EllipticCurvePublicKey) or key.curve.name != "secp256r1":
        raise ValueError("device identity must be a P-256 public key")
    derived_id = b64u(hashlib.sha256(raw).digest()[:16])
    return key, derived_id


def request_signing_payload(timestamp: str, nonce: str, method: str, path: str, body: bytes) -> bytes:
    digest = hashlib.sha256(body).hexdigest()
    return f"v1\n{timestamp}\n{nonce}\n{method.upper()}\n{path}\n{digest}".encode("utf-8")


def verify_request_signature(public_key_b64: str, signature_b64: str, payload: bytes) -> bool:
    try:
        key, _ = p256_public_key(public_key_b64)
        signature = b64u_decode(signature_b64)
        signed_bytes = b"meshnet-detached-v1|meshnet.api.request.v1|" + payload
        key.verify(signature, signed_bytes, ec.ECDSA(hashes.SHA256()))
        return True
    except (ValueError, InvalidSignature, TypeError):
        return False



def verify_detached_device_signature(db: Database, conn, device_id: str, domain: str, payload: bytes, signature_b64: str) -> bool:
    """Verify the same domain-separated P-256 transcript emitted by MeshDeviceIdentity."""
    if not re.fullmatch(r"[a-z0-9.-]{1,80}", domain) or not 1 <= len(payload) <= 64 * 1024:
        return False
    try:
        row = db.fetchone(conn, "SELECT public_key_b64,state FROM devices WHERE device_id=?", (device_id,))
        if not row or row["state"] != "ACTIVE":
            return False
        key, derived_id = p256_public_key(row["public_key_b64"])
        if derived_id != device_id:
            return False
        signature = b64u_decode(signature_b64)
        if not 8 <= len(signature) <= 128 or b64u(signature) != signature_b64:
            return False
        key.verify(signature, b"meshnet-detached-v1|" + domain.encode("ascii") + b"|" + payload, ec.ECDSA(hashes.SHA256()))
        return True
    except (ValueError, InvalidSignature, TypeError):
        return False

def json_bytes(value) -> bytes:
    return json.dumps(value, separators=(",", ":"), sort_keys=True).encode("utf-8")


def audit(db: Database, conn, group_id: str, actor: str, action: str, object_id: str, signature: str):
    db.execute(conn,
        "INSERT INTO audit_events(group_id,actor_device_id,action,object_id,request_signature_b64,created_at) VALUES(?,?,?,?,?,?)",
        (group_id, actor, action, object_id, signature, now_s()))


def require_member(db: Database, conn, group_id: str, device_id: str):
    member = db.fetchone(conn,
        "SELECT role,state FROM group_members WHERE group_id=? AND device_id=?",
        (group_id, device_id))
    if not member or member["state"] != "ACTIVE":
        raise ApiError(403, "active group membership required")
    return member


def require_owner(member):
    if member["role"] != "owner":
        raise ApiError(403, "group owner authority required")


class ApiError(Exception):
    def __init__(self, status: int, message: str, extra=None):
        super().__init__(message)
        self.status = status
        self.message = message
        self.extra = extra or {}


def finalize_proposal(db: Database, conn, proposal_id: str, current: int):
    proposal = db.fetchone(conn, "SELECT * FROM proposals WHERE proposal_id=?", (proposal_id,))
    if not proposal or proposal["status"] != "OPEN":
        return proposal
    eligible = json.loads(proposal["eligible_json"])
    votes = db.fetchall(conn, "SELECT choice FROM votes WHERE proposal_id=?", (proposal_id,))
    # A decision is deterministic and is never made before all snapshot voters have voted or the deadline.
    if current < proposal["ends_at"] and len(votes) < len(eligible):
        return proposal
    yes = sum(1 for v in votes if v["choice"] == "YES")
    no = sum(1 for v in votes if v["choice"] == "NO")
    abstain = sum(1 for v in votes if v["choice"] == "ABSTAIN")
    required = max(1, (len(eligible) * proposal["quorum_percent"] + 99) // 100)
    cast = yes + no + abstain
    status = "NO_QUORUM" if cast < required else ("APPROVED" if yes > no else "REJECTED")
    db.execute(conn,
        "UPDATE proposals SET status=?,yes_count=?,no_count=?,abstain_count=?,decided_at=? WHERE proposal_id=? AND status='OPEN'",
        (status, yes, no, abstain, current, proposal_id))
    return db.fetchone(conn, "SELECT * FROM proposals WHERE proposal_id=?", (proposal_id,))


class WebSocketPeer:
    def __init__(self, handler, group_id: str, room_id: str, device_id: str):
        self.handler = handler
        self.group_id = group_id
        self.room_id = room_id
        self.device_id = device_id
        self.lock = threading.Lock()
        self.closed = False

    def send(self, payload: dict):
        raw = json_bytes(payload)
        if len(raw) > MAX_SIGNAL_BYTES:
            return
        frame = bytearray([0x81])
        if len(raw) < 126:
            frame.append(len(raw))
        elif len(raw) <= 65535:
            frame.append(126)
            frame.extend(len(raw).to_bytes(2, "big"))
        else:
            frame.append(127)
            frame.extend(len(raw).to_bytes(8, "big"))
        frame.extend(raw)
        with self.lock:
            if self.closed:
                return
            try:
                self.handler.wfile.write(frame)
                self.handler.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, OSError):
                self.closed = True


def read_ws_frame(stream):
    first = stream.read(2)
    if len(first) != 2:
        return None, None
    b1, b2 = first
    if b1 & 0x70 or not (b2 & 0x80):
        return None, None  # RSV bits forbidden; all client frames must be masked.
    opcode = b1 & 0x0F
    length = b2 & 0x7F
    if length == 126:
        ext = stream.read(2)
        if len(ext) != 2: return None, None
        length = int.from_bytes(ext, "big")
    elif length == 127:
        ext = stream.read(8)
        if len(ext) != 8: return None, None
        length = int.from_bytes(ext, "big")
    if length > MAX_SIGNAL_BYTES:
        return None, None
    mask = stream.read(4)
    payload = stream.read(length)
    if len(mask) != 4 or len(payload) != length:
        return None, None
    return opcode, bytes(value ^ mask[i % 4] for i, value in enumerate(payload))


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "MeshNetControlPlane/1"
    sys_version = ""

    @property
    def db(self):
        return self.server.db

    def log_message(self, fmt, *args):
        # Avoid leaking request bodies, signatures or message metadata into access logs.
        if os.environ.get("MESHNET_ACCESS_LOG", "0") == "1":
            super().log_message(fmt, *args)

    def _respond(self, status: int, value: dict):
        raw = json_bytes(value)
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(raw)

    def _body(self) -> bytes:
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            raise ApiError(400, "invalid Content-Length")
        if length < 0 or length > MAX_BODY:
            raise ApiError(413, "request body too large")
        body = self.rfile.read(length) if length else b""
        if len(body) != length:
            raise ApiError(400, "incomplete request body")
        return body

    def _json(self, body: bytes) -> dict:
        if not body:
            return {}
        try:
            value = json.loads(body.decode("utf-8"))
            if not isinstance(value, dict): raise ValueError("object required")
            return value
        except (UnicodeDecodeError, json.JSONDecodeError, ValueError):
            raise ApiError(400, "invalid JSON object")

    def _auth(self, body: bytes = b"") -> tuple[str, str]:
        device_id = self.headers.get("X-Mesh-Device", "")
        timestamp = self.headers.get("X-Mesh-Timestamp", "")
        nonce = self.headers.get("X-Mesh-Nonce", "")
        signature = self.headers.get("X-Mesh-Signature", "")
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,64}", device_id):
            raise ApiError(401, "missing/invalid device identity")
        if not timestamp.isdigit() or abs(now_s() - int(timestamp)) > CLOCK_SKEW_SECONDS:
            raise ApiError(401, "request timestamp outside allowed window")
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,96}", nonce):
            raise ApiError(401, "missing/invalid request nonce")
        with self.db.session() as conn:
            device = self.db.fetchone(conn,
                "SELECT public_key_b64,state FROM devices WHERE device_id=?", (device_id,))
        if not device or device["state"] != "ACTIVE":
            raise ApiError(401, "device is not enrolled/active")
        payload = request_signing_payload(timestamp, nonce, self.command, self.path, body)
        if not verify_request_signature(device["public_key_b64"], signature, payload):
            raise ApiError(401, "invalid device request signature")
        with self.db.session(write=True) as conn:
            inserted = self.db.execute(conn,
                "INSERT INTO request_nonces(device_id,nonce,created_at) VALUES(?,?,?) ON CONFLICT(device_id,nonce) DO NOTHING",
                (device_id, nonce, now_s()))
            if inserted.rowcount != 1:
                raise ApiError(409, "request nonce was already used")
            self.db.execute(conn, "DELETE FROM request_nonces WHERE created_at<?", (now_s() - 86400,))
        return device_id, signature

    def _route(self, method: str, body: bytes):
        path = urllib.parse.urlsplit(self.path).path
        actor, signature = self._auth(body)
        data = self._json(body)
        try:
            if method == "POST" and path == "/v1/devices/recovery-grants":
                return 201, self._create_recovery_grant(actor, data)
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/owner-link", path)
            if method == "PUT" and match:
                return 200, self._approve_owned_device(actor, match.group(1), data)
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/revocation-preview", path)
            if method == "GET" and match:
                return 200, self._preview_owned_device_revocation(actor, match.group(1))
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/revoke", path)
            if method == "POST" and match:
                return 200, self._revoke_owned_device(actor, match.group(1), data)
            if method == "GET" and path == "/v1/devices/owned":
                return 200, {"devices": self._list_owned_devices(actor)}
            if method == "GET" and path == "/v1/devices/revocations/pending":
                return 200, {"events": self._pending_device_revocations(actor)}
            match = re.fullmatch(r"/v1/devices/revocations/([A-Za-z0-9_-]{16,96})/ack", path)
            if method == "POST" and match:
                return 200, self._ack_device_revocation(actor, match.group(1))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/relay-offers", path)
            if method == "POST" and match:
                return 201, self._create_relay_offer(actor, signature, match.group(1), data)
            if method == "GET" and match:
                return 200, {"offers": self._list_relay_offers(actor, match.group(1))}
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/relay-offers/([A-Za-z0-9_-]{8,96})/withdraw", path)
            if method == "POST" and match:
                return 200, self._withdraw_relay_offer(actor, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/capacity", path)
            if method == "POST" and match:
                return 200, self._publish_gateway_capacity(actor, match.group(1), data)
            if method == "GET" and match:
                return 200, {"capacities": self._list_gateway_capacities(actor, match.group(1))}
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/allocate", path)
            if method == "POST" and match:
                return 201, self._allocate_gateway_capacity(actor, signature, match.group(1), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})/consent", path)
            if method == "POST" and match:
                return 200, self._record_settlement_consent(actor, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/sessions/([A-Za-z0-9_-]{16,64})/receiver-usage", path)
            if method == "POST" and match:
                return 201, self._record_receiver_usage(actor, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})/reconciliation", path)
            if method == "GET" and match:
                return 200, self._settlement_reconciliation(actor, match.group(1), match.group(2))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})/ledger", path)
            if method == "GET" and match:
                return 200, self._settlement_ledger(actor, match.group(1), match.group(2))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/cases/([A-Za-z0-9_-]{8,96})/evidence", path)
            if method == "POST" and match:
                return 201, self._create_dispute_evidence(actor, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/cases/([A-Za-z0-9_-]{8,96})/evidence/([A-Za-z0-9_-]{8,96})/access", path)
            if method == "POST" and match:
                return 200, self._access_dispute_evidence(actor, match.group(1), match.group(2), match.group(3), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/cases/([A-Za-z0-9_-]{8,96})/appeals", path)
            if method == "POST" and match:
                return 201, self._submit_dispute_appeal(actor, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/arbitrations/([A-Za-z0-9_-]{8,96})/replace", path)
            if method == "POST" and match:
                return 201, self._replace_arbitration_round(actor, signature, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/arbitrations/([A-Za-z0-9_-]{8,96})/rounds", path)
            if method == "GET" and match:
                return 200, {"rounds": self._list_arbitration_rounds(actor, match.group(1), match.group(2))}
            if method == "POST" and path == "/v1/groups":
                return 201, self._create_group(actor, signature, data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/members(?:/([A-Za-z0-9_-]{16,64}))?", path)
            if method == "POST" and match and match.group(2):
                return 200, self._add_member(actor, signature, match.group(1), match.group(2), data)
            if method == "DELETE" and match and match.group(2):
                return 200, self._remove_member(actor, signature, match.group(1), match.group(2))
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/prekeys", path)
            if method == "PUT" and match:
                return 200, self._publish_prekeys(actor, match.group(1), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/devices/([A-Za-z0-9_-]{16,64})/identity-bundle", path)
            if method == "GET" and match:
                return 200, self._identity_bundle(actor, match.group(1), match.group(2))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/devices/([A-Za-z0-9_-]{16,64})/prekey-bundle", path)
            if method == "GET" and match:
                return 200, self._consume_prekey_bundle(actor, match.group(1), match.group(2))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/messages", path)
            if method == "POST" and match:
                return 201, self._create_message(actor, signature, match.group(1), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/messages/([A-Za-z0-9_-]{8,96})/mutations", path)
            if method == "POST" and match:
                return 200, self._mutate_message(actor, signature, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/managers/([A-Za-z0-9_-]{16,64})/transition", path)
            if method == "PUT" and match:
                return 200, self._transition_manager(actor, signature, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/proposals", path)
            if method == "POST" and match:
                return 201, self._create_proposal(actor, signature, match.group(1), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/proposals/([A-Za-z0-9_-]{8,96})/votes", path)
            if method == "POST" and match:
                return 200, self._cast_vote(actor, signature, match.group(1), match.group(2), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/config", path)
            if method == "POST" and match:
                return 200, self._configure_gateway(actor, signature, match.group(1), data)
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/credentials", path)
            if method == "POST" and match:
                return 200, self._gateway_credentials(actor, match.group(1))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/turn-credentials", path)
            if method == "POST" and match:
                return 200, self._turn_credentials(actor, match.group(1))
            raise ApiError(404, "route not found")
        except ApiError:
            raise
        except Exception as exc:
            print(f"control-plane internal error: {type(exc).__name__}", flush=True)
            raise ApiError(500, "internal error")

    def do_GET(self):
        self.command = "GET"
        try:
            if self.path == "/healthz":
                with self.db.session() as conn:
                    self.db.execute(conn, "SELECT 1")
                return self._respond(200, {"status": "ok", "service": "meshnet-control-plane"})
            if self._maybe_websocket():
                return
            path = urllib.parse.urlsplit(self.path).path
            actor, _ = self._auth(b"")
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/revocation-preview", path)
            if match:
                return self._respond(200, self._preview_owned_device_revocation(actor, match.group(1)))
            if path == "/v1/devices/owned":
                return self._respond(200, {"devices": self._list_owned_devices(actor)})
            if path == "/v1/devices/revocations/pending":
                return self._respond(200, {"events": self._pending_device_revocations(actor)})
            if path == "/v1/devices/revocations/owned":
                return self._respond(200, {"events": self._owned_device_revocations(actor)})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/gateway/capacity", path)
            if match:
                return self._respond(200, {"capacities": self._list_gateway_capacities(actor, match.group(1))})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/relay-offers", path)
            if match:
                return self._respond(200, {"offers": self._list_relay_offers(actor, match.group(1))})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/arbitrations/([A-Za-z0-9_-]{8,96})/rounds", path)
            if match:
                return self._respond(200, {"rounds": self._list_arbitration_rounds(actor, match.group(1), match.group(2))})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/members", path)
            if match:
                return self._respond(200, {"members":self._group_members(actor, match.group(1))})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/managers", path)
            if match:
                return self._respond(200, self._manager_records(actor, match.group(1)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/sybil-readiness", path)
            if match:
                return self._respond(200, self._sybil_readiness(actor, match.group(1)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/e2ee-readiness", path)
            if match:
                return self._respond(200, self._e2ee_readiness(actor, match.group(1)))
            match = re.fullmatch(r"/v1/devices/([A-Za-z0-9_-]{16,64})/prekey-status", path)
            if match:
                if match.group(1) != actor:
                    raise ApiError(403, "devices may inspect only their own prekey status")
                with self.db.session() as conn:
                    signed = self.db.fetchone(conn, "SELECT key_id FROM signed_prekeys WHERE device_id=?", (actor,))
                    count = self.db.fetchone(conn,
                        "SELECT COUNT(*) AS count FROM one_time_prekeys WHERE device_id=? AND consumed_at IS NULL AND signature_b64 IS NOT NULL", (actor,))["count"]
                return self._respond(200, {"deviceId":actor,"signedPreKeyPublished":signed is not None,
                                           "unconsumedOneTimePrekeys":int(count)})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/devices/([A-Za-z0-9_-]{16,64})/identity-bundle", path)
            if match:
                return self._respond(200, self._identity_bundle(actor, match.group(1), match.group(2)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/devices/([A-Za-z0-9_-]{16,64})/prekey-bundle", path)
            if match:
                return self._respond(200, self._consume_prekey_bundle(actor, match.group(1), match.group(2)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/messages/([A-Za-z0-9_-]{8,96})", path)
            if match:
                return self._respond(200, self._message_status(actor, match.group(1), match.group(2)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/events", path)
            if match:
                after = int(urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query).get("after", ["0"])[0])
                if after < 0: raise ApiError(400, "invalid event cursor")
                return self._respond(200, {"events": self._group_events(actor, match.group(1), after)})
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})/reconciliation", path)
            if match:
                return self._respond(200, self._settlement_reconciliation(actor, match.group(1), match.group(2)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})/ledger", path)
            if match:
                return self._respond(200, self._settlement_ledger(actor, match.group(1), match.group(2)))
            match = re.fullmatch(r"/v1/settlements/([1-9A-HJ-NP-Za-km-z]{32,100})", path)
            if match:
                return self._respond(200, self._settlement_status(actor, match.group(1)))
            match = re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/proposals", path)
            if match:
                return self._respond(200, {"proposals": self._list_proposals(actor, match.group(1))})
            raise ApiError(404, "route not found")
        except ApiError as exc:
            self._respond(exc.status, {"error": exc.message, **exc.extra})
        except Exception as exc:
            print(f"GET error: {type(exc).__name__}", flush=True)
            self._respond(500, {"error": "internal error"})

    def do_POST(self):
        self.command = "POST"
        try:
            body = self._body()
            if self.path == "/v1/devices/enroll":
                return self._respond(201, self._enroll(body))
            if self.path == "/v1/devices/recover":
                return self._respond(201, self._redeem_recovery_grant(body))
            if self.path == "/internal/enrollment-tokens":
                return self._respond(201, self._create_enrollment_token(body))
            if self.path == "/internal/gateway/claim":
                return self._respond(200, self._gateway_claim(body))
            if self.path == "/internal/solana/settlement":
                return self._respond(200, self._ingest_settlement(body))
            if self.path == "/internal/gateway/usage":
                return self._respond(200, self._gateway_usage(body))
            status, result = self._route("POST", body)
            self._respond(status, result)
        except ApiError as exc:
            self._respond(exc.status, {"error": exc.message, **exc.extra})
        except Exception as exc:
            print(f"POST error: {type(exc).__name__}", flush=True)
            self._respond(500, {"error": "internal error"})

    def do_PUT(self):
        self.command = "PUT"
        try:
            status, result = self._route("PUT", self._body())
            self._respond(status, result)
        except ApiError as exc:
            self._respond(exc.status, {"error": exc.message, **exc.extra})
        except Exception as exc:
            print(f"PUT error: {type(exc).__name__}", flush=True)
            self._respond(500, {"error": "internal error"})

    def do_DELETE(self):
        self.command = "DELETE"
        try:
            status, result = self._route("DELETE", self._body())
            self._respond(status, result)
        except ApiError as exc:
            self._respond(exc.status, {"error": exc.message, **exc.extra})
        except Exception as exc:
            print(f"DELETE error: {type(exc).__name__}", flush=True)
            self._respond(500, {"error": "internal error"})

    def _create_enrollment_token(self, raw: bytes):
        supplied = self.headers.get("Authorization", "")
        secret = os.environ.get("MESHNET_ENROLLMENT_SECRET", "")
        expected = "Bearer " + secret
        if len(secret) < 32 or not hmac.compare_digest(supplied, expected):
            raise ApiError(401, "invalid operator enrollment authorization")
        data = self._json(raw)
        try:
            ttl = int(data.get("ttlSeconds", 900))
        except Exception:
            raise ApiError(400, "ttlSeconds must be an integer")
        if ttl < 60 or ttl > 86400:
            raise ApiError(400, "enrollment token lifetime must be 60..86400 seconds")
        token = b64u(secrets.token_bytes(32))
        token_hash = hashlib.sha256(token.encode("ascii")).hexdigest()
        created = now_s()
        expires = created + ttl
        with self.db.session(write=True) as conn:
            self.db.execute(conn,
                "DELETE FROM enrollment_tokens WHERE expires_at<? OR used_at<?",
                (created - 86400, created - 86400))
            self.db.execute(conn,
                "INSERT INTO enrollment_tokens(token_hash,created_at,expires_at) VALUES(?,?,?)",
                (token_hash, created, expires))
        # Raw invite is returned once. Only its SHA-256 digest is persisted.
        return {"token": token, "expiresAt": expires, "singleUse": True}

    def _enroll(self, raw: bytes):
        supplied = self.headers.get("Authorization", "")
        if not supplied.startswith("Bearer "):
            raise ApiError(401, "single-use enrollment token required")
        token = supplied[7:]
        if not re.fullmatch(r"[A-Za-z0-9_-]{32,96}", token):
            raise ApiError(401, "invalid enrollment token")
        token_hash = hashlib.sha256(token.encode("ascii")).hexdigest()
        data = self._json(raw)
        key_b64 = data.get("publicKey")
        if not isinstance(key_b64, str): raise ApiError(400, "publicKey required")
        try:
            _, device_id = p256_public_key(key_b64)
        except Exception:
            raise ApiError(400, "invalid P-256 device key")
        if data.get("deviceId") not in (None, device_id):
            raise ApiError(400, "device ID does not match public key")
        with self.db.session(write=True) as conn:
            invite = self.db.fetchone(conn,
                "SELECT expires_at,used_at FROM enrollment_tokens WHERE token_hash=?" + (" FOR UPDATE" if self.db.postgres else ""),
                (token_hash,))
            if not invite or invite["used_at"] is not None or invite["expires_at"] < now_s():
                raise ApiError(401, "enrollment token is invalid, expired or already used")
            existing = self.db.fetchone(conn, "SELECT public_key_b64,state FROM devices WHERE device_id=?", (device_id,))
            if existing and existing["public_key_b64"] != key_b64:
                raise ApiError(409, "device identity collision")
            if existing and existing["state"] == "REVOKED":
                raise ApiError(403, "revoked device cannot self re-enroll")
            current = now_s()
            self.db.execute(conn,
                "INSERT INTO devices(device_id,public_key_b64,state,created_at) VALUES(?,?,?,?) ON CONFLICT(device_id) DO NOTHING",
                (device_id, key_b64, "ACTIVE", current))
            root = self.db.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(device_id,))
            if root is None:
                self.db.execute(conn,
                    "INSERT INTO device_identity_roots(device_id,root_device_id,created_at,updated_at) VALUES(?,?,?,?)",
                    (device_id,device_id,current,current))
            updated = self.db.execute(conn,
                "UPDATE enrollment_tokens SET used_at=?,used_by_device_id=? WHERE token_hash=? AND used_at IS NULL AND expires_at>=?",
                (now_s(), device_id, token_hash, now_s()))
            if updated.rowcount != 1:
                raise ApiError(409, "enrollment token was consumed concurrently")
        return {"deviceId": device_id, "state": "ACTIVE", "signatureScheme": "P-256/SHA-256"}

    def _lock_group_event_stream(self, conn, group_id):
        """Serialize membership barriers against every message-event append on PostgreSQL."""
        if self.db.postgres:
            row = self.db.fetchone(conn,
                "SELECT group_id FROM mesh_groups WHERE group_id=? FOR UPDATE", (group_id,))
            if not row:
                raise ApiError(404, "group not found")

    def _create_group(self, actor, signature, data):
        group_id = data.get("groupId")
        if not isinstance(group_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}", group_id):
            raise ApiError(400, "groupId must be 8-96 URL-safe characters")
        quorum = int(data.get("quorumPercent", 50))
        if quorum < 1 or quorum > 100: raise ApiError(400, "quorumPercent must be 1..100")
        with self.db.session(write=True) as conn:
            self.db.execute(conn,
                "INSERT INTO mesh_groups(group_id,owner_device_id,quorum_percent,created_at) VALUES(?,?,?,?)",
                (group_id, actor, quorum, now_s()))
            self.db.execute(conn,
                "INSERT INTO group_members(group_id,device_id,role,state,joined_at,joined_after_seq) VALUES(?,?,?,?,?,?)",
                (group_id, actor, "owner", "ACTIVE", now_s(), 0))
            audit(self.db, conn, group_id, actor, "GROUP_CREATE", group_id, signature)
        return {"groupId": group_id, "owner": actor, "quorumPercent": quorum}

    def _add_member(self, actor, signature, group_id, target_id, data):
        role = data.get("role", "member")
        if role not in ("member", "manager", "arbitrator"): raise ApiError(400, "invalid member role")
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            owner = require_member(self.db, conn, group_id, actor); require_owner(owner)
            target = self.db.fetchone(conn, "SELECT state FROM devices WHERE device_id=?", (target_id,))
            if not target or target["state"] != "ACTIVE": raise ApiError(404, "target device not active")
            prior = self.db.fetchone(conn, "SELECT role,state FROM group_members WHERE group_id=? AND device_id=?", (group_id,target_id))
            if prior and prior["state"] == "ACTIVE": raise ApiError(409, "device is already a member")
            latest_event = self.db.fetchone(conn,
                "SELECT COALESCE(MAX(seq),0) AS seq FROM message_events WHERE group_id=?", (group_id,))
            joined_after_seq = int(latest_event["seq"] or 0)
            current = now_s()
            self.db.execute(conn,
                "INSERT INTO group_members(group_id,device_id,role,state,joined_at,joined_after_seq,revoked_at) VALUES(?,?,?,?,?,?,NULL) ON CONFLICT(group_id,device_id) DO UPDATE SET role=excluded.role,state='ACTIVE',joined_at=excluded.joined_at,joined_after_seq=excluded.joined_after_seq,revoked_at=NULL",
                (group_id,target_id,role,"ACTIVE",current,joined_after_seq))
            if role == "manager":
                self.db.execute(conn,
                    "INSERT INTO group_manager_records(group_id,manager_device_id,generation,state,suspended_at,updated_at) VALUES(?,?,0,'ACTIVE',NULL,?) "
                    "ON CONFLICT(group_id,manager_device_id) DO UPDATE SET generation=group_manager_records.generation+1,state='ACTIVE',suspended_at=NULL,updated_at=excluded.updated_at",
                    (group_id,target_id,current))
            audit(self.db, conn, group_id, actor, "MEMBER_ADD", target_id, signature)
        return {"groupId":group_id,"deviceId":target_id,"role":role,"state":"ACTIVE"}

    def _remove_member(self, actor, signature, group_id, target_id):
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            owner = require_member(self.db, conn, group_id, actor); require_owner(owner)
            if target_id == actor: raise ApiError(400, "owner cannot remove itself")
            prior = self.db.fetchone(conn,
                "SELECT role FROM group_members WHERE group_id=? AND device_id=? AND state='ACTIVE'",
                (group_id,target_id))
            if not prior: raise ApiError(404, "active member not found")
            current = now_s()
            cur = self.db.execute(conn,
                "UPDATE group_members SET state='REVOKED',revoked_at=? WHERE group_id=? AND device_id=? AND state='ACTIVE'",
                (current,group_id,target_id))
            if cur.rowcount != 1: raise ApiError(404, "active member not found")
            if prior["role"] == "manager":
                self.db.execute(conn,
                    "UPDATE group_manager_records SET state='REVOKED',generation=generation+1,updated_at=? "
                    "WHERE group_id=? AND manager_device_id=? AND state='ACTIVE'",
                    (current,group_id,target_id))
            audit(self.db, conn, group_id, actor, "MEMBER_REVOKE", target_id, signature)
        return {"groupId":group_id,"deviceId":target_id,"state":"REVOKED"}

    def _manager_records(self, actor, group_id):
        with self.db.session() as conn:
            require_member(self.db, conn, group_id, actor)
            group = self.db.fetchone(conn, "SELECT owner_device_id FROM mesh_groups WHERE group_id=?", (group_id,))
            rows = self.db.fetchall(conn,
                "SELECT r.manager_device_id,r.generation,r.state,r.suspended_at,r.updated_at,gm.state AS membership_state "
                "FROM group_manager_records r LEFT JOIN group_members gm "
                "ON gm.group_id=r.group_id AND gm.device_id=r.manager_device_id "
                "WHERE r.group_id=? ORDER BY r.updated_at DESC,r.manager_device_id",
                (group_id,))
        return {"groupId":group_id,"ownerDeviceId":group["owner_device_id"],"isOwner":actor == group["owner_device_id"],
                "managers":[{"managerDeviceId":row["manager_device_id"],"generation":int(row["generation"]),
                    "state":row["state"],"membershipState":row["membership_state"],
                    "suspendedAt":int(row["suspended_at"]) if row["suspended_at"] is not None else None,
                    "updatedAt":int(row["updated_at"])} for row in rows]}

    def _transition_manager(self, actor, signature, group_id, target_id, data):
        expected_generation = data.get("expectedGeneration")
        created_at_ms = data.get("createdAtMs")
        if type(expected_generation) is not int or type(created_at_ms) is not int:
            raise ApiError(400, "manager generation and timestamp must be JSON integers")
        action = data.get("action")
        if expected_generation < 0 or expected_generation >= 9_223_372_036_854_775_807:
            raise ApiError(400, "manager generation is outside the supported range")
        replacement_id = None
        if action == "SUSPEND":
            pass
        elif isinstance(action, str) and re.fullmatch(r"REPLACE:[A-Za-z0-9_-]{16,64}", action):
            replacement_id = action.split(":", 1)[1]
            if replacement_id == target_id:
                raise ApiError(400, "replacement manager must be a different device")
        else:
            raise ApiError(400, "action must be SUSPEND or REPLACE:<deviceId>")
        mutation_signature = data.get("authorizationSignature")
        if not isinstance(mutation_signature, str):
            raise ApiError(400, "owner-signed manager authorization is required")
        now_ms = now_s() * 1000
        if created_at_ms <= 0 or created_at_ms > now_ms + 300_000 or now_ms - created_at_ms > 24 * 60 * 60 * 1000:
            raise ApiError(400, "manager authorization timestamp outside allowed window")
        canonical = "|".join(("meshnet.manager.transition.v1", actor, target_id,
                              str(expected_generation), action, str(created_at_ms))).encode("utf-8")
        with self.db.session() as conn:
            signer = self.db.fetchone(conn, "SELECT public_key_b64,state FROM devices WHERE device_id=?", (actor,))
        if not signer or signer["state"] != "ACTIVE": raise ApiError(401, "manager authorization signer is not active")
        try:
            public_key, derived_id = p256_public_key(signer["public_key_b64"])
            if derived_id != actor: raise ValueError("owner identity binding mismatch")
            encoded_signature = b64u_decode(mutation_signature)
            if not 8 <= len(encoded_signature) <= 80 or b64u(encoded_signature) != mutation_signature:
                raise ValueError("non-canonical manager authorization signature")
            public_key.verify(encoded_signature,
                b"meshnet-detached-v1|meshnet.manager.transition.v1|" + canonical,
                ec.ECDSA(hashes.SHA256()))
        except (ValueError, InvalidSignature, TypeError):
            raise ApiError(401, "invalid owner manager-transition signature")
        current = now_s()
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            owner = require_member(self.db, conn, group_id, actor); require_owner(owner)
            manager = self.db.fetchone(conn,
                "SELECT generation,state FROM group_manager_records WHERE group_id=? AND manager_device_id=?",
                (group_id,target_id))
            member = self.db.fetchone(conn,
                "SELECT role,state FROM group_members WHERE group_id=? AND device_id=?",
                (group_id,target_id))
            if not manager or not member or member["state"] != "ACTIVE":
                raise ApiError(404, "manager record or active membership not found")
            if int(manager["generation"]) != expected_generation:
                raise ApiError(409, "stale manager generation", {"currentGeneration":int(manager["generation"])})
            next_generation = expected_generation + 1
            if action == "SUSPEND":
                if manager["state"] != "ACTIVE" or member["role"] != "manager":
                    raise ApiError(409, "only an active manager can be suspended")
                self.db.execute(conn,
                    "UPDATE group_members SET role='member' WHERE group_id=? AND device_id=? AND role='manager' AND state='ACTIVE'",
                    (group_id,target_id))
                self.db.execute(conn,
                    "UPDATE group_manager_records SET generation=?,state='SUSPENDED',suspended_at=?,updated_at=? "
                    "WHERE group_id=? AND manager_device_id=? AND generation=? AND state='ACTIVE'",
                    (next_generation,current,current,group_id,target_id,expected_generation))
                audit(self.db, conn, group_id, actor, "MANAGER_SUSPEND", target_id, signature)
                return {"groupId":group_id,"managerDeviceId":target_id,"generation":next_generation,"state":"SUSPENDED"}
            if manager["state"] != "SUSPENDED" or member["role"] != "member":
                raise ApiError(409, "manager must be suspended before replacement")
            candidate = self.db.fetchone(conn,
                "SELECT role,state FROM group_members WHERE group_id=? AND device_id=?",
                (group_id,replacement_id))
            if not candidate or candidate["state"] != "ACTIVE" or candidate["role"] not in ("member","arbitrator"):
                raise ApiError(409, "replacement must be an active member or arbitrator")
            active_candidate = self.db.fetchone(conn,
                "SELECT state FROM group_manager_records WHERE group_id=? AND manager_device_id=?",
                (group_id,replacement_id))
            if active_candidate and active_candidate["state"] == "ACTIVE":
                raise ApiError(409, "replacement is already an active manager")
            self.db.execute(conn,
                "UPDATE group_manager_records SET generation=?,state='REPLACED',updated_at=? "
                "WHERE group_id=? AND manager_device_id=? AND generation=? AND state='SUSPENDED'",
                (next_generation,current,group_id,target_id,expected_generation))
            self.db.execute(conn,
                "UPDATE group_members SET role='manager' WHERE group_id=? AND device_id=? AND state='ACTIVE'",
                (group_id,replacement_id))
            self.db.execute(conn,
                "INSERT INTO group_manager_records(group_id,manager_device_id,generation,state,suspended_at,updated_at) VALUES(?,?,1,'ACTIVE',NULL,?) "
                "ON CONFLICT(group_id,manager_device_id) DO UPDATE SET generation=group_manager_records.generation+1,state='ACTIVE',suspended_at=NULL,updated_at=excluded.updated_at",
                (group_id,replacement_id,current))
            audit(self.db, conn, group_id, actor, "MANAGER_REPLACE", target_id + "->" + replacement_id, signature)
            replacement_record = self.db.fetchone(conn,
                "SELECT generation FROM group_manager_records WHERE group_id=? AND manager_device_id=?",
                (group_id,replacement_id))
        return {"groupId":group_id,"previousManagerDeviceId":target_id,"managerDeviceId":replacement_id,
                "generation":int(replacement_record["generation"]),"state":"ACTIVE"}

    def _publish_prekeys(self, actor, target_id, data):
        if actor != target_id: raise ApiError(403, "devices may publish only their own prekeys")
        signed = data.get("signedPreKey")
        one_time = data.get("oneTimePreKeys", [])
        if not isinstance(signed, dict) or not isinstance(one_time, list) or len(one_time) > 100:
            raise ApiError(400, "invalid prekey payload")
        key_id = signed.get("keyId"); pub = signed.get("publicKey"); ed_pub = signed.get("ed25519PublicKey"); sig = signed.get("signature")
        try:
            if type(key_id) is not int or key_id < 1 or key_id > 2_147_483_647:
                raise ValueError("invalid signed prekey ID")
            signed_raw = b64u_decode(pub)
            ed_raw = b64u_decode(ed_pub)
            signature_raw = b64u_decode(sig)
            if (len(signed_raw) != 32 or b64u(signed_raw) != pub or
                    len(ed_raw) != 32 or b64u(ed_raw) != ed_pub or
                    not 8 <= len(signature_raw) <= 80 or b64u(signature_raw) != sig):
                raise ValueError("invalid signed prekey encoding")
        except Exception:
            raise ApiError(400, "signed prekey requires canonical 32-byte Curve25519 and Ed25519 keys plus canonical ECDSA signature")
        # Bind both Olm identity keys to the already-enrolled P-256 device identity.
        signed_payload = (b"meshnet-prekey-v1\n" + actor.encode("ascii") + b"\n" +
                          str(key_id).encode("ascii") + b"\n" + signed_raw + b"\n" + ed_raw)
        with self.db.session() as conn:
            identity_row = self.db.fetchone(conn,
                "SELECT public_key_b64,state FROM devices WHERE device_id=?", (actor,))
        if not identity_row or identity_row["state"] != "ACTIVE":
            raise ApiError(403, "device identity is not active")
        try:
            identity_key, derived_id = p256_public_key(identity_row["public_key_b64"])
            if derived_id != actor:
                raise ValueError("device identity mismatch")
            identity_key.verify(signature_raw,
                b"meshnet-detached-v1|meshnet.signed-prekey.v1|" + signed_payload,
                ec.ECDSA(hashes.SHA256()))
        except (ValueError, InvalidSignature, TypeError):
            raise ApiError(403, "signed prekey is not authenticated by the enrolled device identity")

        parsed_one_time = []
        seen_ids = set()
        for item in one_time:
            try:
                oid = item["keyId"]
                opub = item["publicKey"]
                osig = item["signature"]
                raw_key = b64u_decode(opub)
                raw_sig = b64u_decode(osig)
                if type(oid) is not int or oid < 1 or oid > 2_147_483_647 or len(raw_key) != 32 or b64u(raw_key) != opub:
                    raise ValueError()
                if not 8 <= len(raw_sig) <= 80 or b64u(raw_sig) != osig:
                    raise ValueError()
                if oid in seen_ids:
                    raise ValueError()
                seen_ids.add(oid)
                otk_payload = (b"meshnet-otk-v1\n" + actor.encode("ascii") + b"\n" +
                               str(oid).encode("ascii") + b"\n" + raw_key)
                identity_key.verify(raw_sig,
                    b"meshnet-detached-v1|meshnet.one-time-prekey.v1|" + otk_payload,
                    ec.ECDSA(hashes.SHA256()))
                parsed_one_time.append((oid, opub, osig))
            except (InvalidSignature, ValueError, TypeError, KeyError):
                raise ApiError(403, "one-time prekey is malformed or not signed by the enrolled device identity")
            except Exception:
                raise ApiError(400, "one-time prekeys require unique positive IDs, canonical Curve25519 keys and P-256 signatures")
        now = now_s()
        with self.db.session(write=True) as conn:
            previous = self.db.fetchone(conn,
                "SELECT key_id,public_key_b64,signature_b64,ed25519_public_key_b64 FROM signed_prekeys WHERE device_id=?", (actor,))
            if previous and key_id < int(previous["key_id"]):
                raise ApiError(409, "signed prekey ID rollback rejected")
            if previous and key_id == int(previous["key_id"]) and (
                    pub != previous["public_key_b64"] or ed_pub != previous["ed25519_public_key_b64"]):
                raise ApiError(409, "signed prekey ID cannot be reused with different key material")
            active_count = self.db.fetchone(conn,
                "SELECT COUNT(*) AS count FROM one_time_prekeys WHERE device_id=? AND consumed_at IS NULL AND signature_b64 IS NOT NULL", (actor,))["count"]
            existing_rows = {row["key_id"]: row for row in self.db.fetchall(conn,
                "SELECT key_id,public_key_b64,signature_b64 FROM one_time_prekeys WHERE device_id=?", (actor,))}
            existing_ids = set(existing_rows)
            for oid, opub, osig in parsed_one_time:
                previous_otk = existing_rows.get(oid)
                if previous_otk and previous_otk["public_key_b64"] != opub:
                    raise ApiError(409, "one-time prekey ID cannot be reused with different key material")
            additions = sum(1 for oid, _, _ in parsed_one_time if oid not in existing_ids)
            if int(active_count) + additions > 100:
                raise ApiError(409, "device already has the maximum 100 unconsumed one-time prekeys")
            self.db.execute(conn,
                "INSERT INTO signed_prekeys(device_id,key_id,public_key_b64,signature_b64,ed25519_public_key_b64,published_at) VALUES(?,?,?,?,?,?) ON CONFLICT(device_id) DO UPDATE SET key_id=excluded.key_id,public_key_b64=excluded.public_key_b64,signature_b64=excluded.signature_b64,ed25519_public_key_b64=excluded.ed25519_public_key_b64,published_at=excluded.published_at",
                (actor,key_id,pub,sig,ed_pub,now))
            accepted = 0
            for oid, opub, osig in parsed_one_time:
                previous_otk = existing_rows.get(oid)
                if previous_otk and previous_otk["signature_b64"] is None:
                    self.db.execute(conn,
                        "UPDATE one_time_prekeys SET signature_b64=? WHERE device_id=? AND key_id=? AND public_key_b64=? AND signature_b64 IS NULL",
                        (osig,actor,oid,opub))
                    accepted += 1
                    continue
                cursor = self.db.execute(conn,
                    "INSERT INTO one_time_prekeys(device_id,key_id,public_key_b64,signature_b64,published_at) VALUES(?,?,?,?,?) ON CONFLICT(device_id,key_id) DO NOTHING",
                    (actor,oid,opub,osig,now))
                accepted += max(0, cursor.rowcount)
            audit(self.db, conn, "_device_"+actor, actor, "PREKEY_PUBLISH", str(key_id), self.headers.get("X-Mesh-Signature", ""))
        return {"deviceId":actor,"signedPreKeyId":key_id,"oneTimePreKeysAccepted":accepted}

    def _group_members(self, actor, group_id):
        with self.db.session() as conn:
            require_member(self.db, conn, group_id, actor)
            rows = self.db.fetchall(conn,
                "SELECT gm.device_id,gm.role,gm.joined_at,gm.joined_after_seq,d.public_key_b64,r.root_device_id "
                "FROM group_members gm JOIN devices d ON d.device_id=gm.device_id LEFT JOIN device_identity_roots r ON r.device_id=gm.device_id "
                "WHERE gm.group_id=? AND gm.state='ACTIVE' AND d.state='ACTIVE' ORDER BY gm.device_id",
                (group_id,))
        return [{"deviceId":row["device_id"],"role":row["role"],"joinedAt":row["joined_at"],
                 "joinedAfterSeq":int(row["joined_after_seq"] or 0),
                 "publicKey":row["public_key_b64"],"identityOwnerId":row["root_device_id"]} for row in rows]

    def _sybil_readiness(self, actor, group_id):
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            rows=self.db.fetchall(conn,
                "SELECT gm.device_id,d.public_key_b64,r.root_device_id "
                "FROM group_members gm JOIN devices d ON d.device_id=gm.device_id "
                "LEFT JOIN device_identity_roots r ON r.device_id=gm.device_id "
                "WHERE gm.group_id=? AND gm.state='ACTIVE' AND d.state='ACTIVE' ORDER BY gm.device_id",
                (group_id,))
        if not rows:
            return {"available":False,"eligible":False,"reason":"empty_roster","identities":[]}
        if any(not row["root_device_id"] for row in rows):
            return {"available":False,"eligible":False,"reason":"unbound_device_identity","identities":[]}
        owners={}
        for row in rows:
            owner=row["root_device_id"]
            fingerprint=hashlib.sha256(b64u_decode(row["public_key_b64"])).hexdigest()
            owners.setdefault(owner,[]).append({"deviceId":row["device_id"],"fingerprint":fingerprint})
        violations=[owner for owner,devices in owners.items() if len(devices)>10]
        return {"available":True,"eligible":not violations,"identityCount":len(owners),
                "deviceCount":len(rows),"maxDevicesPerOwner":10,
                "identities":[{"ownerDeviceId":owner,"devices":devices,"deviceCount":len(devices)}
                              for owner,devices in sorted(owners.items())],
                "violatingOwnerIds":sorted(violations),
                "authority":"server-root-binding-backed-by-owner-signature-or-single-use-recovery"}

    def _e2ee_readiness(self, actor, group_id):
        """Expose readiness booleans only; public key material and private state remain separate."""
        with self.db.session() as conn:
            require_member(self.db, conn, group_id, actor)
            rows = self.db.fetchall(conn,
                "SELECT gm.device_id,gm.role,gm.joined_after_seq,sp.key_id,sp.ed25519_public_key_b64,\n"
                "(SELECT COUNT(*) FROM one_time_prekeys ot WHERE ot.device_id=gm.device_id AND ot.consumed_at IS NULL AND ot.signature_b64 IS NOT NULL) AS otk_count\n"
                "FROM group_members gm LEFT JOIN signed_prekeys sp ON sp.device_id=gm.device_id\n"
                "WHERE gm.group_id=? AND gm.state='ACTIVE' ORDER BY gm.device_id", (group_id,))
        members = []
        for row in rows:
            published = row["key_id"] is not None and bool(row["ed25519_public_key_b64"])
            otk_count = int(row["otk_count"] or 0)
            members.append({"deviceId":row["device_id"],"role":row["role"],
                            "joinedAfterSeq":int(row["joined_after_seq"] or 0),
                            "identityPublished":published,"availableOneTimePrekeys":otk_count,
                            "ready":published and otk_count > 0})
        return {"groupId":group_id,"memberCount":len(members),
                "readyCount":sum(1 for member in members if member["ready"]),
                "allReady":bool(members) and all(member["ready"] for member in members),
                "members":members}

    def _identity_bundle(self, actor, group_id, target_id):
        """Return authenticated public identity keys without consuming a one-time prekey."""
        with self.db.session() as conn:
            require_member(self.db, conn, group_id, actor)
            require_member(self.db, conn, group_id, target_id)
            signed = self.db.fetchone(conn,
                "SELECT key_id,public_key_b64,signature_b64,ed25519_public_key_b64,published_at FROM signed_prekeys WHERE device_id=?",
                (target_id,))
            identity = self.db.fetchone(conn,
                "SELECT public_key_b64 FROM devices WHERE device_id=? AND state='ACTIVE'", (target_id,))
        if not signed or not identity or not signed["ed25519_public_key_b64"]:
            raise ApiError(404, "recipient has no complete authenticated E2EE identity bundle")
        return {"deviceId":target_id,"signedPreKey":{
            "keyId":signed["key_id"],"publicKey":signed["public_key_b64"],
            "signature":signed["signature_b64"],"ed25519PublicKey":signed["ed25519_public_key_b64"],
            "devicePublicKey":identity["public_key_b64"],"publishedAt":signed["published_at"]}}

    def _consume_prekey_bundle(self, actor, group_id, target_id):
        with self.db.session(write=True) as conn:
            require_member(self.db, conn, group_id, actor)
            target_member = require_member(self.db, conn, group_id, target_id)
            signed = self.db.fetchone(conn, "SELECT key_id,public_key_b64,signature_b64,ed25519_public_key_b64,published_at FROM signed_prekeys WHERE device_id=?", (target_id,))
            identity = self.db.fetchone(conn, "SELECT public_key_b64 FROM devices WHERE device_id=? AND state='ACTIVE'", (target_id,))
            if not signed: raise ApiError(404, "recipient has no signed prekey")
            if not identity: raise ApiError(404, "recipient device identity is not active")
            one = self.db.fetchone(conn,
                "SELECT key_id,public_key_b64,signature_b64 FROM one_time_prekeys WHERE device_id=? AND consumed_at IS NULL AND signature_b64 IS NOT NULL ORDER BY key_id LIMIT 1" + (" FOR UPDATE" if self.db.postgres else ""),
                (target_id,))
            if one:
                self.db.execute(conn,
                    "UPDATE one_time_prekeys SET consumed_at=? WHERE device_id=? AND key_id=? AND consumed_at IS NULL",
                    (now_s(),target_id,one["key_id"]))
            return {"deviceId":target_id,"signedPreKey":{
                "keyId":signed["key_id"],"publicKey":signed["public_key_b64"],
                "signature":signed["signature_b64"],"ed25519PublicKey":signed["ed25519_public_key_b64"],"devicePublicKey":identity["public_key_b64"],"publishedAt":signed["published_at"]},
                "oneTimePreKey":({"keyId":one["key_id"],"publicKey":one["public_key_b64"],"signature":one["signature_b64"]} if one else None),
                "oneTimePreKeyAvailable":one is not None}

    def _create_message(self, actor, signature, group_id, data):
        message_id = data.get("messageId"); ciphertext = data.get("ciphertext")
        if not isinstance(message_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",message_id): raise ApiError(400,"invalid messageId")
        try:
            raw = b64u_decode(ciphertext)
            if not raw or len(raw) > MAX_MESSAGE_CIPHERTEXT: raise ValueError()
        except Exception:
            raise ApiError(400,"ciphertext must be non-empty base64url and <=256KiB")
        expiry = data.get("expiresAt")
        if expiry is not None:
            try: expiry = int(expiry)
            except Exception: raise ApiError(400,"invalid expiresAt")
            if expiry <= now_s() or expiry > now_s()+30*86400: raise ApiError(400,"expiry must be within 30 days")
        current = now_s()
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            require_member(self.db, conn, group_id, actor)
            old = self.db.fetchone(conn,"SELECT author_device_id,ciphertext_b64,revision FROM messages WHERE group_id=? AND message_id=?",(group_id,message_id))
            if old:
                if old["author_device_id"] == actor and old["ciphertext_b64"] == ciphertext:
                    return {"messageId":message_id,"revision":old["revision"],"idempotent":True}
                raise ApiError(409,"messageId already exists")
            self.db.execute(conn,
                "INSERT INTO messages(group_id,message_id,author_device_id,ciphertext_b64,revision,created_at,updated_at,expires_at) VALUES(?,?,?,?,1,?,?,?)",
                (group_id,message_id,actor,ciphertext,current,current,expiry))
            self.db.execute(conn,
                "INSERT INTO message_events(group_id,message_id,event_type,actor_device_id,revision,ciphertext_b64,request_signature_b64,created_at) VALUES(?,?,?,?,1,?,?,?)",
                (group_id,message_id,"CREATE",actor,ciphertext,signature,current))
            audit(self.db, conn, group_id, actor, "MESSAGE_CREATE", message_id, signature)
        return {"messageId":message_id,"revision":1,"createdAt":current,"idempotent":False}

    def _message_status(self, actor, group_id, message_id):
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            require_member(self.db, conn, group_id, actor)
            self._expire_messages(conn, group_id)
            row = self.db.fetchone(conn,
                "SELECT author_device_id,revision,created_at,updated_at,expires_at,deleted_at FROM messages WHERE group_id=? AND message_id=?",
                (group_id, message_id))
        if not row: raise ApiError(404, "message not found")
        return {
            "messageId": message_id, "authorDeviceId": row["author_device_id"],
            "revision": int(row["revision"]), "createdAt": int(row["created_at"]),
            "updatedAt": int(row["updated_at"]),
            "expiresAt": int(row["expires_at"]) if row["expires_at"] is not None else None,
            "deletedAt": int(row["deleted_at"]) if row["deleted_at"] is not None else None,
        }

    def _mutate_message(self, actor, signature, group_id, message_id, data):
        kind = data.get("kind"); expected = data.get("expectedRevision")
        if kind not in ("EDIT","DELETE"): raise ApiError(400,"kind must be EDIT or DELETE")
        try: expected = int(expected)
        except Exception: raise ApiError(400,"expectedRevision required")
        # An application-level detached signature binds the actor, group, message, next revision,
        # mutation kind and creation time. The enclosing HTTPS request is independently signed.
        mutation_actor = data.get("actorId")
        try:
            next_revision = int(data.get("revision"))
            created_at_ms = int(data.get("createdAtMs"))
            mutation_signature = data.get("mutationSignature")
        except Exception:
            raise ApiError(400,"signed mutation metadata required")
        if mutation_actor != actor or next_revision != expected + 1 or not isinstance(mutation_signature, str):
            raise ApiError(400,"signed mutation metadata mismatch")
        now_ms = now_s() * 1000
        if created_at_ms <= 0 or created_at_ms > now_ms + 300_000 or now_ms - created_at_ms > 30 * 86400 * 1000:
            raise ApiError(400,"mutation timestamp outside allowed window")
        canonical = "|".join(("meshnet.message.mutation.v1", group_id, message_id, actor,
                              str(next_revision), kind, str(created_at_ms))).encode("utf-8")
        signed_bytes = b"meshnet-detached-v1|meshnet.message.mutation.v1|" + canonical
        with self.db.session() as conn:
            signer = self.db.fetchone(conn, "SELECT public_key_b64,state FROM devices WHERE device_id=?", (actor,))
        if not signer or signer["state"] != "ACTIVE": raise ApiError(401,"mutation signer is not active")
        try:
            public_key, derived_id = p256_public_key(signer["public_key_b64"])
            if derived_id != actor: raise ValueError("device key binding mismatch")
            public_key.verify(b64u_decode(mutation_signature), signed_bytes, ec.ECDSA(hashes.SHA256()))
        except (ValueError, InvalidSignature, TypeError):
            raise ApiError(401,"invalid message mutation signature")
        ciphertext = data.get("ciphertext")
        if kind == "EDIT":
            try:
                raw=b64u_decode(ciphertext)
                if not raw or len(raw)>MAX_MESSAGE_CIPHERTEXT: raise ValueError()
            except Exception: raise ApiError(400,"edit ciphertext invalid")
        else: ciphertext = None
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            member = require_member(self.db, conn, group_id, actor)
            message = self.db.fetchone(conn,"SELECT * FROM messages WHERE group_id=? AND message_id=?",(group_id,message_id))
            if not message: raise ApiError(404,"message not found")
            if message["deleted_at"] is not None: raise ApiError(410,"message already deleted")
            if message["expires_at"] and message["expires_at"] <= now_s(): raise ApiError(410,"message expired")
            if expected != message["revision"]: raise ApiError(409,"stale message revision",{"currentRevision":message["revision"]})
            if kind == "EDIT" and actor != message["author_device_id"]: raise ApiError(403,"only the author may edit")
            if kind == "DELETE" and actor != message["author_device_id"] and member["role"] not in ("owner","manager"):
                raise ApiError(403,"author or moderator authority required")
            revision = expected + 1; current = now_s()
            if kind == "EDIT":
                cur = self.db.execute(conn,"UPDATE messages SET ciphertext_b64=?,revision=?,updated_at=? WHERE group_id=? AND message_id=? AND revision=? AND deleted_at IS NULL",
                    (ciphertext,revision,current,group_id,message_id,expected))
            else:
                cur = self.db.execute(conn,"UPDATE messages SET ciphertext_b64='',deleted_at=?,revision=?,updated_at=? WHERE group_id=? AND message_id=? AND revision=? AND deleted_at IS NULL",
                    (current,revision,current,group_id,message_id,expected))
            if cur.rowcount != 1: raise ApiError(409,"concurrent message mutation")
            self.db.execute(conn,
                "INSERT INTO message_events(group_id,message_id,event_type,actor_device_id,revision,ciphertext_b64,request_signature_b64,created_at) VALUES(?,?,?,?,?,?,?,?)",
                (group_id,message_id,kind,actor,revision,ciphertext,signature,current))
            audit(self.db,conn,group_id,actor,"MESSAGE_"+kind,message_id,signature)
        return {"messageId":message_id,"revision":revision,"kind":kind}

    def _expire_messages(self, conn, group_id):
        current=now_s()
        due=self.db.fetchall(conn,"SELECT message_id,revision FROM messages WHERE group_id=? AND deleted_at IS NULL AND expires_at IS NOT NULL AND expires_at<=?",(group_id,current))
        for item in due:
            revision=item["revision"]+1
            self.db.execute(conn,"UPDATE messages SET ciphertext_b64='',deleted_at=?,revision=?,updated_at=? WHERE group_id=? AND message_id=? AND deleted_at IS NULL",
                (current,revision,current,group_id,item["message_id"]))
            self.db.execute(conn,"INSERT INTO message_events(group_id,message_id,event_type,actor_device_id,revision,created_at) VALUES(?,?,?,?,?,?)",
                (group_id,item["message_id"],"EXPIRE","_system",revision,current))

    def _group_events(self, actor, group_id, after):
        with self.db.session(write=True) as conn:
            self._lock_group_event_stream(conn, group_id)
            require_member(self.db,conn,group_id,actor)
            membership = self.db.fetchone(conn,
                "SELECT joined_after_seq FROM group_members WHERE group_id=? AND device_id=? AND state='ACTIVE'",
                (group_id,actor))
            if not membership:
                raise ApiError(403, "active group membership required")
            visible_after = max(int(after), int(membership["joined_after_seq"] or 0))
            self._expire_messages(conn,group_id)
            rows=self.db.fetchall(conn,
                "SELECT e.seq,e.message_id,e.event_type,e.actor_device_id,e.revision,e.ciphertext_b64,e.created_at "
                "FROM message_events e WHERE e.group_id=? AND e.seq>? ORDER BY e.seq LIMIT 1000",
                (group_id,visible_after))
        return rows

    def _create_proposal(self, actor, signature, group_id, data):
        proposal_id=data.get("proposalId"); kind=data.get("kind","GOVERNANCE"); title=data.get("title"); payload_hash=data.get("payloadHash")
        if not isinstance(proposal_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",proposal_id): raise ApiError(400,"invalid proposalId")
        if kind not in ("GOVERNANCE","ARBITRATION"): raise ApiError(400,"invalid proposal kind")
        if not isinstance(title,str) or not 1<=len(title)<=180: raise ApiError(400,"title required (max 180)")
        if not isinstance(payload_hash,str) or not re.fullmatch(r"[a-f0-9]{64}",payload_hash): raise ApiError(400,"payloadHash must be SHA-256 hex")
        try: ends_at=int(data.get("endsAt"))
        except Exception: raise ApiError(400,"endsAt required")
        if ends_at <= now_s()+30 or ends_at > now_s()+30*86400: raise ApiError(400,"proposal deadline must be 30 seconds to 30 days")
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            group=self.db.fetchone(conn,"SELECT quorum_percent FROM mesh_groups WHERE group_id=?",(group_id,))
            case_parties=[]
            if kind == "ARBITRATION":
                eligible=data.get("arbitrators")
                if not isinstance(eligible,list) or len(set(eligible))!=len(eligible) or len(eligible)<3 or len(eligible)>21 or len(eligible)%2==0:
                    raise ApiError(400,"arbitration requires an odd panel of 3..21 devices")
                supplied_parties=data.get("casePartyIds",[])
                if not isinstance(supplied_parties,list) or len(set(supplied_parties))!=len(supplied_parties) or len(supplied_parties)>20:
                    raise ApiError(400,"casePartyIds must be a unique list of up to 20 device IDs")
                case_parties=supplied_parties
                if not case_parties:
                    raise ApiError(400,"arbitration requires at least one named case party")
                for party_id in case_parties:
                    if not isinstance(party_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",party_id):
                        raise ApiError(400,"invalid case-party device ID")
                    require_member(self.db,conn,group_id,party_id)
                if actor in case_parties or any(did in case_parties for did in eligible):
                    raise ApiError(403,"case parties and proposer cannot be selected as arbitrators")
                for did in eligible:
                    member=require_member(self.db,conn,group_id,did)
                    if member["role"] not in ("owner","manager","arbitrator"):
                        raise ApiError(403,"arbitration panel includes an ineligible member")
            else:
                eligible=[r["device_id"] for r in self.db.fetchall(conn,"SELECT device_id FROM group_members WHERE group_id=? AND state='ACTIVE' ORDER BY device_id",(group_id,))]
            if actor not in eligible: raise ApiError(403,"proposer is not eligible in the voter snapshot")
            self.db.execute(conn,
                "INSERT INTO proposals(proposal_id,group_id,kind,author_device_id,title,payload_hash,eligible_json,quorum_percent,ends_at,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,'OPEN',?)",
                (proposal_id,group_id,kind,actor,title,payload_hash,json.dumps(eligible,separators=(",",":")),group["quorum_percent"],ends_at,now_s()))
            if kind=="ARBITRATION" and case_parties:
                appeal_deadline=data.get("appealDeadline",ends_at*1000+7*86400*1000)
                if type(appeal_deadline) is not int or appeal_deadline<ends_at*1000 or appeal_deadline>ends_at*1000+30*86400*1000:
                    raise ApiError(400,"appeal deadline must be within 30 days after the arbitration vote deadline (milliseconds)")
                absolute_quorum=max(1,(len(eligible)*int(group["quorum_percent"])+99)//100)
                self.db.execute(conn,
                    "INSERT INTO dispute_cases(case_id,group_id,proposal_id,case_parties_json,appeal_deadline,current_round,generation,state,created_at) VALUES(?,?,?,?,?,1,1,'OPEN',?)",
                    (proposal_id,group_id,proposal_id,json.dumps(case_parties,separators=(",",":")),appeal_deadline,now_s()))
                self.db.execute(conn,
                    "INSERT INTO arbitration_rounds(case_id,round,proposal_id,panel_json,quorum,deadline,state,generation,created_at) VALUES(?,1,?,?,?,?, 'OPEN',1,?)",
                    (proposal_id,proposal_id,json.dumps(eligible,separators=(",",":")),absolute_quorum,ends_at,now_s()))
            audit(self.db,conn,group_id,actor,"PROPOSAL_CREATE",proposal_id,signature)
        return {"proposalId":proposal_id,"kind":kind,"eligible":eligible,"quorumPercent":group["quorum_percent"],"endsAt":ends_at,"status":"OPEN",
                "caseId":proposal_id if case_parties else None,"caseParties":case_parties}

    def _cast_vote(self, actor, signature, group_id, proposal_id, data):
        choice=data.get("choice")
        if choice not in ("YES","NO","ABSTAIN"): raise ApiError(400,"choice must be YES, NO or ABSTAIN")
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            proposal=self.db.fetchone(conn,"SELECT * FROM proposals WHERE proposal_id=? AND group_id=?",(proposal_id,group_id))
            if not proposal: raise ApiError(404,"proposal not found")
            if proposal["status"]!="OPEN" or now_s()>proposal["ends_at"]: raise ApiError(409,"proposal is not open")
            if actor not in json.loads(proposal["eligible_json"]): raise ApiError(403,"device not in frozen voter snapshot")
            try:
                self.db.execute(conn,"INSERT INTO votes(proposal_id,device_id,choice,signature_b64,created_at) VALUES(?,?,?,?,?)",
                    (proposal_id,actor,choice,signature,now_s()))
            except Exception:
                raise ApiError(409,"device already voted; votes are immutable")
            audit(self.db,conn,group_id,actor,"PROPOSAL_VOTE",proposal_id,signature)
            updated=finalize_proposal(self.db,conn,proposal_id,now_s())
            if proposal["kind"]=="ARBITRATION":
                round_row=self.db.fetchone(conn,"SELECT case_id,round,panel_json,quorum,deadline FROM arbitration_rounds WHERE proposal_id=?",(proposal_id,))
                if round_row:
                    panel=json.loads(round_row["panel_json"])
                    yes=int(updated["yes_count"]); no=int(updated["no_count"]); abstain=int(updated["abstain_count"])
                    state=("QUORUM_MET_YES" if yes>=int(round_row["quorum"]) else
                           "QUORUM_MET_NO" if no>=int(round_row["quorum"]) else
                           "TIED" if yes==no and yes+no+abstain==len(panel) else
                           "TIMED_OUT" if now_s()>int(round_row["deadline"]) and updated["status"]=="NO_QUORUM" else "OPEN")
                    self.db.execute(conn,"UPDATE arbitration_rounds SET state=? WHERE proposal_id=?",(state,proposal_id))
                    if updated["status"] in ("APPROVED","REJECTED"):
                        self.db.execute(conn,"UPDATE dispute_cases SET state='DECIDED' WHERE case_id=? AND state='OPEN'",(round_row["case_id"],))
        return {"proposalId":proposal_id,"choice":choice,"status":updated["status"],"yes":updated["yes_count"],"no":updated["no_count"],"abstain":updated["abstain_count"],"decidedAt":updated["decided_at"]}

    def _list_proposals(self, actor, group_id):
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            items=self.db.fetchall(conn,"SELECT proposal_id FROM proposals WHERE group_id=? ORDER BY created_at DESC LIMIT 200",(group_id,))
            result=[]
            for item in items:
                proposal=finalize_proposal(self.db,conn,item["proposal_id"],now_s())
                # Expose only the requesting member's own immutable choice, not other voters' identities.
                own_vote=self.db.fetchone(conn,"SELECT choice FROM votes WHERE proposal_id=? AND device_id=?",
                    (item["proposal_id"],actor))
                row=dict(proposal)
                row["my_vote"]=own_vote["choice"] if own_vote else None
                result.append(row)
            return result

    def _configure_gateway(self, actor, signature, group_id, data):
        enabled=data.get("enabled"); quota=data.get("dailyQuotaBytes",0)
        if not isinstance(enabled,bool): raise ApiError(400,"enabled boolean required")
        # Accept only a JSON integer. Python bool is an int subclass and float/string
        # coercion would silently turn malformed policy input into a different quota.
        if type(quota) is not int: raise ApiError(400,"dailyQuotaBytes must be a JSON integer")
        if quota<0 or quota>1_000_000_000_000: raise ApiError(400,"invalid daily quota")
        if enabled and quota<1_048_576: raise ApiError(400,"minimum enabled group quota is 1 MiB")
        with self.db.session(write=True) as conn:
            member=require_member(self.db,conn,group_id,actor); require_owner(member)
            # Serialize quota changes with credential issuance, which takes the same group row lock.
            group=self.db.fetchone(conn,"SELECT group_id FROM mesh_groups WHERE group_id=?" + (" FOR UPDATE" if self.db.postgres else ""),(group_id,))
            if not group: raise ApiError(404,"group not found")
            current=now_s(); day_start=current-(current%86400)
            committed=self.db.fetchone(conn,
                "SELECT COALESCE(SUM(bytes_up+bytes_down),0) AS total FROM gateway_sessions WHERE group_id=? AND created_at>=?",
                (group_id,day_start))["total"]
            reserved=self.db.fetchone(conn,
                "SELECT COALESCE(SUM(max_bytes-bytes_up-bytes_down),0) AS total FROM gateway_sessions WHERE group_id=? AND state IN ('ACTIVE','IN_USE') AND expires_at>?",
                (group_id,current))["total"]
            committed_bytes=int(committed or 0); reserved_bytes=int(reserved or 0)
            if enabled and quota < committed_bytes + reserved_bytes:
                raise ApiError(409,"new quota cannot be lower than today's committed usage plus outstanding session reservations",
                    {"committedBytes":committed_bytes,"reservedBytes":reserved_bytes,
                     "minimumQuotaBytes":committed_bytes+reserved_bytes})
            self.db.execute(conn,"UPDATE mesh_groups SET gateway_enabled=?,gateway_quota_bytes=? WHERE group_id=?",
                (enabled,quota,group_id))
            # Unclaimed tokens are revoked whenever the owner changes gateway policy. Already
            # claimed sessions keep their original byte reservation and are allowed to drain;
            # their reservation remains included in the quota floor above.
            revoked=self.db.execute(conn,
                "UPDATE gateway_sessions SET state='EXPIRED' WHERE group_id=? AND state='ACTIVE'",
                (group_id,)).rowcount
            audit(self.db,conn,group_id,actor,"GATEWAY_CONFIG",str(quota),signature)
        return {"groupId":group_id,"enabled":enabled,"dailyQuotaBytes":quota,
                "committedBytes":committed_bytes,"reservedBytes":reserved_bytes,
                "revokedUnclaimedSessions":max(0,int(revoked or 0)),
                "inUseSessionsDrain":True}

    def _gateway_credentials(self, actor, group_id):
        if os.environ.get("MESHNET_GATEWAY_ENABLED","false").lower()!="true": raise ApiError(503,"internet gateway is disabled by operator")
        secret=os.environ.get("MESHNET_GATEWAY_TOKEN_SECRET","")
        if len(secret)<32: raise ApiError(503,"gateway token secret is not configured")
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            group=self.db.fetchone(conn,"SELECT gateway_enabled,gateway_quota_bytes FROM mesh_groups WHERE group_id=?" + (" FOR UPDATE" if self.db.postgres else ""),(group_id,))
            if not group or not group["gateway_enabled"]: raise ApiError(403,"group internet gateway is not enabled")
            current=now_s(); day_start=current-(current%86400)
            committed=self.db.fetchone(conn,"SELECT COALESCE(SUM(bytes_up+bytes_down),0) AS total FROM gateway_sessions WHERE group_id=? AND created_at>=?",(group_id,day_start))["total"]
            reserved=self.db.fetchone(conn,"SELECT COALESCE(SUM(max_bytes-bytes_up-bytes_down),0) AS total FROM gateway_sessions WHERE group_id=? AND state IN ('ACTIVE','IN_USE') AND expires_at>?",(group_id,current))["total"]
            remaining=int(group["gateway_quota_bytes"])-int(committed)-int(reserved)
            if remaining<=0: raise ApiError(429,"daily group gateway quota exhausted")
            cap=min(remaining,int(os.environ.get("MESHNET_GATEWAY_SESSION_MAX_BYTES","104857600")))
            expires=current+int(os.environ.get("MESHNET_GATEWAY_TOKEN_TTL","300"))
            session_id=b64u(secrets.token_bytes(18))
            self.db.execute(conn,"INSERT INTO gateway_sessions(session_id,group_id,device_id,max_bytes,expires_at,created_at,state) VALUES(?,?,?,?,?,?,'ACTIVE')",
                (session_id,group_id,actor,cap,expires,current))
        payload=json_bytes({"v":1,"sid":session_id,"sub":actor,"gid":group_id,"exp":expires,"maxBytes":cap})
        token=b64u(payload)+"."+b64u(hmac.new(secret.encode(),payload,hashlib.sha256).digest())
        tls_enabled=os.environ.get("MESHNET_GATEWAY_TLS_ENABLED","false").lower()=="true"
        return {"proxy":os.environ.get("MESHNET_GATEWAY_HOST","localhost")+":"+os.environ.get("MESHNET_GATEWAY_PORT","3128"),"token":token,"expiresAt":expires,"maxBytes":cap,"protocol":"HTTP CONNECT over TLS (TCP 80/443 only)" if tls_enabled else "HTTP CONNECT (TCP 80/443 only; private interface only)"}

    def _gateway_claim(self, raw: bytes):
        secret=os.environ.get("MESHNET_GATEWAY_INGEST_SECRET","")
        supplied=self.headers.get("X-Gateway-Signature","")
        expected=hmac.new(secret.encode(),raw,hashlib.sha256).hexdigest() if len(secret)>=32 else ""
        if not expected or not hmac.compare_digest(supplied,expected): raise ApiError(401,"invalid gateway claim signature")
        data=self._json(raw)
        sid=str(data.get("sessionId",""))
        with self.db.session(write=True) as conn:
            sess=self.db.fetchone(conn,"SELECT * FROM gateway_sessions WHERE session_id=?" + (" FOR UPDATE" if self.db.postgres else ""),(sid,))
            if not sess or sess["state"]!="ACTIVE" or sess["expires_at"]<now_s():
                raise ApiError(409,"gateway session is unavailable")
            if data.get("groupId")!=sess["group_id"] or data.get("deviceId")!=sess["device_id"]:
                raise ApiError(403,"gateway claim binding mismatch")
            cur=self.db.execute(conn,"UPDATE gateway_sessions SET state='IN_USE' WHERE session_id=? AND state='ACTIVE'",(sid,))
            if cur.rowcount!=1: raise ApiError(409,"gateway token already claimed")
        return {"claimed":True,"sessionId":sid}

    def _gateway_usage(self, raw: bytes):
        secret=os.environ.get("MESHNET_GATEWAY_INGEST_SECRET","")
        supplied=self.headers.get("X-Gateway-Signature","")
        expected=hmac.new(secret.encode(),raw,hashlib.sha256).hexdigest() if len(secret)>=32 else ""
        if not expected or not hmac.compare_digest(supplied,expected): raise ApiError(401,"invalid gateway report signature")
        data=self._json(raw)
        sid=data.get("sessionId")
        seq=data.get("sequence")
        up=data.get("bytesUp")
        down=data.get("bytesDown")
        finished=data.get("finished",False)
        # Do not coerce JSON strings/floats/bools into counters. In particular,
        # bool("false") is True in Python and could prematurely close a quota session.
        if (not isinstance(sid,str) or type(seq) is not int or type(up) is not int
                or type(down) is not int or type(finished) is not bool):
            raise ApiError(400,"invalid gateway usage report types")
        event_id=f"{sid}:{seq}"
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",sid) or seq<1 or up<0 or down<0:
            raise ApiError(400,"invalid usage counters")
        with self.db.session(write=True) as conn:
            sess=self.db.fetchone(conn,"SELECT * FROM gateway_sessions WHERE session_id=?" + (" FOR UPDATE" if self.db.postgres else ""),(sid,))
            if not sess: raise ApiError(404,"gateway session not found")
            if data.get("groupId")!=sess["group_id"] or data.get("deviceId")!=sess["device_id"]: raise ApiError(403,"usage report session binding mismatch")
            if seq==sess["last_sequence"] and up==sess["bytes_up"] and down==sess["bytes_down"]:
                return {"accepted":True,"idempotent":True,"totalBytes":up+down,"finished":sess["state"]=="FINISHED"}
            if sess["state"]!="IN_USE" or sess["expires_at"]<now_s(): raise ApiError(409,"gateway session is not claimed, expired or closed")
            if seq<=sess["last_sequence"]: raise ApiError(409,"usage sequence replay")
            if up<int(sess["bytes_up"]) or down<int(sess["bytes_down"]): raise ApiError(409,"usage counters cannot decrease")
            total=up+down
            if total>int(sess["max_bytes"]): raise ApiError(429,"reported usage exceeds reserved quota")
            self.db.execute(conn,"INSERT INTO gateway_usage_events(event_id,session_id,group_id,device_id,bytes_up,bytes_down,sequence,signature_b64,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                (event_id,sid,sess["group_id"],sess["device_id"],up,down,seq,supplied,now_s()))
            self.db.execute(conn,"UPDATE gateway_sessions SET bytes_up=?,bytes_down=?,last_sequence=?,state=? WHERE session_id=?",
                (up,down,seq,"FINISHED" if finished else "IN_USE",sid))
        return {"accepted":True,"idempotent":False,"totalBytes":total,"finished":finished}

    def _ingest_settlement(self, raw: bytes):
        secret=os.environ.get("MESHNET_SETTLEMENT_INGEST_SECRET","")
        supplied=self.headers.get("X-Settlement-Signature","")
        expected=hmac.new(secret.encode(),raw,hashlib.sha256).hexdigest() if len(secret)>=32 else ""
        if not expected or not hmac.compare_digest(supplied,expected): raise ApiError(401,"invalid settlement worker signature")
        data=self._json(raw)
        program_id=os.environ.get("MESHNET_ESCROW_PROGRAM_ID","")
        mint_expected=os.environ.get("MESHNET_ESCROW_USDC_MINT","")
        if not program_id or data.get("programId")!=program_id: raise ApiError(403,"settlement program ID mismatch")
        if not mint_expected or data.get("mint")!=mint_expected: raise ApiError(403,"settlement mint mismatch")
        order=str(data.get("orderPda","")); tx=str(data.get("txSignature","")); status=data.get("status")
        amount=data.get("amountBaseUnits")
        slot=data.get("slot")
        block_time=data.get("blockTime",0)
        if type(amount) is not int or type(slot) is not int or type(block_time) is not int:
            raise ApiError(400,"settlement amounts, slot and blockTime must be JSON integers")
        if not re.fullmatch(r"[1-9A-HJ-NP-Za-km-z]{32,44}",order) or not re.fullmatch(r"[1-9A-HJ-NP-Za-km-z]{32,100}",tx):
            raise ApiError(400,"invalid Solana order/signature")
        if status not in ("RELEASED","REFUNDED") or amount<=0 or slot<=0:
            raise ApiError(400,"invalid terminal settlement event")
        with self.db.session(write=True) as conn:
            old=self.db.fetchone(conn,"SELECT * FROM settlement_events WHERE tx_signature=? OR order_pda=?",(tx,order))
            if old:
                if old["tx_signature"]==tx and old["order_pda"]==order and old["status"]==status and int(old["amount_base_units"])==amount:
                    return {"accepted":True,"idempotent":True,"status":status,"orderPda":order}
                raise ApiError(409,"order or transaction already has a different terminal settlement")
            matches=self.db.fetchall(conn,"SELECT * FROM settlement_agreements WHERE order_id=?",(order,))
            if len(matches)>1:
                raise ApiError(409,"settlement order is ambiguous across multiple group agreements")
            agreement=matches[0] if matches else None
            if agreement:
                if agreement["state"]!="BILATERALLY_CONSENTED" or int(agreement["amount_base_units"])!=amount:
                    raise ApiError(409,"chain settlement does not match an active bilateral agreement")
                if not agreement["buyer_signature_b64"] or not agreement["provider_signature_b64"]:
                    raise ApiError(409,"both counterparty signatures are required before settlement finality")
            self.db.execute(conn,"INSERT INTO settlement_events(tx_signature,order_pda,program_id,status,amount_base_units,slot,block_time,mint,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                (tx,order,program_id,status,amount,slot,block_time,mint_expected,now_s()))
            if agreement:
                next_state="CONFIRMED" if status=="RELEASED" else "REVERSED"
                changed=self.db.execute(conn,
                    "UPDATE wallet_ledger_entries SET state=?,sequence=sequence+1,chain_signature=?,confirmed_at=? "
                    "WHERE order_id=? AND owner_device_id IN (?,?) AND state='PENDING'",
                    (next_state,tx,now_s(),order,agreement["buyer_device_id"],agreement["provider_device_id"]))
                if changed.rowcount!=2:
                    raise ApiError(409,"pending bilateral wallet ledger rows are incomplete or already transitioned")
                agreement_state="FINALIZED" if status=="RELEASED" else "REVERSED"
                self.db.execute(conn,"UPDATE settlement_agreements SET state=?,updated_at=? WHERE group_id=? AND order_id=?",
                    (agreement_state,now_s(),agreement["group_id"],order))
        return {"accepted":True,"idempotent":False,"status":status,"orderPda":order,"txSignature":tx}

    def _settlement_status(self, actor, order_pda):
        with self.db.session() as conn:
            row=self.db.fetchone(conn,"SELECT tx_signature,order_pda,program_id,status,amount_base_units,slot,block_time,mint,created_at FROM settlement_events WHERE order_pda=?",(order_pda,))
        if not row: raise ApiError(404,"no finalized escrow settlement indexed for this order")
        # BIGINT token amounts must cross JSON as decimal text to avoid JavaScript IEEE-754 rounding.
        result=dict(row)
        result["amount_base_units"]=str(result["amount_base_units"])
        return result


    def _create_recovery_grant(self, actor, data):
        recovery_id = data.get("recoveryId")
        salt_b64 = data.get("salt")
        derived_b64 = data.get("derivedHash")
        iterations = data.get("iterations")
        expires_at = data.get("expiresAt")
        signature = data.get("signature")
        current = now_ms()
        if not isinstance(recovery_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,96}", recovery_id):
            raise ApiError(400, "invalid recoveryId")
        if type(iterations) is not int or not 210_000 <= iterations <= 2_000_000:
            raise ApiError(400, "recovery PBKDF2 iteration count is outside policy")
        if type(expires_at) is not int or not current + 60_000 <= expires_at <= current + 86_400_000:
            raise ApiError(400, "recovery grant expiry must be 60 seconds to 24 hours (milliseconds)")
        try:
            salt = b64u_decode(salt_b64); derived = b64u_decode(derived_b64)
        except Exception:
            raise ApiError(400, "invalid recovery verifier encoding")
        if not 16 <= len(salt) <= 64 or len(derived) != 32 or b64u(salt) != salt_b64 or b64u(derived) != derived_b64:
            raise ApiError(400, "invalid recovery verifier shape")
        canonical = "\n".join(("meshnet.device.recovery.grant.v1", actor, recovery_id, salt_b64,
            derived_b64, str(iterations), str(expires_at))).encode()
        with self.db.session(write=True) as conn:
            root=self.db.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(actor,))
            if not root or root["root_device_id"]!=actor:
                raise ApiError(403,"only the root owner device may create a recovery grant")
            if not verify_detached_device_signature(self.db, conn, actor, "meshnet.device.recovery.grant.v1", canonical, signature):
                raise ApiError(403, "recovery grant is not signed by the active owner device")
            # One outstanding verifier per owner; creating a new code invalidates the previous unused one.
            self.db.execute(conn,
                "UPDATE device_recovery_grants SET expires_at=? WHERE owner_device_id=? AND used_at IS NULL AND expires_at>?",
                (current, actor, current))
            self.db.execute(conn,
                "INSERT INTO device_recovery_grants(recovery_id,owner_device_id,salt_b64,derived_hash_b64,iterations,expires_at,created_at) VALUES(?,?,?,?,?,?,?)",
                (recovery_id, actor, salt_b64, derived_b64, iterations, expires_at, current))
        return {"recoveryId": recovery_id, "expiresAt": expires_at, "singleUse": True,
                "scope": "device-reenrollment-only", "restoresGroupMembership": False}

    def _redeem_recovery_grant(self, raw):
        data = self._json(raw)
        recovery_id = data.get("recoveryId"); code = data.get("code")
        device_id = data.get("deviceId"); public_key_b64 = data.get("publicKey")
        if not isinstance(recovery_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,96}", recovery_id):
            raise ApiError(400, "invalid recoveryId")
        if not isinstance(code, str) or not 32 <= len(code) <= 128 or not re.fullmatch(r"[A-Za-z0-9_-]+", code):
            raise ApiError(400, "recovery code must be a high-entropy base64url secret")
        try:
            key, derived_id = p256_public_key(public_key_b64)
        except Exception:
            raise ApiError(400, "invalid recovery device public key")
        if derived_id != device_id:
            raise ApiError(400, "device ID does not match the recovery public key")
        current = now_ms()
        with self.db.session(write=True) as conn:
            grant = self.db.fetchone(conn, "SELECT * FROM device_recovery_grants WHERE recovery_id=?", (recovery_id,))
            if not grant or grant["used_at"] is not None or int(grant["expires_at"]) <= current:
                raise ApiError(401, "recovery grant is missing, expired or already used")
            if grant["owner_device_id"] == device_id:
                raise ApiError(400, "recovery device must have a new identity")
            try:
                salt = b64u_decode(grant["salt_b64"])
                expected = b64u_decode(grant["derived_hash_b64"])
                actual = hashlib.pbkdf2_hmac("sha256", code.encode("ascii"), salt, int(grant["iterations"]), dklen=32)
            except Exception:
                raise ApiError(401, "recovery verifier is corrupt")
            if not hmac.compare_digest(actual, expected):
                raise ApiError(401, "recovery code is invalid")
            root=self.db.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(grant["owner_device_id"],))
            owner_root=root["root_device_id"] if root else grant["owner_device_id"]
            owned = self.db.fetchone(conn,
                "SELECT COUNT(*) AS count FROM owner_device_approvals WHERE owner_device_id=? AND state='ACTIVE'",
                (owner_root,))["count"]
            if int(owned) >= 9:
                raise ApiError(409, "owner device link limit reached; revoke an old linked device first")
            exists = self.db.fetchone(conn, "SELECT device_id FROM devices WHERE device_id=?", (device_id,))
            if exists:
                raise ApiError(409, "recovery public key is already enrolled")
            self.db.execute(conn,
                "INSERT INTO devices(device_id,public_key_b64,state,created_at,revoked_at) VALUES(?,?,'ACTIVE',?,NULL)",
                (device_id, public_key_b64, now_s()))
            fingerprint = hashlib.sha256(b64u_decode(public_key_b64)).hexdigest()
            self.db.execute(conn,
                "INSERT INTO owner_device_approvals(owner_device_id,linked_device_id,key_fingerprint,generation,state,source,approval_signature_b64,created_at,updated_at) VALUES(?,?,?,1,'ACTIVE','RECOVERY_CODE',NULL,?,?)",
                (owner_root, device_id, fingerprint, current, current))
            self.db.execute(conn,
                "INSERT INTO device_identity_roots(device_id,root_device_id,created_at,updated_at) VALUES(?,?,?,?)",
                (device_id,owner_root,now_s(),now_s()))
            updated = self.db.execute(conn,
                "UPDATE device_recovery_grants SET used_at=?,used_by_device_id=? WHERE recovery_id=? AND used_at IS NULL AND expires_at>?",
                (current, device_id, recovery_id, current))
            if updated.rowcount != 1:
                raise ApiError(409, "recovery grant was consumed concurrently")
        return {"deviceId": device_id, "ownerDeviceId": grant["owner_device_id"],
                "state": "ACTIVE", "recoveryLinked": True, "groupMembershipRestored": False}

    def _approve_owned_device(self, actor, target_id, data):
        fingerprint = data.get("fingerprint"); generation = data.get("generation")
        created_at = data.get("createdAt"); signature = data.get("signature")
        if not isinstance(fingerprint, str) or not re.fullmatch(r"[a-f0-9]{64}", fingerprint):
            raise ApiError(400, "invalid device fingerprint")
        if type(generation) is not int or generation < 1 or type(created_at) is not int or created_at <= 0:
            raise ApiError(400, "invalid owner device approval generation/timestamp")
        current = now_ms()
        if abs(current - created_at) > CLOCK_SKEW_SECONDS * 1000:
            raise ApiError(400, "owner device approval timestamp outside allowed window")
        canonical = "\n".join(("meshnet.owner-device-approval.v1", actor, target_id, fingerprint,
            str(generation), str(created_at))).encode()
        with self.db.session(write=True) as conn:
            actor_root=self.db.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(actor,))
            if not actor_root or actor_root["root_device_id"]!=actor:
                raise ApiError(403,"only the root owner device can approve linked devices")
            target = self.db.fetchone(conn, "SELECT public_key_b64,state FROM devices WHERE device_id=?", (target_id,))
            if not target or target["state"] != "ACTIVE":
                raise ApiError(404, "linked device is not enrolled and active")
            actual_fp = hashlib.sha256(b64u_decode(target["public_key_b64"])).hexdigest()
            if not hmac.compare_digest(actual_fp, fingerprint):
                raise ApiError(403, "linked device fingerprint does not match its enrolled key")
            if not verify_detached_device_signature(self.db, conn, actor, "meshnet.owner-device-approval.v1", canonical, signature):
                raise ApiError(403, "owner device approval signature is invalid")
            prior = self.db.fetchone(conn,
                "SELECT generation,state,created_at FROM owner_device_approvals WHERE owner_device_id=? AND linked_device_id=?",
                (actor, target_id))
            expected_generation = int(prior["generation"]) + 1 if prior else 1
            if generation != expected_generation:
                raise ApiError(409, "owner device approval generation conflict", {"expectedGeneration": expected_generation})
            count = self.db.fetchone(conn,
                "SELECT COUNT(*) AS count FROM owner_device_approvals WHERE owner_device_id=? AND state='ACTIVE' AND linked_device_id<>?",
                (actor, target_id))["count"]
            if (prior is None or prior["state"] != "ACTIVE") and int(count) >= 9:
                raise ApiError(409, "root device plus linked devices is limited to ten active identities")
            target_root=self.db.fetchone(conn,"SELECT root_device_id FROM device_identity_roots WHERE device_id=?",(target_id,))
            if target_root and target_root["root_device_id"] not in (target_id,actor):
                raise ApiError(409,"target device is already linked to another owner root")
            self.db.execute(conn,
                "INSERT INTO device_identity_roots(device_id,root_device_id,created_at,updated_at) VALUES(?,?,?,?) "
                "ON CONFLICT(device_id) DO UPDATE SET root_device_id=excluded.root_device_id,updated_at=excluded.updated_at",
                (target_id,actor,current,current))
            self.db.execute(conn,
                "INSERT INTO owner_device_approvals(owner_device_id,linked_device_id,key_fingerprint,generation,state,source,approval_signature_b64,created_at,updated_at) "
                "VALUES(?,?,?,?,'ACTIVE','OWNER_SIGNATURE',?,?,?) "
                "ON CONFLICT(owner_device_id,linked_device_id) DO UPDATE SET key_fingerprint=excluded.key_fingerprint,generation=excluded.generation,state='ACTIVE',source='OWNER_SIGNATURE',approval_signature_b64=excluded.approval_signature_b64,updated_at=excluded.updated_at",
                (actor, target_id, fingerprint, generation, signature, current if prior is None else int(prior["created_at"]), current))
        return {"ownerDeviceId": actor, "deviceId": target_id, "fingerprint": fingerprint,
                "generation": generation, "state": "ACTIVE", "maxDevicesIncludingRoot": 10}

    def _list_owned_devices(self, actor):
        with self.db.session() as conn:
            rows = self.db.fetchall(conn,
                "SELECT a.linked_device_id,a.key_fingerprint,a.generation,a.source,a.created_at,a.updated_at,d.public_key_b64,d.state AS device_state "
                "FROM owner_device_approvals a JOIN devices d ON d.device_id=a.linked_device_id "
                "WHERE a.owner_device_id=? AND a.state='ACTIVE' ORDER BY a.linked_device_id", (actor,))
        return [{"deviceId":r["linked_device_id"],"fingerprint":r["key_fingerprint"],"generation":int(r["generation"]),
                 "source":r["source"],"createdAt":int(r["created_at"]),"updatedAt":int(r["updated_at"]),
                 "publicKey":r["public_key_b64"],"deviceState":r["device_state"]} for r in rows]

    def _revocation_recipients(self, conn, target_id):
        rows = self.db.fetchall(conn,
            "SELECT DISTINCT recipient.device_id FROM group_members target "
            "JOIN group_members recipient ON recipient.group_id=target.group_id "
            "WHERE target.device_id=? AND target.state='ACTIVE' AND recipient.state='ACTIVE' AND recipient.device_id<>? "
            "ORDER BY recipient.device_id", (target_id,target_id))
        return [r["device_id"] for r in rows]

    def _preview_owned_device_revocation(self, actor, target_id):
        with self.db.session() as conn:
            approval = self.db.fetchone(conn,
                "SELECT key_fingerprint,generation FROM owner_device_approvals WHERE owner_device_id=? AND linked_device_id=? AND state='ACTIVE'",
                (actor,target_id))
            if not approval:
                raise ApiError(403, "device is not linked to this owner")
            recipients = self._revocation_recipients(conn,target_id)
        return {"deviceId":target_id,"fingerprint":approval["key_fingerprint"],
                "generation":int(approval["generation"])+1,"recipients":recipients,
                "eventDomain":"meshnet-device-revocation-v1"}

    def _revoke_owned_device(self, actor, target_id, data):
        event_id = data.get("eventId"); generation = data.get("generation")
        created_at = data.get("createdAt"); recipients = data.get("recipients")
        signature = data.get("signature")
        if not isinstance(event_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,96}",event_id):
            raise ApiError(400,"invalid revocation event ID")
        if type(generation) is not int or type(created_at) is not int or created_at <= 0:
            raise ApiError(400,"invalid revocation generation/timestamp")
        if not isinstance(recipients,list) or len(recipients)>256 or len(set(recipients))!=len(recipients):
            raise ApiError(400,"invalid required revocation recipient list")
        current=now_ms()
        if abs(current-created_at)>CLOCK_SKEW_SECONDS * 1000:
            raise ApiError(400,"revocation timestamp outside allowed window")
        with self.db.session(write=True) as conn:
            approval=self.db.fetchone(conn,
                "SELECT key_fingerprint,generation,state FROM owner_device_approvals WHERE owner_device_id=? AND linked_device_id=?",
                (actor,target_id))
            if not approval or approval["state"]!="ACTIVE":
                raise ApiError(403,"device is not actively linked to this owner")
            if generation!=int(approval["generation"])+1:
                raise ApiError(409,"revocation generation conflict",{"expectedGeneration":int(approval["generation"])+1})
            actual_recipients=self._revocation_recipients(conn,target_id)
            if recipients!=actual_recipients:
                raise ApiError(409,"revocation recipient snapshot changed",{"recipients":actual_recipients})
            canonical=("meshnet-device-revocation-v1\n"+target_id+"\n"+approval["key_fingerprint"]+"\n"+
                str(generation)+"\n"+str(created_at)+"\n"+"".join(x+"\n" for x in sorted(recipients))).encode()
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet-device-revocation-v1",canonical,signature):
                raise ApiError(403,"device revocation owner signature is invalid")
            target=self.db.fetchone(conn,"SELECT state FROM devices WHERE device_id=?",(target_id,))
            if not target or target["state"]!="ACTIVE":
                raise ApiError(409,"target device is already inactive")
            self.db.execute(conn,
                "INSERT INTO device_revocation_events(event_id,owner_device_id,target_device_id,key_fingerprint,generation,created_at,signature_b64,required_recipients_json) VALUES(?,?,?,?,?,?,?,?)",
                (event_id,actor,target_id,approval["key_fingerprint"],generation,created_at,signature,json.dumps(recipients,separators=(",",":"))))
            for recipient in recipients:
                self.db.execute(conn,
                    "INSERT INTO device_revocation_deliveries(event_id,recipient_device_id,acknowledged_at) VALUES(?,?,NULL)",
                    (event_id,recipient))
            self.db.execute(conn,"UPDATE devices SET state='REVOKED',revoked_at=? WHERE device_id=? AND state='ACTIVE'",(current,target_id))
            self.db.execute(conn,"UPDATE group_members SET state='REVOKED',revoked_at=? WHERE device_id=? AND state='ACTIVE'",(current,target_id))
            self.db.execute(conn,
                "UPDATE owner_device_approvals SET state='REVOKED',generation=?,updated_at=? WHERE linked_device_id=? AND state='ACTIVE'",
                (generation,current,target_id))
        return {"eventId":event_id,"deviceId":target_id,"generation":generation,"state":"REVOKED",
                "requiredRecipients":recipients,"deliveryPending":len(recipients)}

    def _pending_device_revocations(self, actor):
        with self.db.session() as conn:
            rows=self.db.fetchall(conn,
                "SELECT e.event_id,e.owner_device_id,e.target_device_id,e.key_fingerprint,e.generation,e.created_at,e.signature_b64,e.required_recipients_json,d.public_key_b64 "
                "FROM device_revocation_deliveries delivery JOIN device_revocation_events e ON e.event_id=delivery.event_id "
                "JOIN devices d ON d.device_id=e.owner_device_id "
                "WHERE delivery.recipient_device_id=? AND delivery.acknowledged_at IS NULL ORDER BY e.created_at,e.event_id LIMIT 100",
                (actor,))
        result=[]
        for r in rows:
            recipients=json.loads(r["required_recipients_json"])
            canonical=("meshnet-device-revocation-v1\n"+r["target_device_id"]+"\n"+r["key_fingerprint"]+"\n"+
                str(r["generation"])+"\n"+str(r["created_at"])+"\n"+"".join(x+"\n" for x in sorted(recipients))).encode()
            result.append({"eventId":r["event_id"],"ownerDeviceId":r["owner_device_id"],"ownerPublicKey":r["public_key_b64"],
                "deviceId":r["target_device_id"],"fingerprint":r["key_fingerprint"],"generation":int(r["generation"]),
                "createdAt":int(r["created_at"]),"recipients":recipients,"signature":r["signature_b64"],
                "canonicalPayload":b64u(canonical)})
        return result

    def _owned_device_revocations(self, actor):
        """Return the owner's recent revocation events and per-device ACK evidence."""
        with self.db.session() as conn:
            events = self.db.fetchall(conn,
                "SELECT event_id,target_device_id,key_fingerprint,generation,created_at,required_recipients_json "
                "FROM device_revocation_events WHERE owner_device_id=? "
                "ORDER BY created_at DESC,event_id DESC LIMIT 100",
                (actor,))
            if not events:
                return []
            event_ids = [row["event_id"] for row in events]
            placeholders = ",".join("?" for _ in event_ids)
            deliveries = self.db.fetchall(conn,
                "SELECT event_id,recipient_device_id,acknowledged_at "
                f"FROM device_revocation_deliveries WHERE event_id IN ({placeholders}) "
                "ORDER BY event_id,recipient_device_id",
                tuple(event_ids))

        by_event = {event_id: {} for event_id in event_ids}
        for row in deliveries:
            by_event[row["event_id"]][row["recipient_device_id"]] = row["acknowledged_at"]

        result = []
        for event in events:
            # The immutable, owner-signed recipient snapshot is authoritative. A missing
            # delivery row must remain unacknowledged rather than becoming NO_RECIPIENTS.
            required_recipients = json.loads(event["required_recipients_json"])
            if (not isinstance(required_recipients, list) or
                    any(not isinstance(device_id, str) for device_id in required_recipients) or
                    len(set(required_recipients)) != len(required_recipients)):
                raise RuntimeError("Stored device-revocation recipient snapshot is invalid")
            delivery_rows = by_event[event["event_id"]]
            recipients = []
            for device_id in required_recipients:
                acknowledged_at = delivery_rows.get(device_id)
                acknowledged = acknowledged_at is not None
                recipients.append({
                    "deviceId": device_id,
                    "status": "ACKNOWLEDGED" if acknowledged else "PENDING",
                    "acknowledged": acknowledged,
                    "acknowledgedAt": int(acknowledged_at) if acknowledged else None,
                })
            acknowledged = sum(1 for recipient in recipients if recipient["acknowledged"])
            pending = len(required_recipients) - acknowledged
            result.append({
                "eventId": event["event_id"],
                "deviceId": event["target_device_id"],
                "fingerprint": event["key_fingerprint"],
                "generation": int(event["generation"]),
                "createdAt": int(event["created_at"]),
                "state": "NO_RECIPIENTS" if not required_recipients else ("COMPLETE" if pending == 0 else "PENDING"),
                "complete": bool(required_recipients) and pending == 0,
                "requiredRecipientCount": len(required_recipients),
                "acknowledgedCount": acknowledged,
                "pendingCount": pending,
                "recipients": recipients,
            })
        return result

    def _ack_device_revocation(self, actor, event_id):
        with self.db.session(write=True) as conn:
            row=self.db.fetchone(conn,
                "SELECT acknowledged_at FROM device_revocation_deliveries WHERE event_id=? AND recipient_device_id=?",
                (event_id,actor))
            if not row:
                raise ApiError(403,"device is not a required revocation recipient")
            self.db.execute(conn,
                "UPDATE device_revocation_deliveries SET acknowledged_at=COALESCE(acknowledged_at,?) WHERE event_id=? AND recipient_device_id=?",
                (now_s(),event_id,actor))
        return {"eventId":event_id,"acknowledged":True}


    def _create_relay_offer(self, actor, signature, group_id, data):
        offer_id=data.get("offerId"); max_bytes=data.get("maxBytes"); expires_at=data.get("expiresAt")
        policy=data.get("legalPolicyVersion"); receipt=data.get("consentReceiptId"); consented_at=data.get("consentedAt")
        consent_signature=data.get("consentSignature")
        if not isinstance(offer_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",offer_id):
            raise ApiError(400,"invalid relay offer ID")
        if type(max_bytes) is not int or not 1 <= max_bytes <= 1_000_000_000_000:
            raise ApiError(400,"relay offer maxBytes outside policy")
        if not isinstance(policy,str) or not re.fullmatch(r"[A-Za-z0-9._-]{1,64}",policy):
            raise ApiError(400,"legalPolicyVersion is required")
        if not isinstance(receipt,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",receipt):
            raise ApiError(400,"invalid consent receipt ID")
        if type(expires_at) is not int or type(consented_at) is not int or consented_at <= 0 or expires_at <= now_ms():
            raise ApiError(400,"invalid relay offer consent timestamps")
        if consented_at > now_ms()+CLOCK_SKEW_SECONDS*1000 or now_ms()-consented_at > 24*3600*1000:
            raise ApiError(400,"relay consent timestamp outside policy window")
        canonical="|".join(("meshnet.relay.consent.v1",offer_id,actor,str(max_bytes),str(expires_at),policy,receipt,str(consented_at))).encode()
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.relay.consent.v1",canonical,consent_signature):
                raise ApiError(403,"relay offer lacks provider-signed consent")
            existing=self.db.fetchone(conn,"SELECT * FROM relay_offers WHERE offer_id=?",(offer_id,))
            if existing:
                same=(existing["group_id"]==group_id and existing["provider_device_id"]==actor and
                      int(existing["max_bytes"])==max_bytes and int(existing["expires_at"])==expires_at and
                      existing["legal_policy_version"]==policy and existing["consent_receipt_id"]==receipt and
                      int(existing["consented_at"])==consented_at)
                if not same:
                    raise ApiError(409,"relay offer ID is already bound to different immutable terms")
                return {"offerId":offer_id,"providerDeviceId":actor,"maxBytes":max_bytes,
                        "expiresAt":expires_at,"legalPolicyVersion":policy,"consentReceiptId":receipt,
                        "state":existing["state"],"idempotent":True,
                        "consentIsPolicyAcknowledgement":True,"legalComplianceCertified":False}
            self.db.execute(conn,
                "INSERT INTO relay_offers(offer_id,group_id,provider_device_id,max_bytes,expires_at,legal_policy_version,consent_receipt_id,consented_at,consent_signature_b64,state,created_at) "
                "VALUES(?,?,?,?,?,?,?,?,?,'ACTIVE',?)",
                (offer_id,group_id,actor,max_bytes,expires_at,policy,receipt,consented_at,consent_signature,now_ms()))
            audit(self.db,conn,group_id,actor,"RELAY_OFFER_CREATE",offer_id,signature)
        return {"offerId":offer_id,"providerDeviceId":actor,"maxBytes":max_bytes,"expiresAt":expires_at,
                "legalPolicyVersion":policy,"consentReceiptId":receipt,"state":"ACTIVE",
                "consentIsPolicyAcknowledgement":True,"legalComplianceCertified":False}

    def _list_relay_offers(self, actor, group_id):
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            rows=self.db.fetchall(conn,
                "SELECT offer_id,provider_device_id,max_bytes,expires_at,legal_policy_version,consent_receipt_id,consented_at,state,withdrawn_at "
                "FROM relay_offers WHERE group_id=? AND state='ACTIVE' AND expires_at>? ORDER BY created_at DESC LIMIT 200",
                (group_id,now_ms()))
        return [{"offerId":r["offer_id"],"providerDeviceId":r["provider_device_id"],"maxBytes":int(r["max_bytes"]),
                 "expiresAt":int(r["expires_at"]),"legalPolicyVersion":r["legal_policy_version"],
                 "consentReceiptId":r["consent_receipt_id"],"consentedAt":int(r["consented_at"]),
                 "state":r["state"],"withdrawnAt":r["withdrawn_at"]} for r in rows]

    def _withdraw_relay_offer(self, actor, group_id, offer_id, data):
        withdrawn_at=data.get("withdrawnAt"); receipt=data.get("consentReceiptId"); signature=data.get("signature")
        if type(withdrawn_at) is not int or withdrawn_at <= 0:
            raise ApiError(400,"invalid consent withdrawal timestamp")
        if abs(now_ms()-withdrawn_at)>24*3600*1000:
            raise ApiError(400,"consent withdrawal timestamp outside policy window")
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            offer=self.db.fetchone(conn,"SELECT * FROM relay_offers WHERE group_id=? AND offer_id=?",(group_id,offer_id))
            if not offer or offer["provider_device_id"]!=actor:
                raise ApiError(404,"relay offer not found for this provider")
            if offer["state"]!="ACTIVE":
                return {"offerId":offer_id,"state":offer["state"],"idempotent":True}
            if receipt!=offer["consent_receipt_id"] or withdrawn_at<int(offer["consented_at"]):
                raise ApiError(400,"withdrawal does not bind to the active consent receipt")
            canonical="|".join(("meshnet.relay.consent.withdraw.v1",offer_id,actor,receipt,str(withdrawn_at))).encode()
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.relay.consent.withdraw.v1",canonical,signature):
                raise ApiError(403,"consent withdrawal signature is invalid")
            self.db.execute(conn,
                "UPDATE relay_offers SET state='WITHDRAWN',withdrawn_at=?,withdrawal_signature_b64=? WHERE offer_id=? AND state='ACTIVE'",
                (withdrawn_at,signature,offer_id))
            audit(self.db,conn,group_id,actor,"RELAY_OFFER_WITHDRAW",offer_id,signature)
        return {"offerId":offer_id,"state":"WITHDRAWN","newAllocationsAllowed":False}

    def _publish_gateway_capacity(self, actor, group_id, data):
        quota=data.get("quotaBytes"); assigned=data.get("assignedBytes")
        issued=data.get("issuedAt"); expires=data.get("expiresAt"); signature=data.get("signature")
        if type(quota) is not int or type(assigned) is not int or quota<=0 or assigned<0 or assigned>quota:
            raise ApiError(400,"invalid gateway capacity values")
        if type(issued) is not int or type(expires) is not int or issued<=0 or expires<=now_ms() or expires-issued>600000:
            raise ApiError(400,"gateway capacity lease must expire within ten minutes")
        if issued>now_ms()+CLOCK_SKEW_SECONDS*1000 or now_ms()-issued>600000:
            raise ApiError(400,"gateway capacity lease timestamp outside policy")
        canonical="|".join(("meshnet.relay.gateway-capacity.v1",actor,str(quota),str(assigned),str(issued),str(expires))).encode()
        with self.db.session(write=True) as conn:
            member=require_member(self.db,conn,group_id,actor)
            if member["role"] not in ("owner","manager"):
                raise ApiError(403,"only an owner or manager may publish gateway capacity")
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.relay.gateway-capacity.v1",canonical,signature):
                raise ApiError(403,"gateway capacity lease signature is invalid")
            current=self.db.fetchone(conn,
                "SELECT assigned_bytes,expires_at FROM gateway_capacity_leases WHERE group_id=? AND gateway_device_id=?",
                (group_id,actor))
            if current and int(current["expires_at"])>now_ms() and assigned < int(current["assigned_bytes"]):
                raise ApiError(409,"gateway assigned bytes cannot move backwards within an active lease")
            if current and int(current["expires_at"])<=now_ms():
                # Expired lease reservations no longer consume capacity in the next lease epoch.
                assigned=0
            self.db.execute(conn,
                "INSERT INTO gateway_capacity_leases(group_id,gateway_device_id,quota_bytes,assigned_bytes,issued_at,expires_at,signature_b64) VALUES(?,?,?,?,?,?,?) "
                "ON CONFLICT(group_id,gateway_device_id) DO UPDATE SET quota_bytes=excluded.quota_bytes,assigned_bytes=excluded.assigned_bytes,issued_at=excluded.issued_at,expires_at=excluded.expires_at,signature_b64=excluded.signature_b64",
                (group_id,actor,quota,assigned,issued,expires,signature))
            audit(self.db,conn,group_id,actor,"GATEWAY_CAPACITY",str(quota),signature)
        return {"groupId":group_id,"gatewayId":actor,"quotaBytes":quota,"assignedBytes":assigned,
                "issuedAt":issued,"expiresAt":expires,"state":"ACTIVE"}

    def _list_gateway_capacities(self, actor, group_id):
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            rows=self.db.fetchall(conn,
                "SELECT gateway_device_id,quota_bytes,assigned_bytes,issued_at,expires_at,signature_b64 "
                "FROM gateway_capacity_leases WHERE group_id=? AND expires_at>? AND issued_at>=? ORDER BY gateway_device_id",
                (group_id,now_ms(),now_ms()-600000))
        return [{"gatewayId":r["gateway_device_id"],"quotaBytes":int(r["quota_bytes"]),
                 "assignedBytes":int(r["assigned_bytes"]),"issuedAt":int(r["issued_at"]),
                 "expiresAt":int(r["expires_at"]),"signature":r["signature_b64"]} for r in rows]

    def _allocate_gateway_capacity(self, actor, signature, group_id, data):
        transfer_id=data.get("transferId"); total=data.get("totalBytes")
        if not isinstance(transfer_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",transfer_id):
            raise ApiError(400,"invalid relay transfer ID")
        if type(total) is not int or not 1 <= total <= 1_000_000_000_000:
            raise ApiError(400,"invalid relay transfer byte count")
        now=now_ms()
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            existing=self.db.fetchall(conn,
                "SELECT gateway_device_id,assigned_bytes,expires_at FROM relay_allocations WHERE group_id=? AND transfer_id=? ORDER BY gateway_device_id",
                (group_id,transfer_id))
            if existing:
                reserved=sum(int(row["assigned_bytes"]) for row in existing)
                if reserved!=total or any(int(row["expires_at"])<=now for row in existing):
                    raise ApiError(409,"transfer ID already has a different or expired capacity reservation")
                return {"transferId":transfer_id,"totalBytes":total,
                        "allocations":[{"gatewayId":row["gateway_device_id"],"assignedBytes":int(row["assigned_bytes"])} for row in existing],
                        "expiresAt":min(int(row["expires_at"]) for row in existing),
                        "conserved":reserved==total,"dataPlaneConfigured":False,"idempotent":True,
                        "note":"Existing capacity reservation returned without changing gateway counters."}
            rows=self.db.fetchall(conn,
                "SELECT gateway_device_id,quota_bytes,assigned_bytes,issued_at,expires_at FROM gateway_capacity_leases "
                "WHERE group_id=? AND expires_at>? AND issued_at>=? ORDER BY gateway_device_id",
                (group_id,now,now-600000))
            capacities=[{"gatewayId":r["gateway_device_id"],"remaining":int(r["quota_bytes"])-int(r["assigned_bytes"]),
                         "expiresAt":int(r["expires_at"])} for r in rows]
            if not capacities or sum(x["remaining"] for x in capacities)<total:
                raise ApiError(409,"verified gateway pool does not have enough unreserved capacity")
            remaining=total; allocation={}
            while remaining:
                active=[x for x in capacities if x["remaining"]>0]
                if not active: raise ApiError(409,"gateway capacity was exhausted")
                base,extra=divmod(remaining,len(active)); progressed=0
                for idx,item in enumerate(active):
                    share=base+(1 if idx<extra else 0)
                    if share<=0: continue
                    take=min(item["remaining"],share)
                    if take:
                        allocation[item["gatewayId"]]=allocation.get(item["gatewayId"],0)+take
                        item["remaining"]-=take; progressed+=take
                if progressed<=0: raise ApiError(409,"gateway allocation could not make progress")
                remaining-=progressed
            expiry=min(x["expiresAt"] for x in capacities)
            for gateway_id,amount in allocation.items():
                changed=self.db.execute(conn,
                    "UPDATE gateway_capacity_leases SET assigned_bytes=assigned_bytes+? WHERE group_id=? AND gateway_device_id=? AND assigned_bytes+?<=quota_bytes AND expires_at>?",
                    (amount,group_id,gateway_id,amount,now))
                if changed.rowcount!=1: raise ApiError(409,"gateway capacity changed during allocation")
                allocation_id=b64u(secrets.token_bytes(18))
                self.db.execute(conn,
                    "INSERT INTO relay_allocations(allocation_id,group_id,transfer_id,gateway_device_id,assigned_bytes,expires_at,created_at) VALUES(?,?,?,?,?,?,?)",
                    (allocation_id,group_id,transfer_id,gateway_id,amount,expiry,now))
            audit(self.db,conn,group_id,actor,"RELAY_SPLIT_ALLOCATE",transfer_id, signature)
        return {"transferId":transfer_id,"totalBytes":total,"allocations":[{"gatewayId":k,"assignedBytes":v} for k,v in sorted(allocation.items())],
                "expiresAt":expiry,"conserved":sum(allocation.values())==total,
                "dataPlaneConfigured":False,"note":"Capacity is reserved atomically; each gateway still requires an independently deployed data-plane worker."}


    def _record_settlement_consent(self, actor, group_id, order_id, data):
        buyer=data.get("buyerDeviceId"); provider=data.get("providerDeviceId")
        amount=data.get("amountBaseUnits"); evidence=data.get("evidenceHash")
        created=data.get("createdAt"); signature=data.get("signature")
        if not re.fullmatch(r"[1-9A-HJ-NP-Za-km-z]{32,100}",order_id):
            raise ApiError(400,"invalid settlement order PDA")
        if not isinstance(buyer,str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",buyer) or not isinstance(provider,str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",provider) or buyer==provider:
            raise ApiError(400,"settlement requires distinct enrolled buyer and provider devices")
        if type(amount) is not int or not 1<=amount<=9_000_000_000_000:
            raise ApiError(400,"settlement amount outside local protocol bounds")
        if not isinstance(evidence,str) or not re.fullmatch(r"[a-f0-9]{64}",evidence) or type(created) is not int:
            raise ApiError(400,"settlement evidence digest and timestamp are required")
        if actor not in (buyer,provider):
            raise ApiError(403,"only a settlement counterparty may consent")
        if abs(now_ms()-created)>CLOCK_SKEW_SECONDS*1000:
            raise ApiError(400,"settlement consent timestamp outside allowed window")
        canonical="|".join(("meshnet.settlement.consent.v1",order_id,actor,str(amount),evidence,str(created))).encode()
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            require_member(self.db,conn,group_id,buyer); require_member(self.db,conn,group_id,provider)
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.settlement.consent.v1",canonical,signature):
                raise ApiError(403,"settlement consent is not signed by the submitting counterparty")
            existing=self.db.fetchone(conn,"SELECT * FROM settlement_agreements WHERE group_id=? AND order_id=?",(group_id,order_id))
            if existing is None:
                other_group=self.db.fetchone(conn,"SELECT group_id FROM settlement_agreements WHERE order_id=? LIMIT 1",(order_id,))
                if other_group and other_group["group_id"]!=group_id:
                    raise ApiError(409,"settlement order ID is already bound to another group")
            if existing:
                if (existing["buyer_device_id"]!=buyer or existing["provider_device_id"]!=provider or
                    int(existing["amount_base_units"])!=amount or existing["evidence_hash"]!=evidence):
                    raise ApiError(409,"settlement agreement terms cannot be changed after first consent")
                slot="buyer" if actor==buyer else "provider"
                old_sig=existing[slot+"_signature_b64"]
                if old_sig:
                    # Terms and submitting party were verified above. ECDSA signatures may be
                    # randomized, so the same immutable consent is idempotent even if re-signed.
                    return {"orderId":order_id,"state":existing["state"],"idempotent":True}
                column="buyer_signature_b64" if slot=="buyer" else "provider_signature_b64"
                time_column="buyer_created_at" if slot=="buyer" else "provider_created_at"
                self.db.execute(conn,f"UPDATE settlement_agreements SET {column}=?,{time_column}=?,updated_at=? WHERE group_id=? AND order_id=?",
                    (signature,created,now_ms(),group_id,order_id))
            else:
                slot="buyer" if actor==buyer else "provider"
                buyer_sig=signature if slot=="buyer" else None
                buyer_time=created if slot=="buyer" else None
                provider_sig=signature if slot=="provider" else None
                provider_time=created if slot=="provider" else None
                self.db.execute(conn,
                    "INSERT INTO settlement_agreements(order_id,group_id,buyer_device_id,provider_device_id,amount_base_units,evidence_hash,buyer_signature_b64,buyer_created_at,provider_signature_b64,provider_created_at,state,created_at,updated_at) "
                    "VALUES(?,?,?,?,?,?,?,?,?,?,'AWAITING_COUNTERPARTY',?,?)",
                    (order_id,group_id,buyer,provider,amount,evidence,buyer_sig,buyer_time,provider_sig,provider_time,now_ms(),now_ms()))
            row=self.db.fetchone(conn,"SELECT * FROM settlement_agreements WHERE group_id=? AND order_id=?",(group_id,order_id))
            both=bool(row["buyer_signature_b64"] and row["provider_signature_b64"])
            if both:
                self.db.execute(conn,"UPDATE settlement_agreements SET state='BILATERALLY_CONSENTED',updated_at=? WHERE group_id=? AND order_id=? AND state='AWAITING_COUNTERPARTY'",
                    (now_ms(),group_id,order_id))
                for owner,side in ((buyer,"DEBIT"),(provider,"CREDIT")):
                    self.db.execute(conn,
                        "INSERT OR IGNORE INTO wallet_ledger_entries(entry_id,owner_device_id,order_id,side,amount_base_units,state,sequence,chain_signature,confirmed_at,created_at) VALUES(?,?,?,?,?,'PENDING',1,NULL,NULL,?)",
                        (b64u(secrets.token_bytes(18)),owner,order_id,side,amount,now_ms()))
                audit(self.db,conn,group_id,actor,"SETTLEMENT_BILATERAL_CONSENT",order_id,signature)
            else:
                audit(self.db,conn,group_id,actor,"SETTLEMENT_PARTY_CONSENT",order_id,signature)
        return {"orderId":order_id,"state":"BILATERALLY_CONSENTED" if both else "AWAITING_COUNTERPARTY",
                "buyerConsented":both or bool((row["buyer_signature_b64"] if actor!=buyer else signature)),
                "providerConsented":both or bool((row["provider_signature_b64"] if actor!=provider else signature)),
                "mayReleaseEscrow":False,"requiresFinalizedChainEvent":True}

    def _record_receiver_usage(self, actor, group_id, session_id, data):
        transfer=data.get("transferId"); accepted=data.get("bytesAccepted"); delivered=data.get("bytesDelivered")
        signature=data.get("signature")
        if not isinstance(transfer,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",transfer):
            raise ApiError(400,"invalid transfer ID")
        if type(accepted) is not int or type(delivered) is not int or accepted<0 or delivered<0 or delivered>accepted:
            raise ApiError(400,"receiver usage byte counts are invalid")
        canonical="|".join(("meshnet.receiver-usage.v1",transfer,actor,str(accepted),str(delivered),session_id)).encode()
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            session=self.db.fetchone(conn,"SELECT * FROM gateway_sessions WHERE session_id=? AND group_id=?",(session_id,group_id))
            if not session or session["device_id"]!=actor or session["state"] not in ("IN_USE","FINISHED"):
                raise ApiError(403,"receiver attestation must belong to the authenticated gateway session device")
            if accepted>int(session["max_bytes"]) or delivered>int(session["bytes_down"]):
                raise ApiError(409,"receiver attestation exceeds reserved or gateway-observed downstream bytes")
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.receiver-usage.v1",canonical,signature):
                raise ApiError(403,"receiver usage signature is invalid")
            prior=self.db.fetchone(conn,"SELECT * FROM receiver_usage_attestations WHERE session_id=? AND transfer_id=?",(session_id,transfer))
            if prior:
                if int(prior["bytes_accepted"])==accepted and int(prior["bytes_delivered"])==delivered:
                    return {"sessionId":session_id,"transferId":transfer,"bytesDelivered":delivered,"idempotent":True}
                raise ApiError(409,"receiver usage attestation is immutable")
            self.db.execute(conn,
                "INSERT INTO receiver_usage_attestations(session_id,transfer_id,receiver_device_id,bytes_accepted,bytes_delivered,signature_b64,created_at) VALUES(?,?,?,?,?,?,?)",
                (session_id,transfer,actor,accepted,delivered,signature,now_s()))
        return {"sessionId":session_id,"transferId":transfer,"bytesDelivered":delivered,
                "gatewayObservedBytesDown":int(session["bytes_down"]),"signatureVerified":True,
                "payableByItself":False,"requiresBilateralSettlementAndFinality":True}

    def _settlement_reconciliation(self, actor, group_id, order_id):
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            agreement=self.db.fetchone(conn,"SELECT * FROM settlement_agreements WHERE group_id=? AND order_id=?",(group_id,order_id))
            event=self.db.fetchone(conn,"SELECT * FROM settlement_events WHERE order_pda=?",(order_id,))
            if not agreement or agreement["state"] not in ("BILATERALLY_CONSENTED","FINALIZED","REVERSED"):
                raise ApiError(404,"no bilateral counterparty agreement exists for this settlement")
            if actor not in (agreement["buyer_device_id"],agreement["provider_device_id"]):
                raise ApiError(403,"only settlement counterparties may inspect reconciliation")
            if not event:
                raise ApiError(404,"no finalized chain event is indexed for this order")
            if int(event["amount_base_units"])!=int(agreement["amount_base_units"]):
                raise ApiError(409,"finalized chain amount does not match bilateral consent")
            rows=self.db.fetchall(conn,
                "SELECT entry_id,owner_device_id,side,amount_base_units,state,sequence,chain_signature,confirmed_at FROM wallet_ledger_entries WHERE order_id=? AND owner_device_id IN (?,?) ORDER BY side",
                (order_id,agreement["buyer_device_id"],agreement["provider_device_id"]))
        entries=[]
        for r in rows:
            amount=int(r["amount_base_units"])
            entries.append({"entryId":r["entry_id"],"ownerDeviceId":r["owner_device_id"],"orderId":order_id,
                "debit":amount if r["side"]=="DEBIT" else 0,"credit":amount if r["side"]=="CREDIT" else 0,
                "state":r["state"],"sequence":int(r["sequence"]),"chainSignature":r["chain_signature"],
                "confirmedAt":r["confirmed_at"]})
        net=sum(x["credit"]-x["debit"] for x in entries)
        return {"orderId":order_id,"status":event["status"],"amountBaseUnits":str(event["amount_base_units"]),
                "mint":event["mint"],"programId":event["program_id"],"txSignature":event["tx_signature"],
                "slot":int(event["slot"]),"finalizedEventIndexed":True,"entries":entries,
                "arithmeticallyBalanced":bool(entries) and net==0,
                "financialAcceptance":"CHAIN_EVENT_ONLY_NOT_AUDITED_LEDGER"}

    def _settlement_ledger(self, actor, group_id, order_id):
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            agreement=self.db.fetchone(conn,"SELECT buyer_device_id,provider_device_id FROM settlement_agreements WHERE group_id=? AND order_id=?",(group_id,order_id))
            if not agreement or actor not in (agreement["buyer_device_id"],agreement["provider_device_id"]):
                raise ApiError(404,"settlement ledger is not available to this device")
            rows=self.db.fetchall(conn,
                "SELECT entry_id,owner_device_id,side,amount_base_units,state,sequence,chain_signature,confirmed_at FROM wallet_ledger_entries WHERE order_id=? AND owner_device_id=? ORDER BY side",
                (order_id,actor))
        return {"orderId":order_id,"entries":[{"entryId":r["entry_id"],"side":r["side"],
            "amountBaseUnits":str(r["amount_base_units"]),"state":r["state"],"sequence":int(r["sequence"]),
            "chainSignature":r["chain_signature"],"confirmedAt":r["confirmed_at"]} for r in rows],
            "moneyMovementProven":all(r["state"]=="CONFIRMED" and r["chain_signature"] for r in rows) and bool(rows)}


    def _case_authorized_viewers(self, conn, case):
        parties=json.loads(case["case_parties_json"])
        round_row=self.db.fetchone(conn,
            "SELECT panel_json FROM arbitration_rounds WHERE case_id=? AND round=?",
            (case["case_id"],case["current_round"]))
        panel=json.loads(round_row["panel_json"]) if round_row else []
        return set(parties)|set(panel)

    def _create_dispute_evidence(self, actor, group_id, case_id, data):
        evidence_id=data.get("evidenceId"); digest=data.get("digest")
        ciphertext=data.get("ciphertextB64"); visible=data.get("visibleTo")
        if not isinstance(evidence_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",evidence_id):
            raise ApiError(400,"invalid evidence ID")
        if not isinstance(visible,list) or not visible or len(visible)>32 or len(set(visible))!=len(visible):
            raise ApiError(400,"visibleTo must be a unique list of up to 32 case participants")
        if any(not isinstance(v,str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,64}",v) for v in visible):
            raise ApiError(400,"invalid evidence recipient")
        try:
            raw=b64u_decode(ciphertext)
        except Exception:
            raise ApiError(400,"evidence must be base64url encrypted payload")
        if not 1<=len(raw)<=1_048_576 or b64u(raw)!=ciphertext:
            raise ApiError(413,"encrypted evidence must be between 1 byte and 1 MiB")
        actual_digest=hashlib.sha256(raw).hexdigest()
        if digest!=actual_digest:
            raise ApiError(400,"evidence digest does not match ciphertext bytes")
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            case=self.db.fetchone(conn,"SELECT * FROM dispute_cases WHERE case_id=? AND group_id=?",(case_id,group_id))
            if not case or case["state"] not in ("OPEN","APPEALED"):
                raise ApiError(404,"open dispute case not found")
            allowed=self._case_authorized_viewers(conn,case)
            if actor not in allowed or not set(visible).issubset(allowed) or actor not in visible:
                raise ApiError(403,"evidence recipients must be case parties or the frozen arbitrator panel")
            for viewer in visible:
                require_member(self.db,conn,group_id,viewer)
            self.db.execute(conn,
                "INSERT INTO dispute_evidence(evidence_id,case_id,uploader_device_id,digest,ciphertext_b64,visible_to_json,size_bytes,created_at) VALUES(?,?,?,?,?,?,?,?)",
                (evidence_id,case_id,actor,digest,ciphertext,json.dumps(sorted(visible),separators=(",",":")),len(raw),now_s()))
            audit(self.db,conn,group_id,actor,"DISPUTE_EVIDENCE_UPLOAD",evidence_id,"")
        return {"caseId":case_id,"evidenceId":evidence_id,"digest":digest,"sizeBytes":len(raw),
                "encryptedAtRestByClient":True,"serverPlaintextAccess":False,"visibleTo":sorted(visible)}

    def _access_dispute_evidence(self, actor, group_id, case_id, evidence_id, data):
        viewer=data.get("viewerId"); expires=data.get("expiresAt"); signature=data.get("signature")
        if viewer!=actor or type(expires) is not int or not now_ms()<expires<=now_ms()+86400000:
            raise ApiError(400,"evidence access grant must bind this viewer and expire within 24 hours")
        canonical="|".join(("meshnet.dispute.evidence-acl.v1",evidence_id,actor,str(expires),case_id)).encode()
        with self.db.session() as conn:
            require_member(self.db,conn,group_id,actor)
            case=self.db.fetchone(conn,"SELECT * FROM dispute_cases WHERE case_id=? AND group_id=?",(case_id,group_id))
            evidence=self.db.fetchone(conn,"SELECT * FROM dispute_evidence WHERE evidence_id=? AND case_id=?",(evidence_id,case_id))
            if not case or not evidence:
                raise ApiError(404,"dispute evidence not found")
            allowed=self._case_authorized_viewers(conn,case)
            visible=set(json.loads(evidence["visible_to_json"]))
            if actor not in allowed or actor not in visible:
                raise ApiError(403,"viewer is not authorized for this case evidence")
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.dispute.evidence-acl.v1",canonical,signature):
                raise ApiError(403,"evidence access grant signature is invalid")
        return {"caseId":case_id,"evidenceId":evidence_id,"digest":evidence["digest"],
                "ciphertextB64":evidence["ciphertext_b64"],"expiresAt":expires,
                "serverDecrypted":False}

    def _submit_dispute_appeal(self, actor, group_id, case_id, data):
        appeal_id=data.get("appealId"); evidence_id=data.get("evidenceId")
        digest=data.get("digest"); created=data.get("createdAt"); signature=data.get("signature")
        if not isinstance(appeal_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",appeal_id):
            raise ApiError(400,"invalid appeal ID")
        if type(created) is not int or created<=0 or abs(now_ms()-created)>CLOCK_SKEW_SECONDS*1000:
            raise ApiError(400,"appeal timestamp outside allowed window")
        canonical="|".join(("meshnet.dispute.appeal.v1",case_id,evidence_id,digest,actor,str(created))).encode()
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            case=self.db.fetchone(conn,"SELECT * FROM dispute_cases WHERE case_id=? AND group_id=?",(case_id,group_id))
            evidence=self.db.fetchone(conn,"SELECT digest FROM dispute_evidence WHERE evidence_id=? AND case_id=?",(evidence_id,case_id))
            if not case or not evidence or actor not in json.loads(case["case_parties_json"]):
                raise ApiError(403,"only a named case party may appeal its evidence")
            if digest!=evidence["digest"] or now_ms()>int(case["appeal_deadline"]):
                raise ApiError(409,"appeal evidence or deadline is invalid")
            if not verify_detached_device_signature(self.db,conn,actor,"meshnet.dispute.appeal.v1",canonical,signature):
                raise ApiError(403,"appeal is not signed by the named case party")
            self.db.execute(conn,
                "INSERT INTO dispute_appeals(appeal_id,case_id,evidence_id,party_device_id,digest,signature_b64,created_at) VALUES(?,?,?,?,?,?,?)",
                (appeal_id,case_id,evidence_id,actor,digest,signature,created))
            self.db.execute(conn,"UPDATE dispute_cases SET state='APPEALED' WHERE case_id=? AND state IN ('OPEN','DECIDED')",(case_id,))
        return {"appealId":appeal_id,"caseId":case_id,"state":"APPEALED","bindingRuling":False}

    def _list_arbitration_rounds(self, actor, group_id, case_id):
        with self.db.session(write=True) as conn:
            require_member(self.db,conn,group_id,actor)
            case=self.db.fetchone(conn,"SELECT * FROM dispute_cases WHERE case_id=? AND group_id=?",(case_id,group_id))
            if not case:
                raise ApiError(404,"arbitration case not found")
            rows=self.db.fetchall(conn,"SELECT * FROM arbitration_rounds WHERE case_id=? ORDER BY round",(case_id,))
            result=[]
            for row in rows:
                proposal=finalize_proposal(self.db,conn,row["proposal_id"],now_s())
                yes=int(proposal["yes_count"]); no=int(proposal["no_count"]); abstain=int(proposal["abstain_count"])
                panel=json.loads(row["panel_json"])
                state=row["state"]
                if proposal["status"] in ("APPROVED","REJECTED"):
                    state="QUORUM_MET_YES" if proposal["status"]=="APPROVED" else "QUORUM_MET_NO"
                elif now_s()>int(row["deadline"]) and proposal["status"]=="NO_QUORUM":
                    state="TIMED_OUT"
                    self.db.execute(conn,"UPDATE arbitration_rounds SET state='TIMED_OUT' WHERE case_id=? AND round=? AND state='OPEN'",(case_id,row["round"]))
                result.append({"caseId":case_id,"round":int(row["round"]),"proposalId":row["proposal_id"],
                    "panel":panel,"quorum":int(row["quorum"]),"deadline":int(row["deadline"]),
                    "yes":yes,"no":no,"abstain":abstain,"missing":max(0,len(panel)-yes-no-abstain),
                    "state":state,"generation":int(row["generation"]),"replacedByRound":row["replaced_by_round"]})
        return result

    def _replace_arbitration_round(self, actor, signature, group_id, case_id, data):
        expected_generation=data.get("expectedGeneration"); proposal_id=data.get("proposalId")
        panel=data.get("arbitrators"); ends_at=data.get("endsAt")
        if type(expected_generation) is not int or not isinstance(proposal_id,str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,96}",proposal_id):
            raise ApiError(400,"invalid arbitration replacement identifiers")
        if not isinstance(panel,list) or len(panel)<3 or len(panel)>21 or len(panel)%2==0 or len(set(panel))!=len(panel):
            raise ApiError(400,"replacement panel must contain an odd 3..21 unique devices")
        if type(ends_at) is not int or not now_s()+30<=ends_at<=now_s()+30*86400:
            raise ApiError(400,"replacement round deadline must be 30 seconds to 30 days")
        with self.db.session(write=True) as conn:
            member=require_member(self.db,conn,group_id,actor)
            if member["role"] not in ("owner","manager"):
                raise ApiError(403,"owner or manager authority required for arbitrator replacement")
            case=self.db.fetchone(conn,"SELECT * FROM dispute_cases WHERE case_id=? AND group_id=?",(case_id,group_id))
            if not case or int(case["generation"])!=expected_generation or int(case["current_round"])<=0:
                raise ApiError(409,"arbitration case generation changed")
            current_round=int(case["current_round"])
            old=self.db.fetchone(conn,"SELECT * FROM arbitration_rounds WHERE case_id=? AND round=?",(case_id,current_round))
            old_proposal=finalize_proposal(self.db,conn,old["proposal_id"],now_s()) if old else None
            if not old or not old_proposal or now_s()<=int(old["deadline"]) or old_proposal["status"]!="NO_QUORUM":
                raise ApiError(409,"only a timed-out round without quorum may be replaced")
            parties=set(json.loads(case["case_parties_json"]))
            if actor in parties or any(not isinstance(d,str) or d in parties for d in panel):
                raise ApiError(400,"replacement panel cannot include a case party")
            for did in panel:
                candidate=require_member(self.db,conn,group_id,did)
                if candidate["role"] not in ("owner","manager","arbitrator"):
                    raise ApiError(403,"replacement panel contains an ineligible member")
            if actor not in panel:
                raise ApiError(403,"replacement proposer must be in the frozen panel")
            group=self.db.fetchone(conn,"SELECT quorum_percent FROM mesh_groups WHERE group_id=?",(group_id,))
            absolute_quorum=max(1,(len(panel)*int(group["quorum_percent"])+99)//100)
            next_round=current_round+1
            self.db.execute(conn,
                "INSERT INTO proposals(proposal_id,group_id,kind,author_device_id,title,payload_hash,eligible_json,quorum_percent,ends_at,status,created_at) "
                "SELECT ?,group_id,'ARBITRATION',?,title,payload_hash,?,quorum_percent,?,'OPEN',? FROM proposals WHERE proposal_id=?",
                (proposal_id,actor,json.dumps(panel,separators=(",",":")),ends_at,now_s(),old["proposal_id"]))
            self.db.execute(conn,"UPDATE arbitration_rounds SET state='TIMED_OUT',replaced_by_round=? WHERE case_id=? AND round=?",
                (next_round,case_id,current_round))
            self.db.execute(conn,
                "INSERT INTO arbitration_rounds(case_id,round,proposal_id,panel_json,quorum,deadline,state,generation,created_at) VALUES(?,?,?,?,?,?,'OPEN',?,?)",
                (case_id,next_round,proposal_id,json.dumps(panel,separators=(",",":")),absolute_quorum,ends_at,expected_generation+1,now_s()))
            self.db.execute(conn,
                "UPDATE dispute_cases SET current_round=?,generation=generation+1 WHERE case_id=? AND generation=?",
                (next_round,case_id,expected_generation))
            audit(self.db,conn,group_id,actor,"ARBITRATION_PANEL_REPLACE",case_id,signature)
        return {"caseId":case_id,"round":next_round,"proposalId":proposal_id,"panel":panel,
                "quorum":absolute_quorum,"endsAt":ends_at,"previousRoundImmutable":True,"generation":expected_generation+1}

    def _turn_credentials(self, actor, group_id):
        with self.db.session() as conn: require_member(self.db,conn,group_id,actor)
        secret=os.environ.get("MESHNET_TURN_SHARED_SECRET","")
        host=os.environ.get("MESHNET_TURN_HOST","")
        if len(secret)<32 or not host: raise ApiError(503,"TURN service is not configured")
        ttl=min(3600,max(60,int(os.environ.get("MESHNET_TURN_CREDENTIAL_TTL","600"))))
        expiry=now_s()+ttl
        username=f"{expiry}:{actor}"
        password=base64.b64encode(hmac.new(secret.encode(),username.encode(),hashlib.sha1).digest()).decode("ascii")
        urls=[f"turn:{host}:3478?transport=udp",f"turn:{host}:3478?transport=tcp"]
        if os.environ.get("MESHNET_TURN_TLS_ENABLED","false").lower()=="true": urls.append(f"turns:{host}:5349?transport=tcp")
        return {"iceServers":[{"urls":urls,"username":username,"credential":password}],"expiresAt":expiry}

    def _maybe_websocket(self):
        parts=urllib.parse.urlsplit(self.path)
        match=re.fullmatch(r"/v1/groups/([A-Za-z0-9_-]{8,96})/calls/([A-Za-z0-9_-]{8,96})/signal",parts.path)
        if not match or self.headers.get("Upgrade","").lower()!="websocket": return False
        device, _=self._auth(b"")
        with self.db.session() as conn: require_member(self.db,conn,match.group(1),device)
        key=self.headers.get("Sec-WebSocket-Key","")
        if not key or self.headers.get("Sec-WebSocket-Version")!="13":
            self._respond(400,{"error":"invalid websocket handshake"}); return True
        try: decoded=base64.b64decode(key,validate=True)
        except Exception: self._respond(400,{"error":"invalid websocket key"}); return True
        if len(decoded)!=16: self._respond(400,{"error":"invalid websocket key"}); return True
        accept=base64.b64encode(hashlib.sha1((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
        self.send_response(101,"Switching Protocols")
        self.send_header("Upgrade","websocket"); self.send_header("Connection","Upgrade"); self.send_header("Sec-WebSocket-Accept",accept)
        self.end_headers()
        self.wfile.flush()
        self._websocket_loop(match.group(1),match.group(2),device)
        return True

    def _websocket_loop(self, group_id, room_id, device_id):
        peer=WebSocketPeer(self,group_id,room_id,device_id); key=(group_id,room_id)
        with ROOMS_LOCK: ROOMS.setdefault(key,set()).add(peer)
        try:
            while True:
                opcode,payload=read_ws_frame(self.rfile)
                if opcode is None: break
                if opcode==8: break
                if opcode==9:
                    # Respond to pings to keep idle mobile networks alive.
                    frame=bytes([0x8A,len(payload)])+payload
                    self.wfile.write(frame); self.wfile.flush(); continue
                if opcode!=1: continue
                try:
                    with self.db.session() as conn:
                        require_member(self.db, conn, group_id, device_id)
                except ApiError:
                    break
                try:
                    data=json.loads(payload.decode("utf-8"))
                    kind=data.get("type"); target=data.get("to"); content=data.get("payload")
                    if kind not in ("offer","answer","ice","hangup") or not isinstance(content,(dict,str,type(None))): continue
                    if len(payload)>MAX_SIGNAL_BYTES: continue
                    outgoing={"type":kind,"from":device_id,"payload":content,"at":now_s()}
                    if target is not None and not isinstance(target,str): continue
                except Exception: continue
                with ROOMS_LOCK:
                    peers=list(ROOMS.get(key,set()))
                for other in peers:
                    if other is peer or (target and target!=other.device_id): continue
                    other.send(outgoing)
        finally:
            peer.closed=True
            with ROOMS_LOCK:
                peers=ROOMS.get(key)
                if peers:
                    peers.discard(peer)
                    if not peers: ROOMS.pop(key,None)

    def _send_error(self, exc: ApiError):
        try: self._respond(exc.status,{"error":exc.message,**exc.extra})
        except OSError: pass


class Server(ThreadingHTTPServer):
    daemon_threads=True
    allow_reuse_address=True
    def __init__(self,address,handler):
        self.db=DB
        super().__init__(address,handler)


def main():
    DB.initialize()
    host=os.environ.get("MESHNET_BIND_HOST","0.0.0.0")
    port=int(os.environ.get("MESHNET_CONTROL_PLANE_PORT","8080"))
    print(f"MeshNet control plane listening on {host}:{port} ({'postgres' if DB.postgres else 'sqlite'})",flush=True)
    Server((host,port),Handler).serve_forever()


if __name__ == "__main__":
    main()
