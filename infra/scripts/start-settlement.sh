#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
[[ -f infra/.env ]] || { echo 'Run bootstrap-infra.sh first.' >&2; exit 1; }
python3 - <<'PY'
from pathlib import Path
v={}
for line in Path('infra/.env').read_text().splitlines():
 if line and not line.startswith('#') and '=' in line:
  k,x=line.split('=',1); v[k]=x
if v.get('MESHNET_ESCROW_CLUSTER')!='devnet': raise SystemExit('This settlement stack is restricted to Devnet; set MESHNET_ESCROW_CLUSTER=devnet.')
for key in ('MESHNET_ESCROW_PROGRAM_ID','MESHNET_ESCROW_USDC_MINT'):
 if not v.get(key): raise SystemExit('Set '+key+' after the escrow program is built and deployed to Devnet.')
if not v.get('SOLANA_RPC_URL','').startswith('https://'):
 raise SystemExit('Settlement indexer requires an HTTPS Solana RPC endpoint.')
PY
infra/scripts/preflight.sh
docker compose --env-file infra/.env -f infra/compose.yaml --profile settlement up -d --build settlement-indexer
echo 'Finalized Devnet settlement indexer started. This does not deploy or audit the on-chain program.'
