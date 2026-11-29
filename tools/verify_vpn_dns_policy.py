#!/usr/bin/env python3
"""Static source guardrails for validated-network DNS forwarding and bounded TCP fallback."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
service = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshVpnService.kt").read_text(encoding="utf-8")
wire = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshVpnDiagnostics.kt").read_text(encoding="utf-8")
policy = (ROOT / "roadmap-scaffold/P1/NET-02/dns/NetworkGenerationTracker.kt").read_text(encoding="utf-8")
tests = (ROOT / "mobile/app/src/androidTest/java/com/meshnet/app/MeshDnsWireTest.kt").read_text(encoding="utf-8")

checks = {
    "upstream network must be non-VPN, Internet-capable and validated": all(x in service for x in (
        "!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)",
        "capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)",
        "capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)",
    )),
    "raw DNS fails closed while Android Private DNS is active": service.count("isPrivateDnsActive") >= 2,
    "TCP fallback is limited by the shared recorded DNS policy": "DnsFallbackPolicy.mayTryTcp(outcome)" in service and all(
        x in policy for x in ("DnsOutcome.TRUNCATED", "DnsOutcome.TIMEOUT")
    ),
    "UDP/TCP responses are discarded after the upstream network generation changes": all(x in service for x in (
        "NetworkGenerationTracker()", "registerNetworkCallback(",
        "networkGenerationTracker.isCurrent(capturedGeneration)",
        "isCurrentDnsBinding(connectivity, physicalNetwork, dnsServer, capturedGeneration)",
    )) and "return dnsServer in properties.dnsServers" in service,
    "TCP retry is single and bounded to the same configured resolver": all(x in service for x in (
        "forwardDnsTcp(query, physicalNetwork, dnsServer, capturedGeneration, connectivity)",
        "socket.connect(InetSocketAddress(dnsServer, DNS_PORT), DNS_TIMEOUT_MS)",
        "responseLength !in 17..MAX_DNS_RESPONSE_BYTES",
    )),
    "DNS transaction and exact question validation": all(x in wire for x in (
        "query[0] != response[0]", "u16(query, 4) != 1", "u16(response, 4) != 1",
        "qQuestion.type != rQuestion.type", "qQuestion.clazz != rQuestion.clazz",
    )),
    "regression tests cover mismatched question, QR/ID and truncation": all(x in tests for x in (
        "validatesDnsTransactionIdFlagsAndExactQuestion", "dnsTcpFallbackIsOnlyForTimeoutOrTruncation",
        "rejectsCompressedOrMalformedDnsQuestionNames",
    )),
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(f"{'PASS' if passed else 'FAIL'}: {name}")
if failed:
    raise SystemExit(f"{len(failed)} VPN DNS source checks failed")
print(f"PASS: {len(checks)} VPN DNS source policy checks")
