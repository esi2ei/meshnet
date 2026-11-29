> Historical v13 snapshot. Superseded by `OFFLINE_VALIDATION_V14.md`; do not use the pre-v13 test count below as the current result.

# Offline validation — v13

**Date:** 2026-11-29  
**Scope:** local source, no network/GitHub access

## Current v13 additions

- Durable VPN retry queue and pure JVM tests are present in `roadmap-scaffold/P1/NET-03/`.
- `MeshIpPacketRouter.kt` and the new router-restart Android Instrumentation test source are included in the offline compiler harness, using compile-only Android/Base64 shims.
- The harness runs only pure-JVM roadmap test methods. The Android SQLite tests and router-restart test source are compiled but not executed against Android.
- The last independently confirmed pre-v13 pure-JVM run was **87 passed, 0 failed**. The v13 queue adds eight pure-JVM test methods; the post-change run count is not asserted in this report until its output is available and checked.

## Validation commands

```bash
./tools/run_offline_source_checks.sh
```

Individual checks:

```bash
./tools/run_roadmap_jvm_tests.sh
python3 tools/verify_roadmap_sql.py
python3 tools/verify_source_bundle.py
python3 tools/verify_roadmap_workspace.py
```

`tools/verify_roadmap_sql.py` runs the SQL extracted from `SqliteAtomicGroupOutbox.kt` against Python SQLite. It is not a substitute for Android SQLite Instrumentation.

## Known missing offline build prerequisites

The project's `mobile/scripts/check-offline-prerequisites.sh` reports **8 missing items and 2 notices** in this environment, including:

- Gradle wrapper scripts/JAR or a verified local Gradle distribution;
- Android SDK Platform 37 and Android Build Tools 37;
- Gradle dependency cache;
- `package-lock.json` and populated `node_modules`;
- `Cargo.lock` and cached Rust/Anchor crates/toolchain.

Consequently, no full Android APK build, AndroidX Instrumentation, complete React/Vite build, Rust/Anchor build or physical BLE/Wi-Fi/VPN test is claimed.

## v13 VPN queue safety boundary

The queue is persisted in the active group's encrypted SQLite blob namespace, with a 32-packet cap, 64 KiB encoded cap, 1,500-byte packet cap, 15-second age and four total attempts. The router commits before first send/retry and before removing a packet after ACK. Corrupt/unreadable state fails closed. This is bounded best-effort retransmission, not guaranteed delivery. Device process-death, reboot, clock-change, real radio routing and battery behavior still need Android hardware validation.

No GitHub push, PR update or merge was performed.
