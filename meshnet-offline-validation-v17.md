# MeshNet v17 — offline validation report

**Date:** 2026-11-29  
**Source:** `meshnet-roadmap-implementation-v16.zip` from the project Library  
**Execution mode:** local/offline source modification and validation only

## Live application connections added

### ISSUE-19 — group and direct message sender ACL

- `MeshForegroundService.sendMessage` now resolves the current device identity and local signed membership projection, requires the local device to be `ACTIVE`, and checks that the roster public key matches the current device key.
- It applies `GroupAclAndDirectAcl.allowed(..., MessageAction.SEND)` before sending the user message through the active router.
- `sendDirectMessage` applies the same local active-member/key check and evaluates the direct conversation ACL before directed Router dispatch.
- This is sender-side local enforcement only. It is not owner-authoritative remote membership, a full moderator service, or an implementation of message edit/delete semantics. Internal file/wallet protocol control envelopes continue to use their dedicated service paths.

### ISSUE-25 — offline wallet daily spending cap

- The Android dashboard exposes a configurable daily cap and alert threshold through the native bridge.
- `MeshOfflineWalletStore.recordOutgoing` verifies the signed voucher, reads the local-day budget journal and enforces the cap before committing the outgoing voucher.
- The voucher journal and daily spending counter are saved in one `SharedPreferences` commit before the service sends any radio envelope.
- If the local date moves backwards relative to the persisted budget day, new spending fails closed instead of resetting the limit.
- A process-wide lock serializes budget read/configure/commit operations across the distinct activity and foreground-service store instances.
- The control is device-local and not tamper-proof against a modified/rooted client. It is not a global balance, currency, blockchain, double-spend consensus or settlement system. Wallet values remain provisional `MESH-LOCAL-UNIT` records.

### Existing DATA-01 integration retained

The v16 source already wires owner-signed private-file grants and recipient-signed approvals through the Android service, encrypted group-scoped persistence, READ/DOWNLOAD file-transfer authorization, private catalogue projection and portal filtering. Recipient semantic revoke acknowledgements, per-recipient E2E file encryption and remote deletion of downloaded copies remain incomplete.

## Validation performed

| Check | Result | Scope |
|---|---|---|
| `tools/run_roadmap_jvm_tests.sh` | **109 passed, 0 failed** | Pure-JVM roadmap policy/protocol suite; does not compile all Android app classes |
| `tools/verify_live_feature_wiring.py` | **PASS — 28 assertions** | Static source checks over service, wallet store, bridge, dashboard and budget policy tests; includes ordering checks before dispatch/persistence |
| `tools/verify_roadmap_workspace.py` | **PASS** | 151/151 original roadmap paths non-empty; 225 unique registered work products; 226 workspace files; 97 Kotlin implementation/support + 56 Kotlin tests; nested ZIP byte-for-byte matches expanded tree |
| `tools/verify_roadmap_sql.py` | **PASS** | Python SQLite decision-model checks for group isolation, delivery counters, expiry and cancellation predicates |
| `tools/verify_private_file_integration.py` | **PASS** | Static DATA-01 service, persistence, authorization, bridge and UI guards |
| `tools/verify_source_bundle.py` | **PASS** | Required source/configuration paths, text invariants, JSON and XML checks |
| Shell/Python checks | **PASS** | `bash -n` on source-check and JVM-test scripts; `py_compile` on source verifiers |
| ZIP integrity | **PASS** | Inner roadmap ZIP regenerated and CRC/inventory/content verified by workspace checker |

## Not run / blocked by environment

- **Android Gradle build / Instrumentation:** not run. `gradle` is not installed; `mobile/gradle/wrapper/gradle-wrapper.jar`, `mobile/gradlew`, `mobile/gradlew.bat`, `ANDROID_HOME` and `ANDROID_SDK_ROOT` are absent.
- **React/Vite build and TypeScript typecheck:** not run. Node 22 and npm 10 are available, but `node_modules/` and `package-lock.json` are absent; no dependency installation was performed in this offline task.
- **Rust/Anchor build:** not run. `cargo`, `rustc` and `solana/Cargo.lock` are absent.
- **Hardware/device acceptance:** no physical BLE/Wi-Fi/VPN multi-device testing, process-death testing, battery/performance measurements or Android Keystore/SQLite instrumentation were performed.
- **External gates:** no independent cryptographic or smart-contract audit, legal review, production signing, app-store review, GitHub push, PR update or merge was performed.

## Remaining important safety gates

1. Protocol v7 `GROUP_PACKET`/`RECEIPT` transport remains disabled. The live application-data plane remains protocol v6.
2. Shared group-key AES-GCM is not per-device end-to-end encryption, forward secrecy or a ratchet.
3. Group ACL checks are local sender-side checks against the locally observed membership projection, not a remote authoritative membership or moderation system.
4. Local wallet caps can be bypassed by a hostile/modified client and do not provide global double-spend prevention or settlement.
5. Product acceptance remains **12/48 (25.0%)** and the detailed engineering checklist remains **38/84 (45.2%)**; source integration and host-side tests do not close device or release gates.

**Conclusion:** v17 connects two additional roadmap capabilities to real Android application entry points—message sender ACL checks and an offline-wallet spending cap—while retaining the v16 private-file integration. This is a material source-integration milestone, not completion of all 151 roadmap roles and not a production-ready APK.
