# MeshNet offline validation report v21

**Date:** 2026-11-29  
**Source:** consolidated from `meshnet-roadmap-infrastructure-v20.zip`; current v21 working tree  
**Execution:** local/offline. Python, JVM/JCA, Kotlin shim compilation and source checks were executed. No Docker services, Android SDK build, Rust build, public network, chain or physical device was used.

## Passed checks

| Check | Result | Evidence |
|---|---|---|
| Python infrastructure integration | PASS | 15 tests; 0 failures; 7.7–8.7 seconds in final local runs |
| 100-device control-plane simulation | PASS | Included in the Python suite: signed roster readiness, concurrent signed prekey publication/consumption and membership revocation |
| WebSocket signaling | PASS | Local socket test; member-only signaling and disconnect after membership revocation |
| Metered gateway | PASS | Local CONNECT socket tests for token expiry, cumulative quota cap, exact final usage and DNS/IP restrictions |
| Kotlin P-256 identity/prekey protocol | PASS | Actual `MeshDeviceIdentity` and `MeshPreKeyProtocol` code executed with JCA; signature domain, device binding, tamper, duplicate-ID and 32-byte key checks |
| E2EE coordinator source compilation | PASS | Kotlin coordinator/control-plane/prekey sources compile against test-only Android/JSON/native shims; this is not a real Android/JNI build |
| Megolm epoch gate | PASS | Pending/resume/ready/roster-rotation policy harness |
| Full pure JVM roadmap suite | PASS | **124 passed, 0 failed** after fixing appeal payload validation |
| Live feature wiring | PASS | 85 source-level assertions across 11 files |
| Private-file authorization integration | PASS | 38 source-level assertions |
| E2EE integration invariants | PASS | 21 checks covering signed OTKs, roster-bound epochs, FIFO outbox, opt-in waiting, encrypted state, membership-generation binding and recovery constraints |
| Roadmap SQL checks | PASS | Group scope, receipt counters, expiry, retention and cancellation invariants |
| Roadmap workspace integrity | PASS | 151/151 original roles populated; 231 registered work products; 232 non-empty workspace files; inner ZIP regenerated and byte-for-byte matched |
| Source bundle invariants | PASS | Required source, JSON/XML and explicit build-boundary checks |
| Compose syntax/configuration | PASS | Six-service inventory, image pins and PostgreSQL 18 data path checked with YAML parser |
| Python compilation | PASS | Control-plane, DB adapter, gateway, settlement indexer and invite issuer |

## Defect fixed during this validation

The JVM suite exposed a mismatch between the signed governance payload factory and its test contract: `APPEAL` required an evidence digest even for the non-sensitive `appeal filed` state marker. The policy now accepts only that explicit marker or a SHA-256 evidence reference, and still rejects free-form/private evidence content. A regression test was added. Result: 124/124 JVM tests pass.

The expanded roadmap directory and nested `roadmap-scaffold.zip` were regenerated after the code change; the workspace verifier now confirms byte-for-byte parity.

## Not run / not established

- Docker/Compose is unavailable; PostgreSQL, Caddy, Coturn, control-plane and internet-gateway containers were not launched.
- Gradle, `mobile/gradlew`, `gradle-wrapper.jar`, Android SDK and emulator are unavailable; no APK build, Android framework compile, instrumentation test or device install was performed.
- Cargo/rustc and Android Rust targets are unavailable; the vodozemac JNI crate, Rust tests and JNI ABI were not compiled or executed.
- Node/npm are present but `node_modules` and `package-lock.json` are absent; the web build/typecheck and dependency installation were not run offline.
- No public DNS/TLS/IP, production TURN traversal, real internet uplink, multi-phone call, Solana Devnet deployment, PDA initialization, payment settlement or external financial processor was exercised.
- No independent cryptographic, penetration, legal or financial audit was performed.

## Reproduction

```sh
python3 -m pip install -r infra/requirements-dev.txt
MESHNET_RUN_FULL_JVM=1 JAVA_OPTS='-Xmx2g -Xms128m' ./infra/scripts/validate-offline.sh
```

The fast validation entrypoint runs Python, E2EE/P-256 Kotlin harnesses, source checks and Compose parsing. The larger pure JVM roadmap suite is opt-in because it compiles the complete work-product tree; it was run separately and passed 124/124:

```sh
JAVA_OPTS='-Xmx2g -Xms128m' ./tools/run_roadmap_jvm_tests.sh
# or include it in the full validation entrypoint
MESHNET_RUN_FULL_JVM=1 JAVA_OPTS='-Xmx2g -Xms128m' ./infra/scripts/validate-offline.sh
```

See `docs/E2EE_RUNTIME_V21.md` for the E2EE integration boundary and required operator/device acceptance.
