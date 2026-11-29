#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
[[ -f infra/.env ]] || { echo 'Run bootstrap-infra.sh and configure infra/.env first.' >&2; exit 1; }
python3 - <<'PY'
from pathlib import Path
v={}
for line in Path('infra/.env').read_text().splitlines():
 if line and not line.startswith('#') and '=' in line:
  k,x=line.split('=',1); v[k]=x
if v.get('MESHNET_PUBLIC_DOMAIN','localhost') in ('','localhost'):
 raise SystemExit('Set MESHNET_PUBLIC_DOMAIN to a real DNS name before production start.')
if v.get('MESHNET_TURN_TLS_ENABLED','false').lower()=='true':
 for p in ('infra/secrets/turn-cert.pem','infra/secrets/turn-key.pem'):
  if not Path(p).is_file(): raise SystemExit('TURN TLS is enabled but missing '+p)
PY
infra/scripts/preflight.sh
export MESHNET_CADDYFILE=./caddy/Caddyfile.prod
docker compose --env-file infra/.env -f infra/compose.yaml up -d --build database control-plane edge
printf 'Production control plane started for %s. Start the video profile separately after configuring TURN TLS and its public IP. Verify DNS, TLS, firewall and monitoring before enrollment.\n' "$(grep '^MESHNET_PUBLIC_DOMAIN=' infra/.env | cut -d= -f2)"
