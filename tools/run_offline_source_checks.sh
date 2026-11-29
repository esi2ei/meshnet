#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
python3 tools/verify_source_bundle.py
python3 tools/verify_roadmap_workspace.py
python3 tools/verify_roadmap_sql.py
python3 tools/verify_live_feature_wiring.py
python3 tools/verify_global_bridge_integration.py
python3 tools/verify_vpn_dns_policy.py
python3 tools/verify_v25_module_wiring.py
python3 tools/verify_ip_address_leases.py
python3 tools/verify_private_content_encryption.py
python3 tools/verify_private_file_integration.py
bash tools/test_v23_focused_regressions.sh
bash tools/test_v24_revocation_regressions.sh
bash tools/test_v25_module_wiring_regressions.sh
bash tools/test_global_bridge_codec_compile.sh
bash tools/test_e2ee_coordinator_compile.sh
bash tools/test_private_file_transfer_compile.sh
bash -n tools/run_roadmap_jvm_tests.sh
python3 -m py_compile tools/verify_source_bundle.py tools/verify_roadmap_workspace.py tools/verify_roadmap_sql.py tools/verify_live_feature_wiring.py tools/verify_global_bridge_integration.py tools/verify_vpn_dns_policy.py tools/verify_v25_module_wiring.py tools/verify_ip_address_leases.py tools/verify_private_content_encryption.py tools/verify_private_file_integration.py
rm -rf tools/__pycache__
if [[ "${MESHNET_RUN_FULL_JVM:-0}" == "1" ]]; then
  ./tools/run_roadmap_jvm_tests.sh
else
  echo "SKIP: full roadmap JVM suite (set MESHNET_RUN_FULL_JVM=1 to run the large aggregate compilation)"
fi
