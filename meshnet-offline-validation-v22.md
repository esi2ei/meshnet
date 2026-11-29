# MeshNet offline validation report v22

**Date:** 2026-11-29  
**Source:** uploaded v21 ZIP expanded locally and updated in this workspace  
**Execution:** offline/local only; no public network, production server, Android device or satellite system was used.

## v22-specific source checks

`python3 tools/verify_global_bridge_integration.py` checks the bridge codec size/version rules, durable frame allowlist, signed route origin, bounded queue and replay cache, schema v14 migration, explicit E2EE opt-in, Olm/Megolm-only sends, sender/group validation before routing, global virtual next-hop mapping, dedup-before-router ordering, non-opted-in consumption, expired route rejection and native UI wiring.

The Android instrumentation source adds tests for:

- FRAME encode/decode, group/publisher binding, ephemeral-frame rejection and digest tampering;
- signed route advertisement round-trip, identity signature and publisher binding;
- rejection of expired and oversized envelopes;
- durable bridge queue idempotence/conflict handling, retry counters, completion, replay deduplication and expiry limits;
- authenticated `GLOBAL/<deviceId>` virtual next-hop learning.

These instrumentation tests are included in source but were not run in this environment.

## Existing checks invoked

The v22 validation was wired into both `tools/run_offline_source_checks.sh` and `infra/scripts/validate-offline.sh`. Run:

```sh
python3 tools/verify_global_bridge_integration.py
python3 tools/verify_live_feature_wiring.py
./infra/scripts/validate-offline.sh
```

For the full large JVM roadmap suite:

```sh
MESHNET_RUN_FULL_JVM=1 JAVA_OPTS='-Xmx2g -Xms128m' ./infra/scripts/validate-offline.sh
```

The completed command results recorded below are from this local workspace. The combined script timeout and environment-specific missing dependencies are listed explicitly rather than treated as passes.

## Executed results

| Check | Result | Scope |
|---|---|---|
| Python control-plane / gateway / settlement suite | **15 passed, 0 failed** | Existing offline server integration suite |
| Live feature wiring | **85 assertions passed** | Existing app/source wiring |
| Private-file integration | **38 assertions passed** | Existing private-file authorization and UI wiring |
| E2EE integration checker | **21 checks passed** | Existing source-level E2EE invariants |
| Global bridge integration checker | **16 checks passed** | v22 bridge source wiring and opt-in/expiry/receive guards |
| Global bridge Kotlin compile shim | **PASS** | `MeshGlobalBridge.kt` syntax/type shape against test-only Android/JSON/protocol shims |
| P-256 prekey JCA harness | **PASS** | Real JCA sign/verify, device binding, tamper and replay-sensitive input checks |
| E2EE coordinator compile shim | **PASS** | Coordinator and control-plane Kotlin source against test-only shims |
| Megolm epoch gate | **PASS** | Pending/resume/ready/roster-rotation state-transition harness |
| Roadmap/SQL/source bundle checks | **PASS** | 151/151 original roadmap slots populated; 231 registered work products and 232 non-empty workspace files; SQL and text-based source invariants passed |

The combined `infra/scripts/validate-offline.sh` command exceeded the execution limit during its sequential Kotlin compiler stages; the relevant Python, source, SQL, P-256, E2EE and global-codec checks were also executed individually and the results above are from those completed commands. The 124-test full roadmap JVM suite was not rerun for v22.

## Not run / not established

- No Gradle wrapper JAR/scripts or Android SDK were available; no APK build or Android instrumentation suite was run. The web `tsc --noEmit` attempt also could not complete because `node_modules` and React/Vite/type dependencies are absent.
- No Rust/Cargo/Android NDK build or JNI ABI execution was performed.
- No physical two-or-more device radio or global bridge interoperability was tested.
- No separate-region/intercontinental route, ISP/cellular failover, satellite uplink, throughput, latency, battery, data-volume or scale test was performed.
- Docker/control-plane services were not launched as a production stack and no public HTTPS endpoint was exercised.
- No independent cryptographic, penetration, operational, legal or financial review was performed.

A source checker confirms code wiring only. It cannot prove delivery, global reachability, performance, availability, production security or successful Android compilation.
