# MeshNet persistence inventory

**Reviewed:** 2026-11-30  
**Code baseline:** `main` at `919a368891e774a5b4d093909bd332d9e846eadb` (2026-11-30; includes PR #57 migration rollback, PR #60 startup/E2EE lifecycle, PR #61 v7 evidence retention, PR #64 durable VPN receiver replay suppression and PR #66 capacity regression coverage).
**Purpose:** record the actual production storage owners, transaction boundaries, encryption properties and recovery limits. This is an inventory, not a claim that DATA-01 is complete.

## Android backup policy

`mobile/app/src/main/AndroidManifest.xml` sets `android:allowBackup="false"`. This disables Android Auto Backup for the app. It does **not** encrypt app-private files or SQLite databases against local device extraction, a compromised device, root access or an authorized forensic image. The E2EE vault separately uses `noBackupFilesDir`.

## Active storage inventory

| Store / owner | Durable content and location | Atomicity / migration | Encryption and recovery status |
|---|---|---|---|
 `databases/meshnet-outbox.db`; protocol frames, received/replay IDs, directed targets, quarantine, v6 group snapshots/recipients/receipt events, v7 group outbox/recipients/receipt events, bridge outbox/replay markers, and opaque roadmap blobs, including the group-scoped VPN outbound retry queue and receiver completed-packet replay ledger (keys `vpn-retry-queue-v1` and `vpn-received-packet-ledger-v1`).
| `MeshGroupMembershipStore` | `databases/meshnet-group-membership.db`; signed JOIN/LEAVE events, member public keys, store identity, scoped sync cursors and cursor quarantine. | SQLiteOpenHelper schema v3. Each append and cursor advance is transactional. Old unscoped cursors are moved to quarantine during migration and sync restarts from cursor zero. This store remains separate from the message/outbox transaction owner. | **Plain SQLite, not SQLCipher-encrypted.** Contents are signed public membership metadata, not private keys, but expose group/member history. Corruption, backup/restore and encrypted migration acceptance remain open. |
| `MeshE2eeStateStore` / `MeshE2eeVault` | `noBackupFilesDir/meshnet-e2ee-vault/*.record`; Olm/Megolm pickles, sessions and group-session state. | One JSON state snapshot per vault record; updates use Android `AtomicFile`, fsync before promotion and backup-file recovery on reads. State cap 7 MiB; vault record cap 8 MiB. | AES-256-GCM with a non-exportable Android Keystore key and record-ID AAD. Missing/invalidated key or authentication failure fails closed; no automatic key replacement. The vault has noBackup storage. Device-loss recovery and cryptographic interoperability still require acceptance. |
| `MeshSecretStore` | `SharedPreferences("meshnet-secrets")`; encrypted group passphrase and IV. | Preference values are committed together. | AES-GCM under a non-exportable Android Keystore key. Missing key/IV fails closed and asks for passphrase re-entry. This does not encrypt unrelated databases. |
| `MeshWalletAuthorizationStore` | `SharedPreferences("meshnet-wallet-auth")`; encrypted MWA token and public address. | Ciphertext and IV are committed together. | AES-GCM with fixed AAD and an Android Keystore key. Missing key fails closed; reconnect is required. |
| `MeshOfflineWalletStore` | Per-wallet `SharedPreferences("meshnet-offline-wallet-v1-$walletId")`; received voucher IDs, display history, outgoing signed vouchers, local budget and spent-today journal. Signing private key is separately held in Android Keystore. | Received voucher, replay ID and display history update in one preference commit. Outgoing voucher and local spend counters update in one commit. Limits are 4,096 received IDs, 1,000 display-history entries and 4,096 outgoing entries. | **Preference journal is not encrypted at rest.** Keystore protects the signing key, not the receipt/history/budget values. This is a local demonstration-unit journal, not a global money ledger or double-spend prevention. |
| `MeshTransferReceiptStore` | `filesDir/meshnet-transfer-receipts.json`; mutually signed accounting receipt chains. | AtomicFile replacement; verifies the complete signed chain from genesis before read/append. Bounded to 2,048 receipts and 2 MiB. | **Plain signed JSON, not encrypted at rest.** The class comment explicitly warns that app-private storage is not equivalent to encryption and must not be treated as protected from device-level extraction. |
| `MeshOfflineLibrary` | `filesDir/meshnet-library/catalog.json` and per-content `.blob` files; local/remote catalog, pending state, revocations and downloaded content. | Catalog replacement uses AtomicFile; content is staged through temporary files. Limits: 10 MiB per item, 100 MiB local storage, 32 local items, 256 remote entries and 8 pending downloads. | **The local catalog and content files are not encrypted by this store.** Private transfer key-wrapping and grant checks protect the sharing protocol; they do not imply at-rest encryption or erase plaintext already copied/exported by a recipient. |

## Transaction and ownership rules

1. Keep `MeshQueueStore` as the single SQLite owner for outbox rows and group delivery evidence. Do not create a parallel group-delivery database.
2. Message + immutable recipient snapshot + recipient rows are one atomic SQLite unit. Membership history/cursors live in their own SQLite store; E2EE session state lives in the encrypted vault; wallet and receipt journals use separate preference/file commits. There is no cross-store transaction spanning those independent owners.
3. A protocol-encrypted message body is not evidence that every SQLite column or every app file is encrypted at rest.
4. `allowBackup=false` is a backup setting, not an encryption control or a recovery plan.

## Retention and capacity boundaries
- **VPN IP overlay retry / replay protection (PR #64):** Sender retry and receiver completion records are encrypted opaque blobs owned by `MeshQueueStore` through `SqliteRoadmapBlobPersistence`; they create no second DB or SQLite schema. Sender limits are 32 pending packets, 1,500 bytes per packet, 15-second maximum age, four attempts and 64-byte fragments. The receiver ledger retains up to 512 `(sourceNodeId, packetId)` markers for 60 seconds, restores them after restart and re-ACKs duplicates only after a committed marker exists. Corrupt/unreadable blobs and failed presence checks fail closed; at capacity it applies backpressure without deleting live markers. This is at-least-once suppression, not exactly-once: a crash between TUN delivery and marker commit can still permit redelivery. PR #66 adds capacity/backpressure regression coverage; its post-merge CI #608/#283 was in progress at this inventory snapshot.

- The active v6 outbox is capped at 6,000 rows. Its 30-day protocol-validity check moves expired frame bytes transactionally into `outbox_quarantine` and removes them from the active dispatch table; original bytes are retained and not replayed.
- The v6 quarantine read limit (50,000 rows per query) is not a storage cap. No age-based or count-based pruning exists for `outbox_quarantine` or `received_ids_quarantine`; records remain until a whole-store clear (such as explicit credential forgetting or group transition).
- **Active foreground-service v7 runtime:** `AndroidGroupDeliveryRuntime` uses `v7_group_outbox`, `v7_group_recipients` and `v7_group_receipt_events` in the same `MeshQueueStore` database. Limits are 2,000 messages, 512 recipients per snapshot and 100,000 total recipient rows. The outbox fails closed at capacity; receipt events do not have a separate numeric cap in this adapter. Retry reads are bounded to 128 records and progress reads to 100.
- **v7 retention after PR #61:** only `COMPLETE` messages (every immutable snapshot recipient has DELIVERED/READ) and `CANCELLED` messages cancelled before dispatch are eligible for automatic deletion after 90 days. `EXPIRED` messages—including partial deliveries—and `QUARANTINED` records, their recipient snapshots and receipt events are retained until an explicit recovery/export policy exists. No user-facing per-message export/restore or capacity-warning workflow is wired.
- **Legacy helper, not current service path:** `MeshGroupDeliveryLedger` and the separate `delivery_snapshots` / `delivery_recipients` / `delivery_receipt_events` tables have limits of 6,000 snapshots, 250,000 recipient rows and 250,000 receipt events. The current `MeshForegroundService` does not instantiate this helper; it uses the v7 runtime tables above. Do not mix these legacy limits with the active v7 service path.
- Retention of unresolved evidence can cause capacity exhaustion. Do not add pruning for partial, expired or quarantined evidence without reviewed authenticated export/restore, owner-visible warnings, terminal handling for departed/revoked members and explicit deletion consent.

## Runtime and lifecycle safeguards added in PR #60 / #61 / #64 / #66

- Fresh inbound v6 frames now persist the replay marker before sending a receipt or relaying. If this durable write fails, the router withholds the receipt and returns a retryable failure. The payload callback is still invoked before the replay marker is committed, so handlers with side effects across other stores must remain idempotent; there is no cross-store transaction.
- E2EE vault removal increments a persisted lifecycle generation and installs a forgotten-state fence before deleting the encrypted AtomicFile record/recovery copies and Android Keystore alias. Stale coordinators fail closed; only an explicit later E2EE opt-in may activate a new generation, and only after vault artifacts are confirmed absent.
- The foreground service defers its outbox, secret, offline-wallet and library store initialization until an explicit mesh-start request has entered foreground. The explicit destructive Forget path initializes stores before cleanup. This changes startup ordering, not the at-rest encryption status of those stores.
- Group credential replacement snapshots membership, commits the new credential before clearing old membership/outbox data, and attempts compensating rollback if a later step fails. Membership and outbox remain separate SQLite owners, so this is not a single cross-database atomic transaction; rollback failure is surfaced and the queue is cleared best-effort to avoid replay under a different key.
- PR #60 exact-head CI provides API 36 emulator instrumentation/source-verifier evidence; PR #61 exact-head CI passed 448 API 36 tests, including 91-day preservation of partial-expired and quarantined v7 evidence plus 90-day deletion for fully delivered history. These results do not prove power-loss behavior on physical devices, recovery after Keystore invalidation, or external multi-device interoperability.

## Current identity-loss guard

- Mainline `MeshDeviceIdentity.loadOrCreate()` checks durable identity metadata, the Android Keystore alias and retained identity-bound records before deciding that an installation is genuinely new.
- A missing or unusable key with prior-use evidence fails closed instead of silently generating a replacement device identity. A pre-created but empty outbox schema does not by itself block first enrollment.
- The durable-record probe opens the outbox read-only and treats unreadable or corrupt existing storage as evidence of prior use; it does not repair or overwrite those bytes.
- Android regression coverage includes initialized-key loss, legacy membership/outbox evidence, corrupt outbox preservation and first enrollment with an empty pre-created database.
- This guard prevents an unannounced identity fork; it is not user-facing identity recovery, secure migration to another device, or global revocation.

## Open DATA-01 work — not closed by this inventory

- Adopt a reviewed SQLCipher-backed strategy for the SQLite stores, with Keystore-wrapped database keys and a crash-safe, data-preserving migration from existing plaintext SQLite/WAL files. Validate counts, integrity, rollback and interrupted promotion before changing production open helpers.
- Define and implement encryption-at-rest for wallet journals, transfer-receipt metadata and downloaded offline-library content, including legacy migration and explicit behavior for revoked content.
- Add instrumented corruption, backup/restore, key-loss, migration, app-upgrade and interrupted-write tests over supported API levels and real devices.
- Define supported recovery/re-enrollment behavior. Do not silently regenerate a device root key when data still exists, and do not promise recovery of non-exportable Keystore keys.
- Retain the downloaded-copy limitation: access revocation cannot erase a plaintext copy that a recipient has already exported or copied outside MeshNet.

PR #64 adds durable receiver-side VPN replay IDs through the existing authenticated-encrypted group blob adapter. The router restores recent IDs at startup, commits the completion marker before ACK, suppresses duplicate fragments after restart, fails closed when storage/presence is unavailable, and applies backpressure at 512 live records. The remaining TUN-write/marker-commit crash window is explicitly at-least-once, not exactly-once. PR #66 adds an instrumentation capacity/backpressure regression; current-main checks #608/#283 were in progress at this inventory snapshot.

PR #64 was squash-merged as `401c21c88b3c55e9623855fffcf90d153bcfc182`. Exact-head CI #601 and post-merge main CI #603 passed **454 Android API 36 instrumentation tests (0 failed, 0 skipped)**, Node 22 typecheck/production build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks; native E2EE #277/#278 passed.

## Validation status and merged work

- Test-only PR [#57](https://github.com/esi2ei/meshnet/pull/57) is merged into `main` as `db5c472decd73fe0dfe6e842010a58a296ae3972`. It adds two fault-injection instrumentation regressions: one for failure between legacy outbox/replay-marker quarantine copies and one for rollback of pre-v3 quarantine DDL/ALTER TABLE changes.
- Exact-head CI run [#559](https://github.com/esi2ei/meshnet/actions/runs/46453337555) completed the full API 36 emulator instrumentation suite (**435 passed, 0 failed, 0 skipped**); Node 22 typecheck/Vite build, offline infrastructure validation, APK signature/checksum and native ABI checks also passed. Native E2EE run [#242](https://github.com/esi2ei/meshnet/actions/runs/46453337607) passed **6 Rust tests** and built both Android ABIs.
- These results are emulator/CI evidence. They do not replace physical-device migration, power-loss, backup/restore or independent security review.

**Acceptance boundary:** this file records current implementation facts and gaps. It does not certify SQLCipher migration, at-rest protection of SQLite metadata, backup/restore recovery, hardware behavior, or independent cryptographic review.
