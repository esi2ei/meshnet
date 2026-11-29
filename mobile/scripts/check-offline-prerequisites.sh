#!/usr/bin/env bash
# Backwards-compatible entry point; keep one authoritative prerequisite check.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec "$ROOT/mobile/scripts/verify-offline-bundle.sh"
