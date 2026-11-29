#!/usr/bin/env bash
set -euo pipefail
[[ "${MESHNET_ESCROW_CLUSTER:-}" == "devnet" ]] || { echo 'Deployment is restricted to Devnet by this script; set MESHNET_ESCROW_CLUSTER=devnet.' >&2; exit 1; }
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT/solana"
export MESHNET_ESCROW_PROGRAM_ID="${MESHNET_ESCROW_PROGRAM_ID:?required}"
export MESHNET_ESCROW_INITIAL_ADMIN="${MESHNET_ESCROW_INITIAL_ADMIN:?required}"
export ANCHOR_WALLET="${SOLANA_DEPLOY_KEYPAIR:?required}"
"$ROOT/infra/solana/check-escrow-env.sh"
anchor build --provider.cluster devnet
anchor program deploy --provider.cluster devnet --program-keypair "$MESHNET_ESCROW_PROGRAM_KEYPAIR"
echo 'Program deployed to Devnet only. Initialize the config PDA, verify the deployed bytecode/hash and upgrade authority, then publish MESHNET_ESCROW_PROGRAM_ID and mint to infra/.env.'
