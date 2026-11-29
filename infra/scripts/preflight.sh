#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
command -v docker >/dev/null || { echo 'Docker is required.' >&2; exit 1; }
docker compose version >/dev/null || { echo 'Docker Compose plugin is required.' >&2; exit 1; }
[[ -f infra/.env ]] || { echo 'Run infra/scripts/bootstrap-infra.sh first.' >&2; exit 1; }
python3 - <<'PY'
from pathlib import Path
values={}
for line in Path('infra/.env').read_text().splitlines():
 if line and not line.startswith('#') and '=' in line:
  k,v=line.split('=',1); values[k]=v
import stat
mode=stat.S_IMODE(Path('infra/.env').stat().st_mode)
if mode & 0o077: raise SystemExit('infra/.env must be owner-readable/writable only (chmod 600).')
secret_dir=Path('infra/secrets')
if not secret_dir.is_dir(): raise SystemExit('infra/secrets directory missing; rerun bootstrap-infra.sh.')
if stat.S_IMODE(secret_dir.stat().st_mode) & 0o077: raise SystemExit('infra/secrets must be owner-only (chmod 700).')
for secret_file in secret_dir.iterdir():
 if secret_file.is_file() and stat.S_IMODE(secret_file.stat().st_mode) & 0o077:
  raise SystemExit(f'{secret_file} must be owner-only (chmod 600).')
required=['POSTGRES_PASSWORD','MESHNET_ENROLLMENT_SECRET','MESHNET_TURN_SHARED_SECRET','MESHNET_GATEWAY_TOKEN_SECRET','MESHNET_GATEWAY_INGEST_SECRET','MESHNET_SETTLEMENT_INGEST_SECRET']
missing=[k for k in required if len(values.get(k,''))<32 or values[k].startswith('REPLACE_')]
if missing: raise SystemExit('Missing/weak secrets: '+', '.join(missing))
if values.get('MESHNET_GATEWAY_ENABLED','false').lower()=='true' and values.get('MESHNET_PUBLIC_DOMAIN','localhost')=='localhost':
 print('WARNING: gateway is enabled with localhost domain; this is not public deployment configuration.')
if values.get('MESHNET_TURN_EXTERNAL_IP','')=='':
 print('WARNING: TURN external IP is unset; external NAT traversal may fail outside a local network.')
if values.get('MESHNET_TURN_TLS_ENABLED','false').lower()=='true':
 for f in ['infra/secrets/turn-cert.pem','infra/secrets/turn-key.pem']:
  if not Path(f).is_file(): raise SystemExit('TURN TLS enabled but missing '+f)
if values.get('MESHNET_GATEWAY_ENABLED','false').lower()=='true':
 tls=values.get('MESHNET_GATEWAY_TLS_ENABLED','false').lower()=='true'
 bind=values.get('MESHNET_GATEWAY_BIND_IP','127.0.0.1')
 if not tls and bind not in ('127.0.0.1','::1','localhost'):
  raise SystemExit('An unauthenticated cleartext proxy cannot bind to a public interface; enable gateway TLS and provision a certificate.')
 if tls:
  for f in ['infra/secrets/gateway-cert.pem','infra/secrets/gateway-key.pem']:
   if not Path(f).is_file(): raise SystemExit('Gateway TLS enabled but missing '+f)
print('Infrastructure environment preflight passed.')
PY
docker compose --env-file infra/.env -f infra/compose.yaml config --quiet
echo 'Compose configuration is valid.'
