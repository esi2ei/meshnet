# MeshNet v23 — Offline source audit

**Date:** 2026-11-29  
**Baseline:** `meshnet-roadmap-infrastructure-v22.zip` (the supplied v22 source bundle)  
**Result:** source-level hardening and validation improvements were applied and packaged as v23. This is not a production-release or hardware-validation sign-off.

## Executive summary

v23 closes two concrete source-level gaps found during the v22 review:

1. Global bridge inbox processing now dispatches a frame to the mesh router before persisting the global replay marker and before ACKing the E2EE inbox. If marker persistence fails after route dispatch, the inbox event remains pending; the router's own durable duplicate handling makes the retry safe. If the marker already exists, the bridge only ACKs and does not dispatch again.
2. VPN DNS forwarding now requires a validated non-VPN Internet network, fails closed when Android Private DNS is active, validates the DNS transaction and exact question, and permits one bounded TCP retry only after UDP timeout or a valid truncated response. The retry rechecks the same Android `Network` and the same configured resolver before connecting.

The v7 group delivery sender/receiver and the vodozemac Olm/Megolm coordinator were already present in the v22 source and remain experimental, opt-in and not release-accepted. v23 does not claim that every roadmap workstream is complete.

## Source changes in v23

- Added `MeshGlobalBridgeInboxGate.kt` to enforce route → durable replay marker → E2EE inbox ACK ordering with retry-on-persistence-failure behavior.
- Updated `MeshForegroundService.processGlobalBridgeInbox` to use the inbox gate and avoid premature ACKs.
- Added `MeshDnsWire` validation in `MeshVpnDiagnostics.kt` for bounded DNS message sizes, transaction ID, standard opcode/QR flags, single-question count, and exact QNAME/QTYPE/QCLASS matching; malformed or compressed question names are rejected.
- Hardened `MeshVpnService` upstream network selection and DNS retry policy: validated non-VPN Internet network only, no raw port-53 bypass when Private DNS is active, same resolver/same network TCP fallback, single bounded retry and bounded response.
- Added five inbox gate and three DNS wire regression tests under `mobile/app/src/androidTest`.
- Added `tools/test_v23_focused_regressions.sh`, and integrated it into the offline validation scripts. The larger aggregate JVM suite is now opt-in from `tools/run_offline_source_checks.sh` with `MESHNET_RUN_FULL_JVM=1`.
- Updated the source-bundle verifier and current roadmap status documents. Rebuilt `roadmap-scaffold.zip` so it exactly matches the current workspace.

## Workstream status and remaining gates

### SEC-01 — device trust and E2EE

**Present in source:** pinned vodozemac 0.11.2 Rust/JNI provider source; Android Olm direct sessions; Megolm group sessions and per-member key distribution; P-256-signed provider/one-time-prekey material; roster-bound epochs; Keystore AES-GCM protected E2EE state; fail-closed readiness and replay protections.

**Still open:** actual Cargo/Rust/JNI and Android builds; JNI ABI validation; Android Keystore/AtomicFile instrumentation; two-or-more-device interoperability; recovery/key-loss UX and tests; metadata-store encryption review; independent cryptographic audit. Source presence and shim compilation are not a security certification.

### MSG-01 — durable group delivery

**Present in source:** existing Outbox SQLite owner; experimental v7 sender/receiver path connected through `AndroidGroupDeliveryRuntime` behind explicit group opt-in; immutable signed recipient snapshot; durable recipient rows; signed per-member receipts; persisted progress; receive-side persistence before receipt dispatch. v6 remains default.

**Still open:** final protocol-v7 review; downgrade/replay/adversarial cross-layer Android tests; Android/JNI compilation; multi-device offline/reconnect/process-death tests; independent protocol review. Do not equate v6 generic ACK with v7 member delivery evidence.

### NET-01 — overlay address allocation

**Present:** deterministic identity-derived address, canonical IPv4 parser and fail-closed collision behavior.

**Still open:** authenticated collision-aware allocation/claims, lease authority and deterministic conflict recovery across partitions, restart and churn. The current hash-derived address scheme is not a lease-based allocator.

### NET-02 — VPN and DNS reliability

**Present:** bounded durable retry/ACK queue, validated-network DNS selection, Private DNS fail-closed behavior, same-network/same-resolver TCP fallback on timeout/truncation, exact DNS question validation.

**Still open:** Android instrumentation and physical tests for Private DNS, captive portals, multi-network, Wi-Fi/cellular handover, process death and OEM lifecycle behavior.

### NET-03/04 — lifecycle and packet reliability

**Present:** source-level service/lifecycle policy and bounded group-scoped encrypted VPN retry persistence.

**Still open:** Android process-death, foreground-service, OEM background restriction, route churn, battery and real packet-loss stress evidence.

### DATA-01 — private files and local data protection

**Present:** signed owner grants, recipient approvals, per-recipient READ/DOWNLOAD authorization, revocation history, group-scoped encrypted grant persistence, permission-aware catalogue and portal filtering.

**Still open:** per-recipient end-to-end file-content key encryption, durable per-peer revoke ACK/retry semantics, recipient-side downloaded-copy handling, broader metadata database encryption, Keystore/SQLite instrumentation and restore/corruption tests. Revocation cannot remotely erase a file already downloaded by a recipient.

### QA-01 / web / native builds

**Present:** offline source validators, targeted JVM regression runner, source/roadmap/SQL/ZIP checks, Python server tests and Kotlin shim checks.

**Still open:** authentic Gradle wrapper JAR/scripts and Gradle distribution, Android SDK and dependency cache, real npm lockfile and cached dependencies, Cargo.lock/Rust/Anchor toolchain/cache, full Android/web/native builds and complete CI execution.

### HW-01 / PAY-01 / REL-01

These remain external or owner-controlled gates: physical phones and device matrix; multi-region network testing; audited financial settlement and legal controls; repository license choice; production signing keys; store/privacy/support approvals. They were not fabricated or marked complete.

## Scope and limitations

- The global bridge is an E2EE application-layer mesh overlay over the existing HTTPS control-plane route. It is not a general-purpose intercontinental IP/UDP tunnel, direct cross-ocean radio link or satellite implementation.
- No physical Android device, multi-region interop, APK, Rust/JNI native build, web production build or independent security audit was available in this offline environment.
- Historical audit snapshots in `ROADMAP_AUDIT_HISTORY.md` and prior version reports are retained for traceability. The v23 addendum/current sections supersede earlier status statements where they conflict.
- Formal roadmap percentages were not re-scored. The previously reconciled 38/84 engineering checklist and 12/48 product-acceptance baseline remain historical figures, not v23 completion claims.
