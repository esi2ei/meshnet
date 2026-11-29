#!/usr/bin/env bash
set -euo pipefail
: "${MESHNET_ESCROW_PROGRAM_ID:?Set program ID derived from your escrow program keypair}"
: "${MESHNET_ESCROW_INITIAL_ADMIN:?Set administrator public key}"
: "${MESHNET_ESCROW_USDC_MINT:?Set canonical USDC mint for chosen cluster}"
: "${SOLANA_DEPLOY_KEYPAIR:?Set path to the deployer wallet keypair outside the repository}"
: "${MESHNET_ESCROW_PROGRAM_KEYPAIR:?Set path to the escrow program keypair under protected storage}"
command -v solana-keygen >/dev/null || { echo 'solana-keygen is required' >&2; exit 1; }
command -v anchor >/dev/null || { echo 'Anchor CLI is required' >&2; exit 1; }
[[ -f "$SOLANA_DEPLOY_KEYPAIR" && -f "$MESHNET_ESCROW_PROGRAM_KEYPAIR" ]] || { echo 'Wallet/program keypair file missing' >&2; exit 1; }
[[ "$(solana-keygen pubkey "$MESHNET_ESCROW_PROGRAM_KEYPAIR")" == "$MESHNET_ESCROW_PROGRAM_ID" ]] || { echo 'Program keypair does not match MESHNET_ESCROW_PROGRAM_ID' >&2; exit 1; }
[[ "$(solana-keygen pubkey "$SOLANA_DEPLOY_KEYPAIR")" == "$MESHNET_ESCROW_INITIAL_ADMIN" ]] || { echo 'Deployer wallet does not match MESHNET_ESCROW_INITIAL_ADMIN' >&2; exit 1; }
if [[ "$MESHNET_ESCROW_PROGRAM_ID" == "$MESHNET_ESCROW_INITIAL_ADMIN" ]]; then echo 'Program and admin keys must differ' >&2; exit 1; fi
echo 'Escrow deployment identity checks passed.'
