# Group Membership and Delivery Protocol

**Current status (2026-12-01):** Experimental live v7 group delivery is integrated in the Android foreground service. v6 remains the default unless the user explicitly opts this group into v7. A v7 send requires a complete, conflict-free local membership projection and fresh signed capability readiness for every ACTIVE snapshot recipient; the sender commits a v7 frame, immutable snapshot and recipient rows atomically. Incoming v7 chunks require local opt-in and an ACTIVE authenticated sender with a fresh signed capability. The receiver verifies frame/snapshot/recipient bindings, atomically commits the message and replay marker, then persists and sends a signed per-member receipt; the sender verifies the receipt against the immutable snapshot and advances monotonic per-member progress. A selected v7 send fails closed and never silently falls back to v6. PR #61 changed v7 cleanup so expired partial and quarantined evidence is not automatically deleted after 90 days.

**Security/release gate:** the application payload still uses the shared group AES-GCM key. This is not per-device end-to-end encryption, has no ratchet or forward secrecy, and has not passed independent cryptographic review or physical multi-device interoperability testing. This is an experimental source/runtime path, not release-approved messaging.

**Membership authority boundary:** local membership projections are authenticated and group-scoped but are not an owner-approved invitation/revocation system. Possession of the shared group credential is not proof of owner authorization. Membership authority, enrollment, key rotation and revocation remain open.

## 1. Problem and safety invariant

A broadcast ACK must never delete a group message merely because one device possesses the shared group key. A group key proves access to the encrypted group, not membership completeness or delivery to every intended recipient.

The legacy v6 group-broadcast path still fails closed for interpreting generic ACKs as per-member delivery; a shared group key and one ACK do not prove delivery to the intended roster. The separate v7 path described above is wired behind explicit per-group opt-in and uses signed, snapshot-bound per-member receipts. That runtime path remains experimental and is not physical-device/release accepted.

The invariant enforced by the v7 delivery path is:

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
- **Implemented and transported membership-log primitive:** `MeshMembershipEvent` uses a canonical, domain-separated P-256 signature tied to group ID, event ID, member ID, public key, counter, type and timestamp. `MeshGroupMembershipStore` persists verified events in an append-only SQLite table, deduplicates exact retries, retains same-counter equivocation, supports bounded idempotent merge, and projects `ACTIVE`, `LEFT`, `INCOMPLETE` or `CONFLICTED` local state. The journal is bounded to 10,000 events per group / 50,000 total.
- **Implemented paged transport primitive (PR #46; CI-verified, physical-device verification pending):** `MeshCrypto.groupId` derives a stable domain-separated SHA-256 group identifier from the derived AES group key (the passphrase itself is never sent). `MeshForegroundService` appends a signed local JOIN on startup and a signed LEAVE on graceful stop; it republishes the current JOIN and requests synchronization when a transport peer connects. `MeshMembershipSyncProtocol` exchanges signed membership events over existing device-signed, group-encrypted v6 ephemeral frames. A bounded handshake advertises a stable per-install store ID; the receiver keeps a durable cursor scoped to (peer identity, remote store ID). Pages carry the source SQLite row cursor for every event, and the receiver advances the durable cursor only after every expected event in the page has been signature-verified and appended idempotently. The responder uses keyset pagination (64 events/page); chunk frames are bounded by the 120-byte application payload limit, include both page and event cursors, and are reassembled with a 10-minute TTL and bounded concurrent state. The foreground service retries lost handshakes and incomplete page requests; process recreation restarts from the last durable cursor. The group tag is 96 bits while the full group ID remains inside each signed event. Future-dated membership events beyond five minutes of clock skew are rejected; sync ordering uses the sender's append-only SQLite row IDs, not peer timestamps.
- **Verification boundary:** PR #46 was merged into `main` as `54765162ad7970de843c1c608268ac3cd5098dc2`; exact-head CI run [#294](https://github.com/esi2ei/meshnet/actions/runs/46164593799) passed Node 22 checks, Android debug APK assembly/signature verification and the focused API 36 instrumentation suite. The full Android suite and physical-device packet-loss/process-death convergence remain unverified. The membership log is now transported through bounded, signed membership-sync pages over the authenticated v6 ephemeral overlay (PR #46); the local projection remains partition-sensitive, not global consensus. The experimental v7 message path uses signed snapshot-bound application frames carried as bounded chunks over the existing v6 overlay. Stale/incomplete roster state blocks v7 sends, but physical-device convergence, OEM behavior and process-death acceptance remain unverified. Membership and outbox SQLite metadata are not encrypted at rest.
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

**Implemented MSG-01a persistence contract and experimental v7 sender integration:** `MeshGroupDeliverySnapshot` is signed by the sender and binds message ID, group ID, sender key, digest of the observed roster, sorted recipient node IDs/public keys and creation time. Snapshot creation accepts only signature-verified membership events, rejects incomplete/conflicted counter histories, validates every recipient key-to-node-ID binding and excludes the sender from the remote recipient list. `MeshQueueStore.enqueueGroupMessage` atomically persists the original encoded frame, this immutable snapshot and all pending-recipient rows in `meshnet-outbox.db`; `MeshGroupDeliveryLedger` delegates to the same database. A later JOIN cannot alter the stored snapshot. The explicit per-group v7 path in `MeshForegroundService` composes `AndroidGroupDeliveryRuntime` with `SqliteAtomicGroupOutbox` over the same `MeshQueueStore` database; it atomically commits the encoded v7 frame, immutable snapshot and recipient rows. The legacy `MeshRouter` v6 broadcast path remains unchanged and is not interpreted as per-member delivery.

**Implemented local receipt ledger and experimental v7 receipt transport:** `MeshMemberDeliveryReceipt` signs message/group/member/key/snapshot digest/receipt ID/type/time with a domain-separated P-256 signature. The ledger rejects non-recipients, key substitution and wrong snapshot digests; stores receipt evidence append-only; treats exact retries idempotently; preserves receipt-ID equivocation as an error; and advances per-member state monotonically from ACCEPTED to DELIVERED to READ. Completion is true only when every stored snapshot recipient has DELIVERED or READ. Storage is bounded (6,000 snapshots, 250,000 recipient rows and 250,000 receipt events) and applies backpressure instead of evicting records.

The experimental v7 source/runtime path is connected through `AndroidGroupDeliveryRuntime` and the explicit per-group opt-in in `MeshForegroundService`. A v7 send requires a complete, conflict-free local membership projection and fresh signed v7 capability readiness for every recorded ACTIVE recipient; the service refuses implicit v6 downgrade once v7 is selected. `SqliteAtomicGroupOutbox` commits the signed v7 frame, immutable recipient snapshot and recipient rows in one transaction. Incoming v7 chunks are accepted only with local opt-in, an authenticated ACTIVE sender with a fresh signed capability, and a complete local membership projection. The receiver commits the message/replay state and persists a signed per-member receipt; the sender verifies receipts against the immutable snapshot and advances member progress monotonically. V7 application frames are transported as bounded chunks over the existing authenticated v6 ephemeral overlay; this does not replace the outer v6 mesh transport. **The integration is experimental, not release-approved.** Physical-device convergence, packet loss, process-death and OEM lifecycle remain unverified. Membership/outbox SQLite metadata are not encrypted at rest, and the observed roster is not globally authoritative. The v7 payload still uses the shared group AES-GCM key; it is not per-device ratcheted E2EE. The local transaction remains atomic; do not add a parallel delivery database.

The signed v7 application frame binds the immutable snapshot digest and recipient set. It is transported as bounded chunks over the existing authenticated v6 ephemeral overlay; outer v6 routing may change, but relays cannot alter the signed application frame or snapshot. The legacy v6 `MeshFrame` schema is not reinterpreted as a v7 group receipt.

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
1. the signed v7 application frame binds its immutable recipient-snapshot digest; capability leases and downgrade policy are implemented in source. The outer mesh carrier remains the authenticated v6 ephemeral overlay, so cross-version physical interoperability and packet-loss acceptance remain open;
2. JOIN/LEAVE event verification, local durable log, automatic local JOIN and bounded paged crash-resumable peer reconciliation are implemented and focused-CI verified in PR #46; physical-device convergence, stale-roster signaling and lifecycle UX remain required;
3. local roster projection and stale/conflicted send rejection are implemented; global convergence across partitions is not guaranteed, and complete user-facing stale-roster/lifecycle acceptance remains open;
4. local immutable snapshots and per-member receipt events/recipient rows are transactionally persisted with the original v7 application frame through the single Outbox transaction owner (MSG-01a complete), and the experimental sender/receiver path is connected in `AndroidGroupDeliveryRuntime`; physical multi-device and release/security acceptance remain required;
5. sender and receiver adversarial instrumentation tests pass on the exact implementation head, including forged signatures, key substitution, non-recipients, duplicate/equivocating receipts, partial delivery and restart recovery;
6. physical multi-device offline/reconnect tests pass;
7. UI clearly distinguishes delivered, partially delivered, offline, expired and cancelled states.

Until all gates pass, retain fail-closed generic broadcast-ACK behavior for legacy v6. Only the opt-in v7 path may advance a message through authenticated per-member receipts bound to its immutable snapshot; a JOIN/LEAVE membership event by itself is never a delivery receipt.


## 9. MSG-01 implementation preflight — 2026-11-29

A source-level preflight was first completed before MSG-01a. The following notes preserve the pre-integration call/persistence analysis and its rationale. They are historical; **§11 supersedes all statements below about the absence of production v7 integration**.

### Observed call and persistence boundaries

- `MeshForegroundService.onCreate()` creates `MeshQueueStore`, which owns `meshnet-outbox.db`. Mesh startup separately creates `MeshGroupMembershipStore`, which owns `meshnet-group-membership.db`.
- `MeshGroupDeliveryLedger` is a facade over `MeshQueueStore` and does not own a third database. The outbox frame, snapshot, recipient rows and receipt evidence use `meshnet-outbox.db`. At this pre-integration snapshot, the foreground-service/router production send/receipt path did not construct/use this facade or invoke `enqueueGroupMessage`; the active experimental v7 path is described in §11.
- `MeshRouter.sendMessageInternal()` creates a protocol-v6 `MeshFrame` and submits its encoded bytes through the outbox callback. A broadcast has no destination and carries no immutable recipient snapshot or snapshot digest.
- `MeshRouter.receive()` accepts an ACK only after `validateAcknowledgement` succeeds. The service wires that check to `MeshQueueStore.receiptMatches()`; this validates a stored directed destination only. A broadcast without a directed target therefore remains fail-closed. The router then calls the outbox acknowledgement callback only for a validated receipt.
- The durable store now independently enforces the same boundary: `recordDestination()` writes inside a transaction, refuses to tag an existing group snapshot or broadcast frame, and does not overwrite a conflicting destination marker; `receiptMatches()` treats the queued frame and snapshot as authoritative over any stale `directed_targets` row; and `acknowledge(messageId, receiptOrigin)` receives the authenticated ACK frame origin from `MeshRouter` and rechecks that it exactly equals the queued frame destination (or the durable destination marker for direct transport without a queued frame). It also refuses group snapshots and conflicting markers. This is defense in depth against stale/corrupt target metadata or an incorrectly permissive caller. It does not activate v7 group receipts.
- `MeshGroupDeliverySnapshot.verify()` rejects timestamps more than five minutes in the future. `MeshGroupDeliveryLedger.recordReceipt()` also compares the signed receipt timestamp with the persisted snapshot creation time and rejects receipts that predate that snapshot. Signatures alone do not excuse an impossible chronology; this remains local ledger hardening, not proof of actual human/device display.
- `MeshFrame.PROTOCOL_VERSION` is 6. Its encoded envelope and AAD do not bind a group snapshot, roster checkpoint or per-member receipt. Do not retrofit these fields into v6 or silently reinterpret a v6 ACK as a group receipt.
- The v7 persistence interfaces existed before sender/receiver composition was connected; the current Android composition and call path are described in §11.
- The membership store exposes a locally observed roster and deliberately retains incomplete/conflicted states. It is not global consensus; a sender can promise delivery only to its recorded local snapshot.

### Confirmed blockers and decisions

1. **Pre-integration finding (historical):** the local delivery ledger must not be treated as active group delivery until the service integration is present and the acceptance gates in §11 pass. Current source wiring is experimental, not release acceptance.
2. **MSG-01a resolved the persistence boundary.** The current source has one Outbox SQLiteOpenHelper transaction owner for frame + immutable snapshot + recipient rows + receipt evidence. Initialize the unified schema on first run and keep forward SQLite schema upgrades for future releases. This project has no previously shipped app database contract, so do not invent a legacy `meshnet-group-delivery.db` copy/migration path or add a parallel Room database.
3. **Protocol negotiation is implemented in the experimental source path.** Signed capability leases and a protocol-floor downgrade policy gate v7 sends, while v6 remains the outer mesh transport. Cross-version physical interoperability, stale-capability recovery and adversarial downgrade testing remain release gates.
4. **Queue pressure remains a user-data risk.** The legacy outbox has a 6,000-row bound; the live v7 sender-specific outbox has separate limits (2,000 messages, 512 recipients per snapshot and 100,000 aggregate recipient rows). It rejects new messages at capacity rather than evicting unresolved evidence. Only COMPLETE/CANCELLED evidence is eligible for the documented 90-day cleanup; EXPIRED/QUARANTINED evidence remains retained. Never add timeout-based success or silently discard offline recipients.
5. **The UI exposes persisted v7 progress but is not a complete release-grade delivery inbox.** It shows delivery labels, delivered/read counts and per-recipient receipts, and explicitly treats missing receipts as unconfirmed rather than offline. A complete stale-roster, process-recovery, partial-delivery and offline-recipient UX remains a release gate.
6. **At-rest protection remains unresolved.** The membership and delivery databases are not encrypted at rest. Define key binding, recovery, export and migration behavior before treating the new evidence as durable security-grade state.

### Safe next implementation order

- **MSG-01a — persistence contract: implemented in source.** `MeshQueueStore` is the sole transaction owner; first-run schema creates the delivery tables; `enqueueGroupMessage` persists message + immutable snapshot + recipient rows atomically. Instrumentation source covers first-run schema, injected rollback and restart recovery. No legacy released-app database migration is applicable; keep normal forward schema upgrades. Existing v6 sends remain unchanged. Exact Android instrumentation/build validation is still required.
- **SEC-01 / MSG-01b — security and protocol contract:** review [SECURITY_THREAT_MODEL.md](SECURITY_THREAT_MODEL.md) with the security owner, then review/finalize the proposal in [PROTOCOL_V7_DESIGN.md](PROTOCOL_V7_DESIGN.md). Both linked documents are drafts, not an approved threat model or a release-approved cryptographic protocol. Specify v7 frame binding, capability negotiation, downgrade rejection, replay/idempotency and v6 interoperability vectors before changing the frame codec.
- **MSG-01c — sender path:** current source uses the existing `AndroidGroupDeliveryRuntime` composition and v7 outbox with a verified, complete, non-conflicted local roster; continue proving the transaction and failure behavior on Android rather than adding a second persistence path.
- **MSG-01d — receiver and receipt path:** source path verifies sender/frame/snapshot and recipient key, commits message and replay state before a signed per-member receipt, and verifies receipts at sender. Continue adversarial Android and multi-device validation; a single receipt must never retire a multi-recipient message.
- **MSG-01e — lifecycle/UI:** add crash/restart, offline/late-join/leave, partial-delivery, cancellation/expiry and queue-pressure tests; only retire a broadcast when every original snapshot recipient reaches an explicitly allowed terminal state.

**MSG-01a implementation update — 2026-11-29:** `MeshQueueStore` now owns delivery snapshot, recipient and receipt tables alongside the outbox. `MeshGroupDeliveryLedger` delegates to that same SQLiteOpenHelper, and `enqueueGroupMessage` writes the frame, signed immutable snapshot and recipient rows in one transaction. An injected recipient-insert failure test verifies complete rollback; first-run schema and process-restart persistence tests cover initialization and recovery. Since Meshnet has no prior shipped release, the unnecessary legacy `meshnet-group-delivery.db` copy path was removed; there is no legacy delivery database contract to migrate. Existing v6 send/ACK behavior is unchanged and fail-closed. Exact-head Android CI remains required before treating the slice as verified.


## 10. Historical v10 capability preview integration — 2026-11-29 (superseded by §11)

The active service now configures the roadmap runtime against the existing authenticated v6 ephemeral overlay. It broadcasts signed capability-preview envelopes in bounded `~V7C1` chunks and accepts a peer preview only when the outer origin is an ACTIVE member in the local signed membership replica, the inner P-256 signature verifies, the group and roster key match, and the lease is within its bounded validity window. Capability leases are persisted with an issue-time watermark; older signed previews cannot overwrite newer leases.

This preview intentionally advertises **v6 only** plus a `group-delivery-v7-preview-disabled` marker. It is not mutual v7 negotiation and cannot authorize v7 sends. The service passes `allowDataTransfers=false` when processing chunks, so `GROUP_PACKET` and `RECEIPT` kinds are consumed/dropped and never fall through into user chat. The current MainActivity composer still uses legacy v6. No production reliable group send or v7 receipt is active.

## 10a. Historical v12 sender-side evidence and cancellation projection (superseded by §11)

The active Android service exposes a read-result object for group delivery diagnostics. `available=false` is distinct from an empty history, so a SQLite read failure is not displayed as "no deliveries". When available, the dashboard shows the immutable snapshot's recipient set and highest verified receipt committed in the Outbox SQLite database. Missing receipts remain unconfirmed; they do not prove a member is offline.

A local user may cancel only an OPEN record with zero dispatch attempts and a future expiry. The SQL predicate includes `attempts = 0`; the dispatcher records an attempt before sending. Once a dispatch is claimed, cancellation is rejected rather than promising to recall already-sent chunks. This does not activate the v7 application-data transport.


## 11. Current v23 runtime integration status — 2026-11-29

This section supersedes earlier §9 statements that the production service did not invoke the group-delivery runtime; those statements describe the earlier pre-integration snapshot.

- `MeshForegroundService.sendMessage()` keeps v6 as the default. When the user explicitly enables experimental v7 for the group, it obtains the current local membership projection and calls `AndroidGroupDeliveryRuntime.sendGroupMessage()` with recipient key fingerprints, required features, plaintext bytes and bounded expiry. Missing storage, stale/conflicted membership or incomplete/fresh capability readiness fails closed; the service does not silently downgrade an opted-in v7 send to v6.
- Incoming v7 transport chunks are accepted only when local group opt-in is enabled, the authenticated outer sender is ACTIVE and its signed capability is fresh/ready, and the local membership projection is complete. `allowDataTransfers` remains false otherwise. Existing v6 chat remains the default path.
- The global bridge now dispatches a decoded frame to `MeshRouter.receive()` before storing the global replay marker. If marker persistence fails after a successful dispatch, the E2EE inbox event is left pending; router durable dedup permits safe retry. An already-seen event is only ACKed, and a permanent frame rejection is ACKed without being added to the relay replay cache.
- Focused pure-JVM regression coverage for the bridge ordering/retry gate and DNS wire validation passed 8/8. This does not replace Android SQLite/Keystore Instrumentation, native/JNI build, two-phone delivery, process death or external protocol/security review. The group runtime remains experimental and must not be marked generally released.

## 12. v7 evidence retention and capacity (PR #61, 2026-11-30)

The live sender uses `SqliteAtomicGroupOutbox` in `meshnet-outbox.db`. It allows up to 2,000 message rows, at most 512 recipients per immutable snapshot and 100,000 aggregate recipient rows. Service-created v7 messages expire after seven days; retry dispatch uses a 30-second delay. Reaching capacity rejects new messages rather than deleting unresolved evidence.

Automatic 90-day cleanup now applies only to `COMPLETE` records (all snapshot members have DELIVERED/READ) and `CANCELLED` records. Cancellation itself is possible only before a dispatch attempt. `EXPIRED` and `QUARANTINED` rows, recipient snapshots and receipt events are not automatically pruned. There is no user-facing encrypted evidence export/import or restore workflow yet; unresolved evidence may therefore exhaust capacity and remain until explicit whole-store action. This is safer than silently erasing partial delivery, but it is not a complete retention/recovery product.

The old v6 `delivery_*` tables and `MeshGroupDeliveryLedger` have separate 6,000/250,000/250,000 limits and tests; they are not the live v7 foreground-service sender. Avoid introducing a second storage authority.
