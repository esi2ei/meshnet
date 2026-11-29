# Recipient deletion and revocation policy

- Owner-issued revocation is versioned, signed and persisted before network dispatch.
- Offline peers receive the highest known tombstone on reconnect; older revocations cannot delete newer file versions.
- The receiver checks the authenticated owner identity and monotonic version before applying a tombstone.
- ACKs are per recipient and authenticated; local queue completion is not remote deletion completion.
- `DELETE_LOCAL` only removes local bytes. It never asserts removal from other devices or backups.
- Expired revocation records may be compacted only after every required recipient reaches the configured terminal state or after an explicit retention decision.
- Key rotation/removal is separate from metadata tombstoning; previously downloaded plaintext cannot be remotely clawed back.

The source has a durable local revocation queue policy and group-scoped library namespace work. Per-peer durable transport ACK and cryptographic erasure remain integration work.
