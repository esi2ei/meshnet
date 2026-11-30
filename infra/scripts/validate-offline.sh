#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
python3 tools/verify_ci_action_pinning.py
python3 -m py_compile infra/control-plane/server.py infra/control-plane/db.py infra/gateway/gateway.py infra/solana/settlement_indexer.py
python3 tools/verify_ui_feature_coverage.py
python3 tools/verify_live_feature_wiring.py
python3 tools/verify_private_file_integration.py
python3 tools/verify_e2ee_integration.py
python3 tools/verify_global_bridge_integration.py
python3 tools/verify_vpn_dns_policy.py
python3 tools/verify_v25_module_wiring.py
bash tools/test_v23_focused_regressions.sh
bash tools/test_v25_module_wiring_regressions.sh
bash tools/test_global_bridge_codec_compile.sh
if command -v kotlinc >/dev/null 2>&1; then
  bash tools/test_mesh_prekey_wire_format.sh
  bash tools/test_e2ee_coordinator_compile.sh
  bash tools/test_e2ee_epoch_gate.sh
  if [[ "${MESHNET_RUN_FULL_JVM:-0}" == "1" ]] && command -v javac >/dev/null 2>&1; then
    JAVA_OPTS="${JAVA_OPTS:--Xmx2g -Xms128m}" bash tools/run_roadmap_jvm_tests.sh
  else
    echo "SKIP: full roadmap JVM suite (run separately with MESHNET_RUN_FULL_JVM=1; large Kotlin compilation is intentionally opt-in)"
  fi
else
  echo "SKIP: Kotlin P-256 protocol harness, E2EE source compile check and roadmap JVM suite (kotlinc unavailable)"
fi
python3 tools/verify_roadmap_sql.py
python3 tools/rebuild_roadmap_scaffold_zip.py
python3 tools/verify_roadmap_workspace.py
python3 tools/verify_source_bundle.py
python3 - <<'PYCODE'
from pathlib import Path
try:
    import yaml
except ImportError as exc:
    raise SystemExit('PyYAML is required for the Compose syntax check; install it with: python -m pip install PyYAML') from exc
compose = yaml.safe_load(Path('infra/compose.yaml').read_text(encoding='utf-8'))
required = {'database', 'control-plane', 'edge', 'turn', 'settlement-indexer', 'internet-gateway'}
missing = required - set(compose.get('services', {}))
if missing:
    raise SystemExit(f'Missing Compose services: {sorted(missing)}')
volume = compose['services']['database']['volumes'][0]
if volume != 'meshnet-postgres:/var/lib/postgresql':
    raise SystemExit('PostgreSQL 18 volume must be mounted at /var/lib/postgresql')
expected_images = {
    'database': 'postgres:18.7-alpine3.24',
    'edge': 'caddy:2.11.9-alpine',
    'turn': 'coturn/coturn:4.19.2-r0',
}
for service, expected in expected_images.items():
    if compose['services'][service].get('image') != expected:
        raise SystemExit(f'{service} image tag mismatch: expected {expected}')
if 'python:3.12.16-slim-bookworm' not in Path('infra/control-plane/Dockerfile').read_text():
    raise SystemExit('Control-plane Docker base image tag mismatch')
print('PASS: Compose YAML service inventory, pinned base images and PostgreSQL 18 data mount')
PYCODE
