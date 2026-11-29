# Offline validation results — v15

**Date:** 2026-11-29
**Scope:** local/offline source workspace based on `meshnet-roadmap-audited-v14.zip`; no remote repository operations.

## Passed

- `./tools/run_roadmap_jvm_tests.sh` — 103 passed, 0 failed. These are pure-JVM roadmap policy/protocol tests executed with compile-only platform shims, not Android framework tests.
- `python3 tools/verify_roadmap_sql.py` — PASS. Exercises source-derived SQLite decision-model logic with Python SQLite; it is not Android SQLite Instrumentation.
- `python3 tools/verify_source_bundle.py` — PASS. Structural/source-invariant and XML/JSON checks only.
- `python3 tools/verify_roadmap_workspace.py` — PASS after repacking nested archive; validates exact 151-path baseline, registered files, non-empty status rows, package/source-set organization and inner ZIP byte equality.
- `bash -n tools/run_roadmap_jvm_tests.sh tools/run_offline_source_checks.sh mobile/scripts/verify-offline-bundle.sh` — PASS.
- `python3 -m py_compile tools/verify_source_bundle.py tools/verify_roadmap_sql.py tools/verify_roadmap_workspace.py` — PASS.
- ZIP integrity/CRC validation — PASS for inner and outer archives.

## Not run / blocked

- Android Gradle build and Android SQLite/Instrumentation: not run. The offline-bundle verifier reports missing Gradle 9.3.1 distribution, Gradle Wrapper JAR, Android SDK Platform 37, Android Build Tools 37.x and Gradle dependency cache.
- Complete web build/typecheck: not run. `package-lock.json`, `node_modules` and a populated npm cache plus lockfile are missing.
- Rust/Anchor build/test: not run. `solana/Cargo.lock` is missing; the Cargo/Rust/Anchor toolchain and Cargo registry cache are also absent (two notices from the bundle verifier).
- `mobile/scripts/verify-offline-bundle.sh` exits non-zero by design for this archive: **8 missing items and 2 notices**. Java 21, Node 22.16.0 and npm 10.9.2 are present.
- Physical-device BLE/Wi-Fi/VPN/file/voice interoperability, performance and battery measurements: not run; physical devices/evidence are not available in this offline workspace.
- Independent cryptographic/smart-contract audits, legal review, production signing, release AAB/store approval and owner governance decisions: not performed.

## Progress accounting

- Product acceptance: 12/48 (25.0%).
- Engineering checklist: 38/84 (45.2%). The source-only v15 policy slice does not close production integration/device acceptance items.
- Roadmap work-product workspace: 221 registered work products + register (222 files); original 151/151 scaffold paths remain present and non-empty.

## v15 source additions

- Owner-signed private-file grants with exact file/group/owner/recipient/device-fingerprint/permission binding, bounded TTL and monotonic versioning.
- Recipient-device-signed approval records with a separately verified identity and short expiry.
- Bounded versioned group-scoped grant persistence and defensive-copy semantics.
- Revocation persistence capacity and durable queue input hardening.
- Integration contract and structural assertions added. These remain source-only, not production-wired.
