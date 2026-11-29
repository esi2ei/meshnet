#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
[[ -f infra/.env ]] || infra/scripts/bootstrap-infra.sh
infra/scripts/preflight.sh
docker compose --env-file infra/.env -f infra/compose.yaml up -d --build database control-plane edge
echo "Control plane: https://localhost:$(grep '^MESHNET_HTTPS_PORT=' infra/.env | cut -d= -f2)/healthz"
echo 'Optional profiles: --profile video and --profile internet-gateway. Do not enable public gateway without policy review.'
