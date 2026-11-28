# Group Membership and Delivery Protocol

Status: partial implementation in PR #16; end-to-end group delivery is not implemented  
Protocol target: frame-bound group delivery remains a protocol v7 gate; current frame format remains v6

## 1. Problem and safety invariant

A broadcast ACK must never delete a group message merely because one device possesses the shared group key. A group key proves access to the encrypted group, not membership completeness or delivery to every intended recipient.

The current implementation therefore fails closed for broadcasts. Until this protocol is implemented, broadcast messages can remain in the durable outbox. Directed messages retain destination-bound receipt handling.

The invariant for the next implementation is:

> A group message is complete only when every device in the immutable recipient snapshot committed with that message has a valid, identity-authenticated delivery receipt, or an explicit, user-visible terminal policy has been applied to that recipient.

No automatic timeout may silently reinterpret an offline recipient as delivered.

## 2. Membership identity and admission

Each installation has a stable P-256 device identity. The public key is the member identity; the node ID is its truncated SHA-256 fingerprint. The private key remains in Android Keystore.

A JOIN event must contain:
- group identifier (derived from the group credential using a domain-separated hash; never the passphrase itself);
- member node ID and canonical public key;
- monotonically increasing per-member event counter;
- event ID and creation timestamp;
- protocol version and event type;
- signature by the joining device identity.

The receiver verifies that the public key fingerprints to the claimed node ID, validates the signature and group identifier, and persists the event idempotently.

**Admission policy must be explicit.** The current app has a shared group passphrase but no owner/admin identity, invitation certificate, or approval UI. Therefore possession of the passphrase currently grants the same cryptographic capability to every participant. It is not safe to silently treat one peer as a privileged membership authority. The first implementation may only claim “devices admitted with the shared group credential,” not administrator-approved membership. A future owner-controlled invitation/revocation model requires an explicit group-owner key, QR/deep-link invitation and recovery UX.

A shared passphrase also permits a malicious member to create additional device identities (Sybil admission). This protocol does not claim Sybil resistance. Rate limits and visible join notifications are necessary mitigations, not cryptographic prevention.

## 3. Replicated membership log

Membership is represented as an append-only, signed event log, not a mutable list sent by an arbitrary peer.

- JOIN is signed by the joining device.
- LEAVE is signed by the member leaving.
- **Implemented local primitive (not yet transported):** `MeshMembershipEvent` uses a canonical, domain-separated P-256 signature tied to group ID, event ID, member ID, public key, counter, type and timestamp. `MeshGroupMembershipStore` persists verified events in an append-only SQLite table, deduplicates exact retries, retains same-counter equivocation, supports bounded idempotent merge, and projects `ACTIVE`, `LEFT`, `INCOMPLETE` or `CONFLICTED` local state. The journal is bounded to 10,000 events per group / 50,000 total.
- **Implemented paged transport primitive (PR #46; CI-verified, physical-device verification pending):** `MeshCrypto.groupId` derives a stable domain-separated SHA-256 group identifier from the derived AES group key (the passphrase itself is never sent). `MeshForegroundService` appends a signed local JOIN on startup and a signed LEAVE on graceful stop; it republishes the current JOIN and requests synchronization when a transport peer connects. `MeshMembershipSyncProtocol` exchanges signed membership events over existing device-signed, group-encrypted v6 ephemeral frames. A bounded handshake advertises a stable per-install store ID; the receiver keeps a durable cursor scoped to (peer identity, remote store ID). Pages carry the source SQLite row cursor for every event, and the receiver advances the durable cursor only after every expected event in the page has been signature-verified and appended idempotently. The responder uses keyset pagination (64 events/page); chunk frames are bounded by the 120-byte application payload limit, include both page and event cursors, and are reassembled with a 10-minute TTL and bounded concurrent state. The foreground service retries lost handshakes and incomplete page requests; process recreation restarts from the last durable cursor. The group tag is 96 bits while the full group ID remains inside each signed event. Future-dated membership events beyond five minutes of clock skew are rejected; sync ordering uses the sender's append-only SQLite row IDs, not peer timestamps.
- **Verification boundary:** PR #46 was merged into `main` as `54765162ad7970de843c1c608268ac3cd5098dc2`; exact-head CI run [#294](https://github.com/esi2ei/meshnet/actions/runs/46164593799) passed Node 22 checks, Android debug APK assembly/signature verification and the focused API 36 instrumentation suite. The full Android suite and physical-device packet-loss/process-death convergence remain unverified. The current frame protocol remains v6; no dedicated protocol-v7 frame binding, stale-roster UX or sender/recipient delivery integration exists. The local membership and delivery SQLite databases are not encrypted at rest. The observed roster is still not global consensus.
- Events are keyed by event ID and deduplicated.
- A member's counter must increase; conflicting events at the same counter are retained as equivocation evidence and must not be resolved by “last write wins.”
- Roster state is a deterministic projection of verified events.
- Roster events are persisted before they are relayed or acknowledged.
- Offline peers exchange missing event IDs / bounded log pages when a link becomes available.
- Events are retained for the group lifetime; expiry must not silently erase membership history.
- A device that has been offline cannot be assumed removed. Reconnection requires log reconciliation before it can claim a current roster view.

Because the mesh is partitionable, replicas can temporarily have different roster views. There is no global membership consensus in the current offline architecture. Consequently, a sender can guarantee delivery only to the exact roster snapshot it records, not to an unknowable set of devices that may have joined elsewhere during a partition.

## 4. Immutable recipient snapshot

At message creation, the sender stores:
- message ID;
- group ID;
- canonical sorted member node IDs in the observed roster projection;
- roster-log checkpoint / digest;
- snapshot creation time and protocol version.

The snapshot is immutable for that message. A later JOIN does not retroactively become a recipient; a later LEAVE does not erase the obligation for an already-created message. The user may explicitly cancel or expire an obligation under a visible policy, but it must not be represented as successful delivery.

**Implemented local primitive (not yet connected to message sending):** `MeshGroupDeliverySnapshot` is signed by the sender and binds message ID, group ID, sender key, digest of the observed roster, sorted recipient node IDs/public keys and creation time. Snapshot creation accepts only signature-verified membership events, rejects incomplete/conflicted counter histories, validates every recipient key-to-node-ID binding and excludes the sender from the remote recipient list. `MeshGroupDeliveryLedger` atomically persists the immutable snapshot and pending-recipient rows. A later JOIN cannot alter the stored snapshot.

**Implemented local receipt ledger (not yet transported):** `MeshMemberDeliveryReceipt` signs message/group/member/key/snapshot digest/receipt ID/type/time with a domain-separated P-256 signature. The ledger rejects non-recipients, key substitution and wrong snapshot digests; stores receipt evidence append-only; treats exact retries idempotently; preserves receipt-ID equivocation as an error; and advances per-member state monotonically from ACCEPTED to DELIVERED to READ. Completion is true only when every stored snapshot recipient has DELIVERED or READ. Storage is bounded (6,000 snapshots, 250,000 recipient rows and 250,000 receipt events) and applies backpressure instead of evicting records.

These delivery primitives are not yet bound into a versioned frame, connected to the router/outbox or UI, or committed atomically with the original message. Membership synchronization now uses bounded, paged, crash-resumable reconciliation over current v6 ephemeral frames (PR #46); physical-device convergence and recovery remain unverified. The delivery and membership databases are not encrypted at rest. The local observed roster is not globally authoritative.

The snapshot and its digest must be bound into the signed/encrypted origin frame (protocol v7). Relays may update mutable transport routing metadata but may not alter the signed recipient snapshot.

Before sending, the UI must disclose when the roster is stale or incomplete. “Delivered to all group members” must not be displayed; the precise statement is “delivered to all members in this message's recorded snapshot.”

## 5. Per-member delivery receipts

A recipient emits a receipt only after:
1. authenticating the origin frame and its sender signature;
2. confirming its own node ID is in the immutable recipient snapshot;
3. committing the message to durable local storage;
4. committing a receipt record keyed by (group ID, message ID, recipient node ID).

The receipt contains message ID, recipient node ID, recipient public-key fingerprint, receipt type (accepted/delivered/read as distinct states), timestamp, and snapshot digest. It is signed by the recipient identity and group-encrypted for transport.

The sender verifies:
- signature and node ID/public-key binding;
- **Implemented local primitive:** the ledger performs these checks, binds each receipt to the exact stored snapshot, and validates the expected public key for that recipient;
- receipt message ID and snapshot digest;
- recipient is a member of that exact snapshot;
- receipt type is permitted by the UI's completion policy;
- duplicate receipts are idempotent.

A receipt from a member outside the snapshot is rejected. One member's receipt increments only that member's ledger row; it never deletes the whole message by itself.

The sender retires the durable message only when every snapshot recipient has reached the configured terminal state. If the sender itself is in the snapshot, local durable acceptance is recorded explicitly. Read receipts are optional and must not be conflated with delivery.

## 6. Outbox and offline behavior

Proposed durable tables:
- `membership_events(group_id, event_id, member_id, counter, event_type, payload, signature, created_at)`;
- `membership_state(group_id, member_id, public_key, state, last_counter, last_event_id)` (rebuildable projection);
- `message_snapshots(message_id, group_id, roster_digest, snapshot_json, created_at, policy)`;
- `member_receipts(message_id, member_id, receipt_type, receipt_id, payload, received_at)`.

Use SQLite transactions to persist a message, its immutable snapshot and all pending-recipient rows atomically. Use unique constraints on event IDs, (group_id, member_id, counter), (message_id, member_id, receipt_type), and receipt IDs. Never evict unacknowledged message snapshots or receipts due to a bounded cache policy; apply backpressure instead.

Offline members remain pending. A message may be marked “partially delivered” while one or more recipients are offline. Expiration, cancellation and retention are explicit user-visible terminal states, not ACKs.

## 7. Required adversarial tests

- Forged JOIN, LEAVE and receipt signatures are rejected.
- Public key / node ID mismatch is rejected.
- Replayed event IDs and counters are idempotent; conflicting counters are recorded as equivocation.
- A malicious member cannot mutate a previously signed snapshot.
- A receipt from a non-recipient is rejected.
- One receipt never retires a multi-member message.
- Duplicate receipts do not double-count.
- A member joining after message creation is not added to the old snapshot.
- A LEAVE received after message creation does not silently erase its pending obligation.
- Partitioned replicas merge the same event set to the same projection.
- A stale roster is visibly marked and never represented as globally complete.
- Outbox restart/crash tests prove message snapshot and receipt ledger are transactionally durable.
- A 3+ device physical test covers offline recipient reconnection and replay.

## 8. Implementation gates

Do not enable “all members delivered” or retire group broadcasts until all of these are true:
1. protocol v7 frame binding and compatibility policy are implemented (current membership transport is a bounded v6 ephemeral application envelope, not the final frame-bound protocol);
2. JOIN/LEAVE event verification, local durable log, automatic local JOIN and bounded paged crash-resumable peer reconciliation are implemented and focused-CI verified in PR #46; physical-device convergence, stale-roster signaling and lifecycle UX remain required;
3. roster reconciliation and stale-view signaling are implemented;
4. local immutable snapshots and per-member receipt events/recipient rows are transactionally persisted; integration with the original outbox message transaction remains required;
5. sender and receiver adversarial instrumentation tests pass on the exact implementation head, including forged signatures, key substitution, non-recipients, duplicate/equivocating receipts, partial delivery and restart recovery;
6. physical multi-device offline/reconnect tests pass;
7. UI clearly distinguishes delivered, partially delivered, offline, expired and cancelled states.

Until all gates pass, retain the current fail-closed broadcast ACK behavior. The new local membership log is foundational storage only and must not be used to retire a broadcast.


## 9. MSG-01 implementation preflight — 2026-11-29

A source-level trace was completed against the current `main` baseline before changing runtime behavior.

### Observed call and persistence boundaries

- `MeshForegroundService.onCreate()` creates `MeshQueueStore`, which owns `meshnet-outbox.db`. Mesh startup separately creates `MeshGroupMembershipStore`, which owns `meshnet-group-membership.db`.
- `MeshGroupDeliveryLedger` owns a third database, `meshnet-group-delivery.db`. It is a local primitive: the foreground service does not construct it, the router has no ledger callbacks, and no production message-send or receipt path invokes it.
- `MeshRouter.sendMessageInternal()` creates a protocol-v6 `MeshFrame` and submits its encoded bytes through the outbox callback. A broadcast has no destination and carries no immutable recipient snapshot or snapshot digest.
- `MeshRouter.receive()` accepts an ACK only after `validateAcknowledgement` succeeds. The service wires that check to `MeshQueueStore.receiptMatches()`; this validates a stored directed destination only. A broadcast without a directed target therefore remains fail-closed. The router then calls the outbox acknowledgement callback only for a validated receipt.
- `MeshFrame.PROTOCOL_VERSION` is 6. Its encoded envelope and AAD do not bind a group snapshot, roster checkpoint or per-member receipt. Do not retrofit these fields into v6 or silently reinterpret a v6 ACK as a group receipt.
- `MeshGroupDeliveryLedger.createSnapshot()` transactionally writes its snapshot and recipient rows, and `recordReceipt()` transactionally writes receipt evidence and monotonic per-member progress — but those transactions are isolated from the outbox database. Separate SQLiteOpenHelper files do not provide one atomic message + snapshot + recipient commit.
- The membership store exposes a locally observed roster and deliberately retains incomplete/conflicted states. It is not global consensus; a sender can promise delivery only to its recorded local snapshot.

### Confirmed blockers and decisions

1. **No production integration exists yet.** The local delivery ledger must not be described as active group delivery, and its `allDelivered()` result must not retire outbox messages.
2. **The current three-database layout cannot satisfy the required atomic write.** MSG-01a consolidates delivery evidence into the existing Outbox SQLiteOpenHelper; message, immutable snapshot and recipient rows now have one transaction owner. This is a pre-release project with no prior shipped database contract, so no legacy delivery-database copy/migration is required. Initialize the unified schema on first run and keep only forward SQLite schema upgrades for future releases. Do not claim cross-database atomicity or add a parallel Room database.
3. **Protocol negotiation is a prerequisite.** Keep v6 behavior and directed receipts compatible. Define a versioned v7 capability/negotiation and downgrade policy before sending snapshot-bound frames; old peers must not mistake v7 content for v6.
4. **Queue pressure remains a user-data risk.** The active outbox is bounded at 6,000 rows and fails closed rather than evicting unacknowledged messages. Group messages currently have no safe retirement path. Do not add timeout-based success or silently discard offline recipients.
5. **The UI has no truthful group-delivery state machine yet.** It must distinguish pending, partially delivered, delivered-to-recorded-snapshot, offline, expired and cancelled; stale/incomplete roster state must be visible before sending.
6. **At-rest protection remains unresolved.** The membership and delivery databases are not encrypted at rest. Define key binding, recovery, export and migration behavior before treating the new evidence as durable security-grade state.

### Safe next implementation order

- **MSG-01a — persistence contract:** use the existing Outbox SQLiteOpenHelper as the sole transaction owner; create delivery tables in the first-run schema and persist message + immutable snapshot + recipient rows atomically. This is pre-release: do not add a legacy app-database migration path; preserve ordinary forward schema upgrades for future releases. Test first-run schema, rollback and restart recovery. Keep existing v6 sends unchanged.
- **MSG-01b — protocol contract:** specify v7 frame binding, capability negotiation, downgrade rejection, replay/idempotency and v6 interoperability vectors before changing the frame codec.
- **MSG-01c — sender path:** create a snapshot only from a verified, complete local roster; persist it with the outbox message in the same transaction; if the roster is stale/incomplete or capacity is unavailable, reject or clearly disclose the condition without losing the draft/message.
- **MSG-01d — receiver and receipt path:** verify sender frame and snapshot, persist the message before issuing a signed per-member receipt, then verify and append receipts at the sender. A single receipt must never retire a multi-recipient message.
- **MSG-01e — lifecycle/UI:** add crash/restart, offline/late-join/leave, partial-delivery, cancellation/expiry and queue-pressure tests; only retire a broadcast when every original snapshot recipient reaches an explicitly allowed terminal state.

**MSG-01a implementation update — 2026-11-29:** `MeshQueueStore` now owns delivery snapshot, recipient and receipt tables alongside the outbox. `MeshGroupDeliveryLedger` delegates to that same SQLiteOpenHelper, and `enqueueGroupMessage` writes the frame, signed immutable snapshot and recipient rows in one transaction. An injected recipient-insert failure test verifies complete rollback; first-run schema and process-restart persistence tests cover initialization and recovery. Since Meshnet has no prior shipped release, the unnecessary legacy `meshnet-group-delivery.db` copy path was removed; there is no legacy delivery database contract to migrate. Existing v6 send/ACK behavior is unchanged and fail-closed. Exact-head Android CI remains required before treating the slice as verified.
