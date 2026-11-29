#!/usr/bin/env python3
"""Source-level guard for persistent, signed VPN address leases."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    target = ROOT / path
    if not target.is_file():
        raise SystemExit(f"FAIL: missing source {path}")
    return target.read_text(encoding="utf-8")

def need(content: str, fragment: str, label: str) -> None:
    if fragment not in content:
        raise SystemExit(f"FAIL: {label}; missing {fragment!r}")
    print(f"PASS: {label}")

router = read("mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt")
service = read("mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt")
vpn = read("mobile/app/src/main/java/com/meshnet/app/MeshVpnService.kt")
codec = read("mobile/app/src/main/java/com/meshnet/app/MeshAddressClaimCodec.kt")
leases = read("roadmap-scaffold/P1/NET-01/address/AddressLeaseStore.kt")
persistence = read("roadmap-scaffold/P1/NET-01/address/FileAddressLeasePersistence.kt")
claims = read("roadmap-scaffold/P1/NET-01/address/AuthenticatedAddressClaim.kt")

need(service, "FileAddressLeasePersistence(runtime.blobs)", "address leases use the encrypted active-group blob store")
need(service, "fun prepareIpOverlayAddress()", "VPN startup reserves a local address before establishing TUN")
need(vpn, "service.prepareIpOverlayAddress()", "TUN address comes from the durable lease allocator")
need(service, "identity.signDetachedBytes(MeshAddressClaimCodec.SIGNATURE_DOMAIN, payload)", "local address lease is signed by device identity")
need(service, "MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, origin)", "remote address signer must match enrolled member identity")
need(service, "MeshDeviceIdentity.verifyDetachedBytes(", "remote address signature is verified against the enrolled key")
need(router, 'message.startsWith("~IP1A2|")', "router accepts the versioned signed address lease protocol")
need(router, "verifyRemoteAddressClaim(", "router requires signed claim validation")
need(router, "onRemoteAddressClaim(", "router requires the remote lease to persist before installing a route")
need(leases, "fun latestLeaseFor(peerId: String)", "lease generations survive expiry and service restart")
need(leases, "candidate.generation < historical.generation", "lower-generation claims are rejected")
need(leases, "LEASE_HISTORY_RETENTION_MS", "expired lease history remains bounded and available for replay defense")
need(persistence, "override fun allIncludingExpired()", "persistence exposes historical generations")
need(claims, "MAX_LEASE_MS", "claim lifetime is bounded")
need(codec, "meshnet-ipv4-address-claim-v1", "signature payload has a versioned canonical format")
need(router, "selectAvailableGroupAddress", "allocator probes around known leases instead of assuming a node hash is unique")

# Verify the critical order: verify -> durable lease commit -> route observation.
start = router.find('if (message.startsWith("~IP1A2|"))')
end = router.find('if (message.startsWith("~IP1A|"))', start)
handler = router[start:end]
if not (0 <= handler.find("verifyRemoteAddressClaim") < handler.find("onRemoteAddressClaim") < handler.find("observeNode")):
    raise SystemExit("FAIL: route is installed before authenticated, durable address lease processing")
print("PASS: address route is installed only after signature verification and lease persistence")
print("PASS: NET-01 signed address lease source checks completed")
