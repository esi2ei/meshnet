#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
[[ -f infra/.env ]] || { echo 'Run bootstrap-infra.sh first.' >&2; exit 1; }
python3 - <<'PYENV'
from pathlib import Path
v={}
for line in Path('infra/.env').read_text().splitlines():
 if line and not line.startswith('#') and '=' in line:
  k,x=line.split('=',1); v[k]=x
public=v.get('MESHNET_PUBLIC_DOMAIN','localhost') not in ('','localhost')
if public:
 if v.get('MESHNET_TURN_TLS_ENABLED','false').lower()!='true':
  raise SystemExit('Public TURN requires MESHNET_TURN_TLS_ENABLED=true.')
 if not v.get('MESHNET_TURN_EXTERNAL_IP'):
  raise SystemExit('Public TURN requires MESHNET_TURN_EXTERNAL_IP.')
 for p in ('infra/secrets/turn-cert.pem','infra/secrets/turn-key.pem'):
  if not Path(p).is_file(): raise SystemExit('Public TURN TLS is missing '+p)
PYENV
infra/scripts/preflight.sh
docker compose --env-file infra/.env -f infra/compose.yaml --profile video up -d turn
