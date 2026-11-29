# Smart contract audit scope

**Status: not audited.** The current Anchor source is not equivalent to a deployed, audited escrow.

Review PDA derivation, account constraints, authority model, mint/decimal enforcement, vault accounting, checked arithmetic, settlement state machine, arbitrator upgrade/powers, close/refund paths, token CPI, replay/idempotency and event/indexing consistency. Verify deployment Program ID and admin from trusted owner-controlled materials.

Required evidence: exact source hash, Anchor/Solana versions, reproducible build, test transcript, deployed program ID, upgrade authority, audit firm/reviewer, dated report, severity list and retest. Devnet tests are not Mainnet assurance.
