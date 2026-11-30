# MeshNet persistence inventory

**Reviewed:** 2026-11-30  
**Code baseline:** `main` at `cd7af1ce7088353e1b613b8329796e5efd7b81a6` (PR #54 merged). The inventory describes mainline storage owners and is not evidence that the unmerged Draft PR #55 closes any persistence or encryption acceptance gate.  

**Draft PR #55 startup-recovery note:** The offline-library loader validates catalogue entries and content-addressed blobs before rebuilding its in-memory view. If the best-effort repaired catalogue write fails, verified entries remain available in memory and the failure is logged; this does not prove the repaired index was persisted. Pending offline-wallet chunk restoration similarly tolerates a failed startup rewrite while retaining its validated in-memory state for later retry. Neither change closes the separate encryption-at-rest, backup/restore, key-loss or migration acceptance gates.  
**Purpose:** record the actual production storage owners, transaction boundaries, encryption properties and recovery limits. This is an inventory, not a claim that DATA-01 is complete.

## Android backup policy

`mobile/app/src/main/AndroidManifest.xml` sets `android:allowBackup="false"`. This disables Android Auto Backup for the app. It does **not** encrypt app-private files or SQLite databases against local device extraction, a compromised device, root access or an authorized forensic image. The E2EE vault separately uses `noBackupFilesDir`.

## Active storage inventory

| Store / owner | Durable content and location | Atomicity / migration | Encryption and recovery status |
|---|---|---|---|
| `MeshQueueStore` | `databases/meshnet-outbox.db`; protocol frames, received/replay IDs, directed targets, quarantine, v6 group snapshots/recipients/receipt events, v7 group outbox/recipients/receipt events, bridge outbox/replay markers, and opaque roadmap blobs. | SQLiteOpenHelper schema v14. The group-message path writes the message, immutable signed snapshot and recipient rows under one SQLite transaction. `MeshGroupDeliveryLedger` delegates to this same file; it is not a second database. Legacy incompatible frames/IDs are quarantined during transactional upgrades. | **The SQLite file itself is not SQLCipher-encrypted.** Protocol-encrypted frame payloads and individually encrypted roadmap blobs do not encrypt table metadata, identifiers, recipient snapshots or receipt rows. Quarantine and reopen behavior have instrumentation coverage, but a full encrypted database migration is still open. |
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

## Changes made during this branch

- Legacy identity detection now checks actual durable records in `meshnet-outbox.db` when identity metadata is absent. An empty pre-created schema does not block first enrollment.
- The check opens the file read-only with a non-destructive corruption handler. A missing, unreadable or corrupt existing outbox is treated as evidence of prior use, so a missing Keystore identity is not silently replaced.
- Android regression tests cover legacy signed outbox records with key loss, preservation of corrupt outbox bytes, and a first-run empty outbox schema.

## Open DATA-01 work — not closed by this inventory

- Adopt a reviewed SQLCipher-backed strategy for the SQLite stores, with Keystore-wrapped database keys and a crash-safe, data-preserving migration from existing plaintext SQLite/WAL files. Validate counts, integrity, rollback and interrupted promotion before changing production open helpers.
- Define and implement encryption-at-rest for wallet journals, transfer-receipt metadata and downloaded offline-library content, including legacy migration and explicit behavior for revoked content.
- Add instrumented corruption, backup/restore, key-loss, migration, app-upgrade and interrupted-write tests over supported API levels and real devices.
- Define supported recovery/re-enrollment behavior. Do not silently regenerate a device root key when data still exists, and do not promise recovery of non-exportable Keystore keys.
- Retain the downloaded-copy limitation: access revocation cannot erase a plaintext copy that a recipient has already exported or copied outside MeshNet.

**Acceptance boundary:** this file records current implementation facts and gaps. It does not certify encryption at rest, SQLCipher migration, backup/restore recovery, hardware behavior, or independent security review.
