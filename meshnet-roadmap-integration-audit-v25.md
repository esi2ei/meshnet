# MeshNet v25 — module integration audit

**Date:** 2026-11-29  
**Mode:** offline source inspection and integration corrections.  
**Base:** `meshnet-roadmap-infrastructure-v24.zip`.

## Result

The active Android paths were re-inspected across identity/membership, messaging, routing, VPN/DNS, address allocation, service lifecycle, video-call lifecycle and native SOL transfer. The v25 source update strengthens the module connections that can be safely established in this offline source bundle. The complete per-module decision register is `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`.

## Runtime paths corrected

1. VPN/DNS now observes validated physical network changes and increments a network generation. UDP/TCP DNS results are accepted only while the same physical network, generation and resolver remain current.
2. VPN startup is tied to a fresh Android VPN permission and an explicit activity-originated consent extra. Process-death recovery is fail-closed; a restored sticky service cannot recreate consent.
3. Foreground mesh-service startup checks notification-channel readiness and explicit user initiation. Service state reports `CONNECTED` only after a router is ready and returns to `STOPPED` on failed initialization.
4. IPv4 packet input is bounded by the TUN MTU. Fragment assembly is TTL-limited; a duplicate fragment is accepted only when its bytes match the existing fragment.
5. Address-lease conflict resolution no longer compares peer-local generations across different peers or key identities. Different peers claiming one IPv4 address remain unresolved instead of auto-selecting a winner.
6. Multi-hop route advertisements are checked for expiry, loops and route-retention bounds before being accepted.
7. WebRTC signalling/media state is mapped through `VideoCallLifecycle`; connection, disconnect, failure and hangup drive observable lifecycle states. This does not claim media relay, ICE repair or production-device validation.
8. Native SOL transfers call the no-Mainnet-by-default guard and remain Devnet-only in the current flow. The SPL token mint confirmation rule is not applied to native SOL transfers.
9. V6 legacy compatibility checks now guard user-initiated group best-effort sends and direct unicast. V6 generic acknowledgements are not treated as reliable v7 group receipts.

## Source wiring and residual modules

The status register contains 238 unique work-product entries, including the 151 original roadmap slots. It tracks 102 Kotlin main-source modules and 64 Kotlin test sources. **62/102** main-source entries have a runtime/adapter connection or are explicitly experimental/release-gated; **40/102** remain source-only. Those 40 are itemized with exact reasons in `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`.

The 40 are not represented as complete. Some are deliberately superseded by transactionally stronger active adapters (for example the separate replay/file receipt stores, generic blob stores, and alternate crypto wrappers). The rest require owner-authoritative device enrollment/governance, a durable message-mutation protocol, public gateway infrastructure and valid consent, audited settlement/chain finality, a global double-spend authority, or a trusted arbitration service. Adding no-op references or activating these modules without their dependencies would create split-brain state or unsafe product claims.

## Test timing

Per user instruction, verification scripts and tests were run after source, register and archive updates. Individual outcomes, including the v24 harness timeout, are recorded in `meshnet-offline-validation-v25.md`.

## External acceptance gates

Full Android Gradle/APK, Android instrumentation, Android Keystore/SQLite behavior, physical multi-device and multi-region interop, Rust/JNI, web production build, Solana/Anchor deployment, public gateway deployment, independent security/cryptographic audit and financial/legal approval are not established by offline source integration.
