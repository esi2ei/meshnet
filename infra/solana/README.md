# Solana escrow infrastructure

`settlement_indexer.py` is an optional, read-only watcher. It polls `getSignaturesForAddress` at `finalized` commitment, fetches each transaction, checks `meta.err`, tracks Anchor invocation nesting, decodes only the `OrderSettled` Anchor event emitted by the configured escrow program, and submits an HMAC-authenticated immutable settlement event to the control plane. The control plane enforces unique transaction signature and unique order PDA so the same order cannot be reconciled twice.

The watcher deliberately does not create transactions, manage wallet keys, initialize the escrow config or deploy code. The existing Anchor program is non-custodial and requires a buyer/provider or arbitrator signature. `build-devnet.sh` and `deploy-devnet.sh` require caller-provided keypairs outside the repository; deploy is restricted to Devnet. There is no mainnet deployment script.

Before enabling the `settlement` Compose profile:

1. Review and independently audit the Rust program and its compiled binary.
2. Verify program ID and deployment authority from Solana RPC; keep both keypairs outside this checkout.
3. Verify the canonical USDC mint for the selected cluster and initialize the one-time config PDA with that exact mint and a reviewed arbitrator. `MESHNET_ESCROW_USDC_MINT` must be the same verified value.
4. Run adversarial Anchor/LiteSVM tests and wallet integration tests; confirm the program ID and upgrade authority after Devnet deployment.
5. Obtain financial, tax and legal approval. Devnet USDC is test asset only. The watcher is not a payment processor or custodian.

Anchor records settlement amount in USDC base units (six decimal places for canonical USDC). The watcher trusts the configured program ID and mint, not arbitrary user-supplied webhook data. It does not independently audit the deployed binary or prove legal ownership of funds.
