# Offline store-and-forward privacy contract

## Required invariants
- Store-and-forward nodes retain ciphertext only; no plaintext preview, indexing or notification text is available to relays.
- Every queued item is bound to an authenticated group, sender, immutable membership snapshot and expiration policy.
- A relay cannot add recipients or alter the snapshot digest.
- Store quotas, TTL, queue pressure and deletion are explicit and auditable; no silent drop is reported as delivery.
- Revocation prevents future fetches but does not claim remote deletion of bytes already downloaded.
- Delivery and read receipts are separate signed device assertions. READ requires an explicit UI event.
- Logs must not contain plaintext, keys, recovery tokens or private file names.

## Current source boundary
The repository has group-key ciphertext transport and durable sender-side delivery metadata. It does not yet have the approved per-device ratchet, full inbound message/replay/receipt transaction, recipient ACL persistence or verified remote deletion acknowledgement. Existing shared-group-key encryption is not private per-device end-to-end encryption.

## Acceptance
Use adversarial tests for unauthorized relay access, group switch, expired content, quota exhaustion, reconnect replay, recipient revocation, snapshot substitution and logging leakage. Physical multi-device and independent crypto evidence are separate gates.
