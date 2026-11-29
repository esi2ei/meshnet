#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
[[ -f infra/.env ]] || { echo 'Run bootstrap-infra.sh first.' >&2; exit 1; }
grep -q '^MESHNET_GATEWAY_ENABLED=true$' infra/.env || { echo 'Set MESHNET_GATEWAY_ENABLED=true only after operator/legal review.' >&2; exit 1; }
infra/scripts/preflight.sh
docker compose --env-file infra/.env -f infra/compose.yaml --profile internet-gateway up -d --build internet-gateway
