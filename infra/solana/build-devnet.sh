#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT/solana"
export MESHNET_ESCROW_PROGRAM_ID="${MESHNET_ESCROW_PROGRAM_ID:?required}"
export MESHNET_ESCROW_INITIAL_ADMIN="${MESHNET_ESCROW_INITIAL_ADMIN:?required}"
export ANCHOR_WALLET="${SOLANA_DEPLOY_KEYPAIR:?required}"
"$ROOT/infra/solana/check-escrow-env.sh"
anchor build --provider.cluster devnet
anchor test --skip-local-validator --provider.cluster devnet
