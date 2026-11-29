#!/usr/bin/env python3
"""Source-level checks for v25 live cross-module wiring and fail-closed boundaries."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(relative: str) -> str:
    path = ROOT / relative
    if not path.is_file():
        raise SystemExit(f"FAIL: missing {relative}")
    return path.read_text(encoding="utf-8")

checks = {
    "mobile/app/src/main/java/com/meshnet/app/MeshVpnService.kt": [
        ("NetworkGenerationTracker()", "VPN runtime owns a network-generation tracker"),
        ("registerNetworkCallback(", "VPN runtime observes physical network changes"),
        ("networkGenerationTracker.isCurrent(capturedGeneration)", "DNS forwarding rejects stale network generations"),
        ("VpnConsentPolicy.recoverAfterProcessDeath()", "VPN process recovery requires new consent"),
        ("VpnConsentEvent.GRANTED", "VPN start moves through the consent state machine"),
        ("VpnConsentEvent.REVOKED", "Android revocation transitions the VPN consent state"),
        ("EXTRA_USER_CONSENTED", "VPN start carries explicit UI consent intent"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MainActivity.kt": [
        ("VpnService.prepare(this)", "UI checks Android VPN permission before service start"),
        ("putExtra(MeshVpnService.EXTRA_USER_CONSENTED, true)", "UI marks the VPN request as user-consented"),
        ("putExtra(MeshForegroundService.EXTRA_USER_INITIATED, true)", "mesh service start is explicitly user initiated"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt": [
        ("ServiceLifecyclePolicy.canStartForeground(notificationChannelReady, userInitiated)", "mesh foreground start obeys lifecycle policy"),
        ("getNotificationChannel(CHANNEL_ID)", "mesh foreground start verifies notification channel readiness"),
        ("serviceSessionState == ServiceSessionState.CONNECTED", "binder reports connected only after successful startup"),
        ("return START_NOT_STICKY", "mesh service cannot silently restart without a new UI action"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt": [
        ("PacketBounds.accepts(packet.size, TUN_MTU_BYTES)", "IPv4 router enforces the active 1500-byte TUN MTU"),
        ("FragmentAssemblyPolicy.acceptDuplicate(oldRecord, incomingRecord)", "reassembled packet accepts only byte-identical duplicate fragments"),
        ("assembly.expiresAt <= now", "fragment assembly TTL is checked before accepting data"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshRouteRegistry.kt": [
        ("RouteSafety.accept(it.nodes, it.observedAt + ROUTE_RETENTION_MS, now)", "route advertisement uses bounded, loop-free, unexpired route policy"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt": [
        ("AddressConflictResolver.winner(previous, candidate)", "authenticated address conflict policy is applied to same-peer claims only"),
        ("neither peer was selected as the winner", "cross-peer address conflicts remain fail-closed"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshOneToOneVideoCall.kt": [
        ("VideoCallLifecycle.transition(lifecycleState, event)", "WebRTC call lifecycle uses the roadmap state machine"),
        ("transition(CallEvent.LINK_LOST)", "media disconnect is reflected as reconnecting lifecycle state"),
        ("transition(CallEvent.FAILURE)", "signalling/media failures are reflected in call lifecycle state"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/SolanaDevnetTransfer.kt": [
        ("NoMainnetByDefaultGuard.defaultCluster()", "native SOL transfer is pinned to the guarded default cluster"),
        ("NoMainnetByDefaultGuard.canUseMainnet(", "native SOL transfer preserves explicit mainnet opt-in gate"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt": [
        ("V6Interoperability.Action.BEST_EFFORT_BROADCAST", "v6 group delivery is restricted to explicit best-effort user sends"),
        ("V6Interoperability.Action.DIRECT_UNICAST", "v6 directed messages use the explicit unicast compatibility policy"),
    ],
}

count = 0
for relative, needles in checks.items():
    content = read(relative)
    for needle, label in needles:
        if needle not in content:
            raise SystemExit(f"FAIL: {label}; missing {needle!r} in {relative}")
        print(f"PASS: {label}")
        count += 1

# The USDC mint confirmation helper is deliberately not attached to native SOL transfers:
# a mint allow-list must guard token instructions, not unrelated SystemProgram lamport moves.
solana = read("mobile/app/src/main/java/com/meshnet/app/SolanaDevnetTransfer.kt")
if "ClusterMintConfirmation" in solana:
    raise SystemExit("FAIL: USDC mint confirmation must not be misapplied to native SOL transfers")
print("PASS: native SOL path does not misuse the USDC mint-confirmation policy")

print(f"PASS: {count + 1} v25 cross-module source-wiring assertions")
