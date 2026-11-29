# Security interoperability and schema policy

## Wire compatibility
- v6 parser, v6 AAD and v6 signature transcript remain byte-for-byte unchanged.
- v7 is a distinct codec and never falls back to v6 after parse/authentication failure.
- Reliable group delivery requires authenticated v7 capability from every snapshot recipient. A v6-only or unknown peer blocks reliable send; a separate explicit best-effort v6 action may be offered.
- No implicit downgrade, re-interpretation of generic v6 ACK as a member receipt or silent mixed-mode completion.

## Storage compatibility
This project snapshot has no prior released-app database migration contract. Do not invent a migration from `meshnet-group-delivery.db`. The active Outbox schema owns sender-side delivery state. Receiver message persistence needs its own explicit design before being used for receipts.

## Required migration tests
Fresh install, forward schema upgrade from every checked-in schema, rollback on injected constraint failure, restart recovery, corrupted-row quarantine, missing Android Keystore key, identity invalidation and group-switch cleanup.
