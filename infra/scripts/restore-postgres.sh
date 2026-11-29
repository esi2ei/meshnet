#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
BACKUP="${1:?Usage: restore-postgres.sh <backup.dump> (destructive)}"
[[ -s "$BACKUP" ]] || { echo 'Backup file is missing or empty.' >&2; exit 1; }
[[ -f infra/.env ]] || { echo 'Run bootstrap-infra.sh first.' >&2; exit 1; }
command -v docker >/dev/null || { echo 'Docker is required.' >&2; exit 1; }
VERIFY="${2:-}"
[[ "$VERIFY" == "RESTORE" ]] || { echo 'Restore is destructive. Re-run with the literal second argument RESTORE after verifying the backup.' >&2; exit 1; }
(cd "$(dirname "$BACKUP")" && sha256sum -c "$(basename "$BACKUP").sha256")
docker compose --env-file infra/.env -f infra/compose.yaml exec -T database \
  pg_restore -U meshnet -d meshnet --clean --if-exists --no-owner < "$BACKUP"
echo 'Database restore command completed. Verify application health and row counts before reopening traffic.'
