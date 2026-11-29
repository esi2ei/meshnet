# Offline library advertisement and revocation protocol

This document describes the source-level protocol implemented by `MeshOfflineLibrary` and `MeshForegroundService`. `MeshOfflineLibrary` requires the 64-character derived group ID at construction and stores each catalogue, remote listing, downloaded blob and revocation ledger below `filesDir/meshnet-library/groups/<first-128-bits-of-SHA-256-namespace>`. The group ID itself is never interpolated into a filesystem path. Service startup restores the namespace only when the locally encrypted saved credential can be read; successful group unlock selects that group's namespace. A credential change detaches the previous namespace before the new group is started. Explicit credential forgetting deletes all group namespaces. An unscoped pre-namespace catalogue is not automatically imported into a group namespace; this is consistent with the project's pre-release status and no released-app migration contract. The messages are authenticated by the surrounding MeshRouter frame; the `origin` passed to the handler is the verified sender identity, not a name supplied by the payload.

## Legacy compatibility

The sender continues to broadcast the existing v1 control messages for older clients:

- `~L1A|<sha256>|<size>|<safe-name>` — advertise a locally available content hash.
- `~L1R|<sha256>` — best-effort unpublish notification.

Legacy advertisements have no publication-generation identifier. A v2 receiver therefore suppresses a legacy advertisement when it has a still-live revocation tombstone for the same `(origin, contentId)`. A legacy revocation only removes a legacy catalogue entry; it cannot delete a newer v2 publication whose revision cannot be represented by the v1 message.

## Versioned ephemeral controls

New clients also exchange the following controls through the authenticated ephemeral channel. Legacy clients ignore these unknown ephemeral payloads, while still receiving the v1 fallback above.

- `~L1A2|<sha256>|<size>|<revision>|<safe-name>` — versioned advertisement.
- `~L1R2|<sha256>|<revision>|<revoked-at-ms>` — versioned revocation.
- `~L1R2B|<entry>;...` — batch of up to 16 revocations; each entry is `<sha256>,<revision>,<revoked-at-ms>`.

`revision` is a fresh 128-bit random value encoded as 32 lowercase hexadecimal characters. Re-publishing the same content after removal creates a new revision. A revocation is accepted only for its authenticated origin and is bound to the exact publication revision, so a delayed revocation for an older publication cannot remove a newer publication of the same content hash.

## Persistence and replay

The `catalog.json` AtomicFile catalogue stores revocation tombstones alongside local and remote items. Local tombstones are retained for up to eight days, bounded to 512 entries globally and 128 per origin. They are replayed in batches of 16 when the service announces the offline library after mesh/peer reconnection. Remote tombstones are persisted too, preventing stale advertisements from recreating a revoked legacy or versioned catalogue entry after process restart.

Remote advertisements expire after seven days without refresh. The eight-day tombstone window intentionally exceeds that cache TTL. The local file is removed from the local catalogue before its blob is deleted, so a failed physical delete cannot make it servable again; startup orphan cleanup retries removal of an unindexed blob.

## Security and compatibility boundaries

- Only the authenticated provider origin can revoke that provider's catalogue publication.
- Versioned revocations are idempotent; repeated messages for the same `(origin, contentId, revision)` do not affect a later revision.
- V1 broadcasts remain as a compatibility fallback. V2 controls are ephemeral and replayed from persistent local tombstones on reconnect.
- The sender does **not** have a per-peer ACK ledger. It cannot prove that every peer received or applied a revocation; the tombstone replay window and remote-cache TTL provide bounded eventual cleanup, not an all-recipient delivery guarantee.
- Removing a publication removes the provider's local copy and its remote catalogue advertisements. It does not remotely delete copies that other users already downloaded.
- A legacy-only peer cannot understand publication revisions. Its catalogue remains subject to the legacy best-effort revoke and seven-day advertisement expiry behavior.
- Catalogue namespaces are group-specific, but this does not encrypt local blobs at rest. Explicit credential forgetting removes all group namespaces from app-private storage; physical flash-media erasure is not guaranteed. Encryption-at-rest/key wrapping remains a separate DATA-01 requirement.

Consequently, this work advances DATA-01 but does not close its acceptance criteria for private-file ACLs, encrypted-at-rest stores, per-peer durable acknowledgement, or remote downloaded-copy deletion policy.


## Catalogue write failure semantics

Publication commits, remote-advertisement updates, pending-download transitions and download promotion snapshot the in-memory catalogue before mutation. If the AtomicFile write fails, the previous in-memory maps are restored and newly written blobs that are no longer indexed are pruned. This prevents the live service from serving an item whose catalogue commit returned a failure and would otherwise disappear after process restart. The instrumentation suite includes injected write-failure cases; those tests still require execution on Android to validate platform `AtomicFile` behavior.
