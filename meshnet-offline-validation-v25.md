# MeshNet v25 — offline validation report

**Date:** 2026-11-29  
**Mode:** offline source inspection and final focused validation; external platform/device gates remain open.

## Source changes included

- Explicit v6 best-effort/direct-unicast compatibility checks in `MeshForegroundService`; direct unicast and legacy group broadcast are both limited to user-originated sends.
- Network-generation-bound VPN DNS, current-consent VPN start, foreground-service lifecycle gates, IPv4 packet/fragment bounds, fail-closed address-conflict resolution, route safety, WebRTC lifecycle integration and Devnet-only native SOL guard, as itemized in `meshnet-roadmap-integration-audit-v25.md`.
- Status register updated with 40 precise, module-specific non-wiring dispositions; the full decision matrix is `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`.
- New focused JVM regression runner: `tools/test_v25_module_wiring_regressions.sh` (address conflict, video-call lifecycle and v6 compatibility policy).

## Final validation results

- `python3 tools/verify_v25_module_wiring.py`: **21 assertions passed**.
- `verify_source_bundle.py`, `verify_roadmap_workspace.py`, `verify_roadmap_sql.py`, `verify_live_feature_wiring.py`, `verify_e2ee_integration.py`, `verify_private_file_integration.py`, `verify_private_content_encryption.py`, `verify_ip_address_leases.py`, `verify_global_bridge_integration.py` and `verify_vpn_dns_policy.py`: **all passed**. The workspace verifier checked the 238-row register, all 151 original slots, and byte-for-byte parity of the nested roadmap ZIP.
- `bash tools/test_v23_focused_regressions.sh`: **8 passed, 0 failed**.
- `bash tools/test_v25_module_wiring_regressions.sh`: **10 passed, 0 failed**.
- `python3 -m unittest discover -s infra/tests -p 'test_*.py' -v`: **15 passed, 0 failed**.
- Shell syntax checks for the updated offline scripts and Python bytecode compilation for the source verifiers: **passed**.
- Bundle structure: **238** registered roadmap work products; **151/151** original roadmap slots populated; **102** Kotlin main sources and **64** Kotlin test sources; root and nested register inventories match exactly.
- `bash tools/test_v24_revocation_regressions.sh`: **NOT COMPLETED**. The process exceeded the environment execution limit both in the combined final run and in a separate run with a 5-minute limit; no pass/fail result is claimed for this v25 execution.
- The full aggregate Kotlin suite was not run to completion. The previous v24 report's 20-test result is historical and is not re-labelled as a v25 result.
- No Android Gradle/APK/AAB build, Android instrumentation, physical-device test, Rust/JNI/Anchor build, production web build, live gateway/settlement deployment or independent audit is claimed.

## Reproduction commands

```bash
python3 tools/verify_v25_module_wiring.py
python3 tools/verify_source_bundle.py
python3 tools/verify_roadmap_workspace.py
python3 tools/verify_roadmap_sql.py
python3 tools/verify_live_feature_wiring.py
python3 tools/verify_e2ee_integration.py
python3 tools/verify_private_file_integration.py
python3 tools/verify_private_content_encryption.py
python3 tools/verify_ip_address_leases.py
python3 tools/verify_global_bridge_integration.py
python3 tools/verify_vpn_dns_policy.py
bash tools/test_v23_focused_regressions.sh
bash tools/test_v24_revocation_regressions.sh
bash tools/test_v25_module_wiring_regressions.sh
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
```

The commands above are reproducible individually. In this execution, the v24 revocation harness exceeded the environment limit even when run alone; it must be treated as incomplete unless a future run finishes and reports its own result.
