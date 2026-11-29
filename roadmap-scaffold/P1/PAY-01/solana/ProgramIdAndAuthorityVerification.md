# Solana program ID and authority verification

The program source reads `MESHNET_ESCROW_PROGRAM_ID` and `MESHNET_ESCROW_INITIAL_ADMIN` from build environment and rejects invalid/equal keys. Values are intentionally absent from the source archive. Owner must provide separate Devnet/Mainnet records and verify deployment accounts, upgrade authority, admin key and source hash independently.
