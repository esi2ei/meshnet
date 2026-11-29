# MeshNet v23 — Offline validation report

**Date:** 2026-11-29  
**Input:** v22 source archive  
**Output:** v23 source bundle

## Successful validation

| Check | Result | Scope |
|---|---:|---|
| Control-plane / infrastructure Python unit tests | 15 passed | `infra/tests`, 8.6 seconds |
| Focused pure-JVM regression tests | 8 passed, 0 failed | 5 global-bridge inbox gate cases + 3 DNS wire/policy cases |
| Live feature source wiring | 85 assertions passed | 11 source files |
| Private-file integration checks | 38 source checks passed | authorization, grant/revoke and service/UI wiring |
| E2EE integration checks | 21 source checks passed | source integration, not native/device security validation |
| Global bridge integration checks | 17 source checks passed | queue, signed route, E2EE, replay and inbox ordering |
| VPN DNS source policy | 7 source checks passed | validated network, Private DNS, fallback and wire validation |
| Roadmap SQL / workspace checks | passed | 231 registered work-product rows; 151 roadmap slots populated; no empty workspace files |
| Source-bundle validation | passed | required files, source invariants and text configuration checks |
| MeshGlobalBridge shim compile | passed | Kotlin source syntax/type-shape against test-only shims |
| MeshDeviceIdentity / prekey JCA checks | passed | signature domain separation, binding, tamper and duplicate-ID checks |
| E2EE coordinator source compile check | passed | Kotlin contract/syntax against test-only Android/JSON shims |
| Megolm epoch-gate checks | passed | pending/resume/ready/roster-rotation policy tests |
| Offline source-check orchestrator | exit 0 | focused checks complete; full aggregate JVM suite intentionally skipped unless opted in |

## Attempted but not completed

- `infra/scripts/validate-offline.sh` was attempted as one long combined run but hit the execution time limit after the early server, source and prekey stages. The independently invoked checks above are the evidence reported here; the combined invocation is not marked as passed.
- The full aggregate Kotlin/JVM roadmap suite previously exceeded the available execution window. v23 does not claim that the full aggregate suite passed. The focused v23 tests are independently reproducible with `bash tools/test_v23_focused_regressions.sh`.
- `npm install --package-lock-only --offline` was attempted and failed with `ENOTCACHED` because required package metadata (including `@tailwindcss/vite`) was not in the local npm cache. No incomplete or fabricated lockfile was retained.

## Build and environment boundaries

The following prerequisites were absent:

- `ANDROID_HOME` and `ANDROID_SDK_ROOT` were unset; no Android SDK/Build Tools were available.
- No `gradle` executable, `mobile/gradlew`, `mobile/gradlew.bat` or authentic `mobile/gradle/wrapper/gradle-wrapper.jar` were present.
- No Gradle dependency cache was available.
- No `package-lock.json`, `node_modules` or cached npm package metadata were available.
- No `cargo`, `rustc`, `solana/Cargo.lock` or Cargo source cache were available.

Therefore this report does **not** claim a successful APK/AAB build, full Android compile, Android instrumentation run, Rust/JNI native build, web typecheck/build, Solana build, emulator run or physical-device test.

## Reproduction commands

```bash
# Focused new JVM regression tests
bash tools/test_v23_focused_regressions.sh

# Main offline source/roadmap checks (does not run the large aggregate JVM suite by default)
bash tools/run_offline_source_checks.sh

# Infrastructure Python tests and source checks
bash infra/scripts/validate-offline.sh

# Opt in to the large aggregate JVM suite when sufficient memory/time is available
MESHNET_RUN_FULL_JVM=1 bash tools/run_offline_source_checks.sh
```

The last command was not completed in this environment. Android/JNI and device validation still require a properly provisioned build machine and real devices.
