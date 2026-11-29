#!/usr/bin/env bash
set -euo pipefail
CRATE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../meshnet-e2ee" && pwd)"
cd "$CRATE_DIR"
cargo test --all-targets
