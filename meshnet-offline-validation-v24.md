# MeshNet v24 — offline validation report

**Date:** 2026-11-29  
**Mode:** offline source inspection and locally available toolchains only.

## Passed checks

- `bash tools/test_v24_revocation_regressions.sh`: **20 pure-JVM tests passed, 0 failed** (revocation persistence, reconnect replay, file-grant versioning, address-lease persistence, authenticated claims and private-content encryption).
- `bash tools/test_v23_focused_regressions.sh`: **8 pure-JVM bridge/DNS tests passed, 0 failed**.
- `python3 -m unittest discover -s infra/tests -p 'test_*.py' -v`: **15 passed**.
- `python3 tools/verify_live_feature_wiring.py`: **85 assertions passed**.
- `python3 tools/verify_e2ee_integration.py`: **21 source integration checks passed**.
- `python3 tools/verify_private_file_integration.py`: **54 source checks passed**.
- `python3 tools/verify_private_content_encryption.py`: **39 source checks passed**.
- `python3 tools/verify_ip_address_leases.py`: **18 source checks passed**.
- `python3 tools/verify_global_bridge_integration.py`: **17 bridge checks passed**.
- `python3 tools/verify_vpn_dns_policy.py`: **7 DNS policy checks passed**.
- Kotlin shim/source compiles passed for `MeshFileTransfer` and private envelope codec, the E2EE coordinator/prekey/content-key protector, and the global bridge codec. JCA P-256 prekey signing/verification and Megolm epoch-gate checks passed.
- `python3 tools/verify_roadmap_workspace.py`: **235** registered work products, **151/151** original roadmap slots populated, **236** non-empty workspace files, **102** Kotlin main sources and **61** Kotlin test sources.
- Source-bundle, SQL model, roadmap structure, Python syntax and Compose YAML checks passed.

## Attempted but incomplete

- `bash tools/run_offline_source_checks.sh` was attempted as one combined command; the environment execution limit stopped it during the E2EE coordinator compile stage. Relevant source checks and compile scripts were then run independently and passed as listed above.
- `bash infra/scripts/validate-offline.sh` exceeded the execution limit as a combined run; the 15 Python unit tests and its significant source validators were independently run. The combined command is not claimed as passed.
- Full aggregate JVM compilation was not run to completion. Only the focused 8-test and 20-test harnesses are claimed.

## Not run / not available

- Authentic `mobile/gradlew`, `mobile/gradle/wrapper/gradle-wrapper.jar`, Gradle distribution/dependency cache, Android SDK and Build Tools are absent. The source-bundle verifier lists `mobile/gradlew`, `mobile/gradlew.bat`, `gradle-wrapper.jar`, `package-lock.json` and `solana/Cargo.lock` as absent.
- No Android APK/AAB build, full Android compile, instrumentation, emulator or physical-device test is claimed.
- No actual Rust/Cargo/JNI/Anchor build was run.
- No web dependency installation, typecheck or production build was run; no fabricated lockfile was added.
- No live multi-device or multi-region network interoperability, production server deployment or independent security audit was performed.

## Reproduction

```bash
bash tools/test_v23_focused_regressions.sh
bash tools/test_v24_revocation_regressions.sh
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
python3 tools/verify_live_feature_wiring.py
python3 tools/verify_e2ee_integration.py
python3 tools/verify_private_file_integration.py
python3 tools/verify_private_content_encryption.py
python3 tools/verify_ip_address_leases.py
python3 tools/verify_global_bridge_integration.py
python3 tools/verify_vpn_dns_policy.py
python3 tools/verify_roadmap_workspace.py
python3 tools/verify_source_bundle.py
```
