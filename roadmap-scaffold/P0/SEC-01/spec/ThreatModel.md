# SEC-01 working threat model

**State: source-derived draft; not approved.**

## Assets
Device signing identity and private key; group membership and key material; message plaintext; sender Outbox and receiver message store; per-member delivery receipts; private file metadata/content; route/address claims; wallet authorizations and settlement records.

## Trust boundaries
Android Keystore ↔ app process; WebView ↔ JavaScript bridge; peer ↔ transport; authenticated identity ↔ claimed node ID; group roster ↔ immutable message snapshot; router ↔ SQLite transaction; local file store ↔ remote peer; wallet adapter ↔ chain; Devnet source ↔ any potential Mainnet deployment.

## Adversaries
Unauthenticated nearby peer; authenticated but malicious group member; compromised relay; stale/replayed device; malicious or revoked owner device; local process/data extractor; malicious WebView content; faulty network/clock; misconfigured operator or build pipeline.

## Current controls observed
P-256 device signing and origin verification, AES-GCM message encryption under a shared group key, strict v6 frame bounds, signed membership events/snapshot, single Outbox transaction for sender frame+snapshot+recipients, generic ACK hardening and group-scoped membership cursors.

## Known gaps
Shared group key is not per-device E2E and has no forward secrecy; no approved ratchet; no fully integrated device approval/revocation; no durable receiver message/replay/receipt transaction; proposed v7 source modules are isolated and not yet production-wired; private file ACL/at-rest encryption not complete; physical transport and performance evidence absent.

## Security requirements
Fail closed on unknown identity, stale/conflicted roster, invalid signature, downgrade, replay, missing key, database failure, missing user consent and ambiguous route. Never claim remote deletion, human read, payment settlement or production readiness without corresponding evidence.
