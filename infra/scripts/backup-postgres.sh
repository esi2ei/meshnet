#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
ENV_FILE="infra/.env"
[[ -f "$ENV_FILE" ]] || { echo 'Run bootstrap-infra.sh first.' >&2; exit 1; }
command -v docker >/dev/null || { echo 'Docker is required.' >&2; exit 1; }
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
DEST="${1:-infra/backups/meshnet-${STAMP}.dump}"
mkdir -p "$(dirname "$DEST")"
umask 077
TMP="${DEST}.tmp"
trap 'rm -f "$TMP"' EXIT
docker compose --env-file "$ENV_FILE" -f infra/compose.yaml exec -T database \
  pg_dump -U meshnet -d meshnet -Fc > "$TMP"
test -s "$TMP"
mv "$TMP" "$DEST"
trap - EXIT
(cd "$(dirname "$DEST")" && sha256sum "$(basename "$DEST")" > "$(basename "$DEST").sha256")
chmod 600 "$DEST" "${DEST}.sha256"
echo "PostgreSQL backup created: $DEST"
