# MeshNet consolidated roadmap and global infrastructure audit v22

**Date:** 2026-11-29  
**Input:** uploaded `meshnet-roadmap-infrastructure-v21.zip`  
**Scope:** offline source inspection and edits to the uploaded source tree. No remote Git operation, production deployment, public network test or physical-device acceptance was performed.

## Executive result

v22 adds an experimental global application-layer Mesh bridge to the supplied v21 source. It reuses the existing E2EE control-plane event stream rather than inventing a second cloud transport or duplicating the local radio router. Each opted-in Android device can relay durable Mesh MESSAGE/ACK frames and signed route advertisements through the existing Olm direct or Megolm group encryption path. Receivers validate the authenticated publisher, group, ACTIVE membership, payload digest/type/age and signed route lease before routing.

This can support cross-region delivery when devices in the same ACTIVE E2EE group have Internet uplinks to the configured HTTPS control plane. It does not provide direct cross-ocean BLE/Wi-Fi, generic IP/UDP transit, full VPN/NAT routing, or satellite hardware integration.

## Infrastructure review

| Infrastructure | Before v22 | v22 result | Remaining boundary |
|---|---|---|---|
| Multi-hop routing | Local BLE/GATT, Wi-Fi Direct and Wi-Fi Aware routing plus signed authenticated route control already existed. | Preserved and connected to virtual `GLOBAL/<deviceId>` ingress/next hops. | Not a globally converged link-state protocol; no physical intercontinental device validation. |
| Store-and-forward | Local durable SQLite outbox/replay state already existed. | Added global bridge outbox, persistent seen cache, expiry and exponential retry tracking. | Bounded best effort; queued events may expire or be rejected by capacity/readiness gates. |
| Global routing | Signed route leases and authenticated local route control existed, but did not traverse remote network islands. | Added signed route-envelope relay through E2EE events and acceptance at remote devices. | Same ACTIVE group only; relay and membership are server-coordinated. |
| Network bridge | Existing HTTPS control plane transported E2EE events; gateway was only restricted TCP 80/443 CONNECT. | Connected Android Mesh durable frames and signed route ads to the E2EE event path. | Not a generic packet gateway, IP/UDP router or full VPN. |
| E2EE | v21 Olm/Megolm source path was present, using vodozemac JNI. | Reused directly for bridge event transmission; no plaintext fallback. | Native Rust/JNI and Android runtime still unbuilt/unverified in this environment. |
| Satellite / physical WAN | No satellite-specific adapter. | Not added: app source alone cannot supply modem/constellation APIs or radio hardware. | A satellite uplink exposed by Android may serve as ordinary Internet transport; no MeshNet satellite integration is claimed. |

## Source changes

- Added `mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridge.kt`: versioned, bounded envelope format for durable MESSAGE/ACK frames and signed route advertisements; group/publisher binding, SHA-256 payload digest, canonical Base64 and timestamp/lease checks.
- Updated `MeshQueueStore.kt`: database version 14, bounded persistent global bridge outbox, retry timestamps/attempt counters and persistent replay dedup markers. Existing local queue and table semantics were retained.
- Updated `MeshRouter.kt`: `receive()` returns acceptance status so the global bridge can dispatch only validated frames while preserving the original router behavior.
- Updated `MeshForegroundService.kt`: explicit per-device bridge opt-in, readiness/status, E2EE-only Olm/Megolm send, authenticated inbox processing, signed route propagation, global virtual next hops, deduplication and retry backoff. Non-opted-in group devices consume bridge envelopes without local relay or raw inbox display.
- Updated `MainActivity.kt` and `PhoneWorkspace.tsx`: native status/control bridge and opt-in UI.
- Added codec, queue and route instrumentation test source plus `tools/verify_global_bridge_integration.py`; wired that checker into the offline validation scripts.
- Tightened route-envelope decoding so an expired signed route lease is rejected at the bridge boundary.
- Updated architecture, infrastructure, README and roadmap/backlog documentation; added `docs/GLOBAL_MESH_BRIDGE_V22.md`.

## Important limits

- Bridge participation is per device and off by default; every relay candidate must be ACTIVE in the same group, have E2EE fully ready, opt in and reach the configured HTTPS control plane.
- Only durable Mesh messages/receipts and signed route advertisements are bridged. Ephemeral audio/media frames are deliberately excluded.
- The bridge queue is bounded (256 rows / 2 MiB per group); envelope payload is at most 16 KiB; route leases expire after five minutes; durable bridge envelopes expire after at most seven days; replay cache is capped at 8,192 records.
- The bridge depends on the existing control-plane delivery/retention/capacity policies. Those were not changed or load-tested here.
- The standard/default v6 path remains separate. Enabling global bridge requires the experimental E2EE state; no plaintext downgrade is allowed.
- No satellite integration, general-purpose Internet sharing or full network-layer routing has been added.

## Validation and release boundary

The source integration checker, existing live-feature checker, infrastructure tests and offline validation suites are recorded in `meshnet-offline-validation-v22.md`. Android SDK/Gradle wrapper, native Rust/NDK build, device instrumentation and physical multi-region testing were unavailable/not performed in this workspace. The added Android instrumentation tests are source artifacts, not passing test results. v22 is therefore a source integration milestone, not a release approval or claim of production-secure global networking.
