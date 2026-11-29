# MeshNet roadmap execution report — offline source pass

Date: 2026-11-29
Input: `meshnet-main-offline-next.zip`
Mode: local/offline only; no GitHub, network fetch, push or merge.

## Completed in this pass

- Reconciled `docs/PRODUCT_COMPLETION_PLAN.md` with the source: MSG-01a unified SQLite persistence is already implemented, while protocol-v7 and runtime router/service integration remain open.
- Reconciled `docs/DEVELOPMENT_ROADMAP.md` to distinguish the completed MSG-01a storage slice from the still-unimplemented MSG-01c/01d production send/receipt path.
- Corrected misleading router status text: a generic v6 group broadcast no longer claims to be waiting for a group receipt, and a destination-bound directed ACK is no longer labelled a group receipt.
- Added Android instrumentation test source for 1500-byte IPv4 MTU reassembly, malformed IPv4 length/version/IHL, partial fragment transport failure, and empty/oversized fragments.
- Updated the existing router receipt test assertion to require the accurate directed-receipt wording.

## Verification actually performed

- `tools/verify_source_bundle.py`: PASS for required source structure, JSON and XML.
- `bash -n` on all `mobile/scripts/*.sh`: PASS.
- `python3 -m py_compile tools/verify_source_bundle.py`: PASS.
- Offline npm lockfile generation: NOT AVAILABLE; npm reports `ENOTCACHED` for `@tailwindcss/vite`. No fake lockfile was retained.

## Not run / unavailable in this environment

- Full Android Gradle/Kotlin project compile and instrumentation: not run; Gradle executable, wrapper scripts/JAR, Android SDK and Gradle dependency cache are absent. A focused one-file Kotlin compile for `MeshIpPacketRouter.kt` with a temporary Android Base64 shim was run later; see the NET-02/NET-04 continuation below.
- Web typecheck/build: not run; no `package-lock.json` or `node_modules`, and the npm cache lacks required package metadata.
- Solana/Anchor build/tests: not run; no `Cargo.lock`, Rust/Anchor toolchain or Cargo registry cache.
- Physical-device validation: not run; no Android phones/radios are attached.
- Independent cryptographic and smart-contract audits, production keystore, legal/store review and release approval: external gates, not satisfiable by offline source edits.

## Roadmap items still open

- **MSG-01:** protocol-v7 frame format/negotiation/downgrade policy; production sender snapshot binding; receiver persistence-before-receipt; signed per-member receipt transport and verification; UI delivery states; adversarial cross-layer and 3+ device tests. Keep v6 behavior and broadcast retirement fail-closed.
- **SEC-01:** authenticated owner/admin onboarding and revocation; audited session protocol; per-device ratchets/forward secrecy; secure group-key distribution/rotation; encrypted-at-rest stores and recovery; independent cryptographic review.
- **NET-01/02/03/04:** address-allocation authority/recovery; private DNS/captive portal/TCP fallback decisions; VPN lifecycle and OEM behavior; packet retry/backpressure and route/fragment stress testing; physical throughput/latency/battery measurements.
- **DATA-01:** private unicast authorization, reliable revoke/unpublish, encrypted metadata and corruption/restore/quota testing. Current published files are group-visible.
- **UX-01:** full control-by-control accessibility/loading/error/permission audit and first-run user testing. Existing wallet, voucher, Internet and group-file disclosure copy remains prototype-scoped.
- **PAY-01:** Devnet wallet restore/deauthorization/confirmation validation; escrow build/deploy/program-ID/admin/mint verification; independent audit and legal review. No real funds or production settlement.
- **REL-01/QA-01:** authentic reproducible dependency locks/caches and CI pinning/review; external production signing material, signed AAB, licensing choice by owner, privacy/store/support material and repository governance.
- **HW-01:** BLE/Wi-Fi/VPN/file/voice/OEM lifecycle and performance tests on a documented 2–3+ physical-device matrix.
- **IOS-01:** intentionally deferred / not implemented.

## Safety boundary

This pass does not claim the entire roadmap is complete. It records source changes and the exact local checks that ran. No build, test, device, audit, deployment or release gate is marked complete without evidence. The project remains pre-release; no legacy released-app database migration is introduced.


## DATA-01 continuation — origin-bound catalogue revocation (2026-11-29)

- Added `~L1R` revocation handling to the existing offline-library message path. Receivers only remove an advertisement when the revocation's authenticated origin equals the provider recorded for that content ID.
- Local removal now attempts to enqueue a revocation and emits a truthful status depending on whether the router accepted it. UI wording distinguishes removal of the local copy from remote erasure.
- Added instrumentation test source for rejecting revocations from non-owners and accepting the provider's revocation.
- Scope boundary: peers that are offline may retain stale advertisements until the seven-day TTL; content already downloaded by another peer is not erased; no durable revoke acknowledgement/retry or private unicast ACL is implemented.
- Static checks only are claimed until Android instrumentation is run with a configured SDK/emulator.


## NET-01 continuation — canonical overlay address parsing (2026-11-29)

- Tightened `MeshIpAddress.parse` to accept only canonical dotted-decimal IPv4 octets. Signs, whitespace, empty octets, leading-zero aliases and values outside 0..255 are rejected.
- Added instrumentation regression coverage for canonical and non-canonical forms.
- This reduces textual ambiguity at parser boundaries; it does **not** solve hash-derived address collisions, introduce an allocation authority, or close partition-merge behavior.
- Static source checks passed. Android/Kotlin compilation and instrumentation remain unavailable because the archive has no Gradle wrapper executable/JAR, Gradle distribution/cache or Android SDK.


## NET-02 / NET-04 continuation — bounded VPN packet retry (2026-11-29)

- Added a bounded in-memory pending-packet queue (32 packets), ACK frames, receiver-side duplicate suppression, a maximum of four total dispatch attempts (initial plus three retries), and a 15-second pending age limit.
- Added an explicit service ticker; outstanding packet state is discarded with a user-visible status when the overlay stops and is not durable across process death.
- Capped retry processing to one packet per ticker invocation to avoid a full 32-packet retry burst on the service handler thread.
- Added instrumentation test source for missing-fragment recovery, ACK handling, duplicate suppression, retry expiry, and queue capacity.
- Verification actually run: compiled `MeshIpPacketRouter.kt` with `kotlinc` against a temporary Android `Base64` API shim, then executed a local two-router harness. Packet-loss recovery, ACK clearing, duplicate-delivery suppression and bounded retry expiry all passed. This is a focused logic check, not an Android build or emulator run.

## DATA-01 continuation — directed requested-file transfer (2026-11-29)

- Requested offline-library responses now use the authenticated requester's node ID as a directed destination rather than a group broadcast.
- `MeshFileTransfer.sendTo` routes manifests, chunks and cancellation to one specified node; directed checkpoints are accepted only from that expected peer. The receiver binds incoming transfer and cancellation state to the authenticated sender identity.
- Added instrumentation test source that injects a checkpoint from an attacker identity and verifies the transfer only advances after the expected recipient identity is supplied.
- Scope boundary: directed routing is not end-to-end confidentiality or a complete user-consent/private-file ACL. Existing group-published library listings remain group-visible; downloaded files cannot be remotely erased. Android instrumentation has not run here.

## Structure and verification update

- Added `PROJECT_STRUCTURE.md` documenting module ownership and build boundaries. Kept Android, dashboard and Solana code in their native module layouts.
- Added Python cache artifacts to `.gitignore` and removed generated `__pycache__` content from the deliverable archive.
- Re-ran `tools/verify_source_bundle.py`, shell syntax checks and Python bytecode compilation: PASS. The bytecode output is excluded from the archive.
- Still not run: full Kotlin/Android build, instrumentation tests, Vite typecheck/build, Anchor build/tests, device tests, independent audits, signed release and store/legal gates.

## Source ZIP roadmap audit and organization — 2026-11-29

The exact source archive was audited offline and reorganized. See `ROADMAP_AUDIT.md` for evidence-based progress and corrected source status, `ROADMAP_BACKLOG.md` for the dependency-ordered remaining work, and `ROADMAP_WORKSTREAM_STATUS.csv` for the checklist counts. At this audit checkpoint, the product acceptance checklist was 12/48 (25.0%) and the separate detailed development checklist was 32/78 (41.0%); later aggregate updates are recorded in the latest addendum below and are not an equivalent denominator. The nested `roadmap-scaffold.zip` retains all 151 intentionally empty task/evidence templates and now includes a path-by-path status register. No source code was added to those empty templates.


## Membership synchronization isolation and local credential cleanup — 2026-11-29

- Found an untracked cross-group state bug: the persistent anti-entropy cursor key omitted `groupId`, although one database stores membership logs for multiple groups. A cursor from one group could suppress rows from another group when the same peer and remote store identity are reused.
- Migrated `MeshGroupMembershipStore` from schema v2 to v3. Active cursors now key on `(group_id, peer_id, remote_store_id)` and monotonic advancement is isolated per group.
- Preserved v2 cursor rows in `membership_sync_cursors_quarantine` with an explicit reason. Because their old schema did not store `group_id`, they are not copied into any active group cursor; a safe full sync restarts at zero.
- Added `clearGroup` and `clearAll` operations. Group change removes only the old group's event log and active cursors, discards unscoped legacy cursor quarantine, and rotates the global store ID to prevent stale remote rowid cursors; explicit forget clears every membership event/cursor/quarantine and rotates the local store ID.
- Wired these operations into `MeshForegroundService` group-switch and forget-credentials actions. Credential, queue and membership cleanup are attempted independently during explicit forget. A group switch now aborts before saving the new credential if previous-group membership cleanup fails.
- Added Android instrumentation test source for group cursor isolation, v2 cursor quarantine, per-group cleanup, full cleanup and store-ID rotation.

### Verification scope for this pass

- API call-site audit: all membership cursor reads/writes now include `groupId`.
- Source-bundle, XML/JSON and shell syntax checks are rerun before packaging.
- Full Android Gradle build and instrumentation tests remain unavailable: no Gradle executable/wrapper JAR, Android SDK 37 or Gradle dependency cache exists locally. The changed membership store/protocol plus their test sources passed a focused `kotlinc 1.9.0` compile against temporary Android/JSON/JUnit API-shape stubs; this is syntax/type-shape validation only, not an Android build or test execution.
- A Python `sqlite3` simulation of the v2-to-v3 cursor quarantine, per-group cursor separation and store-ID rotation passed. This checks the migration SQL semantics but is not an on-device SQLite instrumentation run.
- Web package-lock generation was probed in strict offline mode and failed with `ENOTCACHED`; no fake lockfile was created. Rust/Anchor toolchain and Cargo cache are also absent.
- No network access, GitHub changes, branch operations, push or merge occurred.


## NET-04 packet-boundary and fragment regression source — 2026-11-29

- Added a deterministic instrumentation case for DNS/UDP datagrams whose declared UDP length exceeds the available bytes, is shorter than the UDP header, or whose packet truncates the UDP header entirely. The router must not forward malformed DNS payloads or deliver them to the local TUN stack.
- Reconciled existing regression coverage for 1-byte/MTU-1/MTU/oversized packets, malformed IPv4 headers, checksum rejection, duplicate fragments, conflicting duplicates, incomplete assembly expiry, ACK/retry, and empty/oversized fragment handling.
- Split the roadmap items honestly: regression test source for the boundary and fragment cases is present; Android execution and sender-flood/assembly-exhaustion abuse tests remain open.
- At that earlier NET-04 checkpoint, the detailed checklist was 32/78 (41.0%); product acceptance remained 12/48 (25.0%). This source-level test coverage did not mean NET-04 had passed Android instrumentation or physical-device validation.


## DATA-01 persistent offline-library revocation replay — 2026-11-29

- Added a random 128-bit publication revision to offline-library items and persisted it in `catalog.json`.
- Local removal writes a provider/content/revision tombstone before deleting the blob. A later republish uses a new revision; a delayed revocation for the old revision cannot remove it.
- Persisted tombstones survive process recreation, are replayed in batches of up to 16 on mesh/peer reconnect, and are bounded to 512 total / 128 per origin for eight days. Remote catalogue entries expire after seven days.
- Added v2 versioned advertisement/revocation controls over the authenticated ephemeral channel. Existing v1 broadcast frames remain as a backward-compatibility fallback; older clients ignore unknown ephemeral controls.
- Remote tombstones persist and prevent stale legacy or same-generation v2 advertisements from recreating revoked catalogue entries.
- Added instrumentation test source for restart persistence, stale legacy suppression, new-generation acceptance and delayed-old-revocation safety.
- No per-peer ACK ledger was added, and downloaded copies are not remotely deleted. This is bounded eventual catalogue revocation, not proof that every recipient applied it.


## DATA-01 group catalogue isolation — 2026-11-29

- Changed `MeshOfflineLibrary` to store each group's catalogue, blobs, remote items and revocations under a namespace derived from the SHA-256 hash of the active group ID.
- `MeshForegroundService` derives the active group ID from the saved group credential and lazily replaces its cached library instance when credentials change. Group A content is not re-announced into group B.
- Added instrumentation source verifying that one group's files and revocation tombstones are invisible to another group's catalogue. No automatic migration from an unscoped pre-release catalogue is performed.
- At that earlier DATA-01 checkpoint, the detailed development checklist was 32/78 (41.0%); product acceptance remained 12/48 (25.0%). Encryption-at-rest and secure deletion remained open.


## Follow-up correction — DATA-01 group isolation and input rejection (2026-11-29)

The v3 snapshot's claimed group isolation was not actually connected: `namespaceFor(groupId)` existed but the library root remained unscoped and the service did not pass a group ID. Corrected the constructor to require the derived group ID, hash it into the directory name, and wire the service to the saved/unlocked credential. Explicit credential forgetting removes all group namespaces. Added source tests for two-group isolation and all-namespace cleanup. Also corrected stale-advertisement handling so expired but structurally valid entries return `false`, consistent with the instrumentation test, while malformed/future entries are rejected.

## Focused compile and harness for DATA-01 follow-up (2026-11-29)

`MeshOfflineLibrary.kt` and its instrumentation test source were syntax/type-shape compiled using the installed Kotlin 1.9.0 compiler with temporary AndroidX/JUnit/Android/JSON API stubs. A focused runtime harness against the compiled library passed hashed group-directory isolation, no raw group ID in path, stale advertisement rejection, far-future timestamp rejection and cleanup of all group namespaces. The stubs are not Android implementations and do not execute actual `AtomicFile`/`ContentResolver` or the JUnit test suite. The service lifecycle wiring is verified by source assertions only. Full Gradle/Android instrumentation remains blocked by absent wrapper scripts/JAR/distribution, SDK Platform 37 and dependency cache.


The failure-injection harness was expanded to cover download promotion as well as publish and pending state. It passed restoration of the pre-commit remote/pending entry and removal of the newly copied but unindexed blob after an injected catalogue write failure. This is a local Kotlin harness against API stubs, not Android `AtomicFile` instrumentation.


## MSG-01 defensive ACK-retirement hardening — 2026-11-29

A targeted source review found that a stale `directed_targets` record was checked before the queued frame was decoded in `receiptMatches()`, and the generic `acknowledge()` storage method did not independently verify that the queued MESSAGE was directed. The router normally supplies a strict validator, but the persistence owner must not depend solely on caller correctness.

Changes in this pass:
- `recordDestination()` performs its cleanup and write in one SQLite transaction, refuses to associate a group snapshot or queued broadcast with a directed target, and refuses to overwrite a conflicting target marker; a queued directed frame must match the requested destination exactly.
- `receiptMatches()` rejects group snapshots and uses the durable frame as authoritative while it exists. A stale/conflicting target row cannot authorize a broadcast ACK. Target-only recovery remains for messages already absent from the outbox.
- `acknowledge()` checks snapshot presence, decoded frame ID/kind and non-null destination, and rejects a conflicting destination marker inside the same SQLite transaction as deletion.
- Added instrumentation test source for stale-target injection against broadcasts and group snapshots, and regression coverage for exact-destination directed ACK compatibility.
- Extended `tools/verify_source_bundle.py` with source invariants for the storage guard and required regression-test names.

Verification: `kotlinc` compiled the changed `MeshQueueStore.kt` and `MeshQueueStoreTest.kt` against temporary Android/SQLite/JUnit API-shape stubs (syntax/type-shape only). `tools/verify_source_bundle.py`, shell syntax checks, JSON/XML parsing and source-level invariant checks passed. The Python SQLite package validation below checks only schema/decision semantics and is not an Android instrumentation run. No Android Gradle build, Android SQLite instrumentation, Vite build, Solana build or physical-device test was run.

Status impact: product acceptance remains 12/48 (25.0%). The detailed engineering checklist adds one narrowly scoped implemented item and is now 33/79 (41.8%). Protocol v7, runtime sender/receiver integration, per-member receipt transport, cryptographic session security and device tests are still open.


## MSG-01 signed receipt chronology — 2026-11-29

The delivery ledger previously verified member receipt signatures and snapshot identity but did not check that the receipt's signed timestamp was at or after the immutable message snapshot creation time. A validly signed yet chronologically impossible receipt could therefore advance progress. This pass now rejects that condition; snapshot verification also applies the existing five-minute future-clock-skew policy.

- Snapshot `createdAt` later than current time + five minutes is invalid.
- `recordReceipt()` reads `group_id`, `snapshot_digest` and `created_at` in one snapshot lookup and rejects `receipt.createdAt < snapshot.createdAt` before append/update.
- Added regression source using a valid member signature with a timestamp one millisecond before the snapshot; it must not insert a receipt or change progress.
- Kotlin type/syntax compilation passed for the changed queue store, delivery ledger and focused queue/ledger tests against temporary Android/SQLite/JSON/JUnit API stubs. The compile validates signatures and types only; it is not the Android test runner.
- Product acceptance remains 12/48 (25.0%). The detailed engineering checklist is 34/80 (42.5%) after adding two narrowly-scoped source-hardening items. Full Android instrumentation, protocol-v7 runtime integration and device validation remain open.

## Consolidated v6 archive verification — 2026-11-29

- Re-counted the outer project at 118 files and the nested roadmap at 157 entries: 151 zero-byte placeholders, six populated index/register files and exactly 151 status-register rows. No placeholder was moved into an Android compile source tree or populated with implementation code.
- `tools/verify_source_bundle.py`, `bash -n mobile/scripts/*.sh`, `python3 -m py_compile tools/verify_source_bundle.py`, and JSON/XML parsing passed.
- Focused Kotlin type-shape compilation passed for the queue store + queue test and the queue store + group delivery ledger + ledger test using temporary API-shaped stubs. The stubs only support compiler checks and are not Android implementations.
- A local Python SQLite decision model passed the targeted cases for stale broadcast target markers, signed group snapshot blocking, exact directed unicast, conflicting destination markers and receipt timestamp ordering.
- `verify-offline-bundle.sh` reports 8 missing items and 2 notices; no Gradle/Android, Vite or Solana build/test was run.
- Current engineering checklist: 34/80 (42.5%); product acceptance: 12/48 (25.0%). The v6 archive is a source/code-hardening continuation, not a release-complete build.


## MSG-01B protocol v7 design draft — 2026-11-29

Added `docs/PROTOCOL_V7_DESIGN.md`, a design proposal grounded in the current `MeshFrame` v6 parser/AAD/signature implementation, shared-key `MeshCrypto`, signed group snapshot/receipt primitives and existing router ephemeral-unicast path. The proposal specifies a v6-compatible capability negotiation channel, 24-hour proposed capability lease, no implicit downgrade, strict v7 frame/version parsing, length-prefixed canonical signature/AAD transcripts, receiver persistence-before-DELIVERED receipt, replay/idempotency/equivocation checks, delivery state transitions and negative test inventory.

The proposal explicitly distinguishes delivery accounting from SEC-01 session encryption: current group-key AES-GCM remains shared-key encryption and does not provide per-device E2E or forward secrecy. It also notes the missing durable received-chat-message store and requires that schema boundary to be decided before the receiver sends a receipt. The document is not a protocol implementation, was not approved or externally reviewed, and does not change the roadmap completion ratios. MSG-01B–G remain open.


## SEC-01 source-derived threat-model draft — 2026-11-29

Added `docs/SECURITY_THREAT_MODEL.md` based on the actual source boundaries for identity, shared-key crypto, router/transport, membership sync, Outbox/delivery ledger, offline library, VPN/overlay, dashboard/native bridge and wallet/escrow prototypes. It records asset/security objectives, trust boundaries, attacker profiles, current controls, gaps, non-negotiable invariants and required evidence. It links the v7 group-delivery design proposal and explicitly states that a working draft is not an approved threat model or an independent review. Owner decisions about trust/onboarding, audited session protocol, private-file semantics and release scope remain open. No roadmap completion ratio is increased for this draft.


## MSG-01 authenticated ACK-origin check at SQLite boundary — 2026-11-29

Strengthened the storage boundary so it does not depend solely on `validateAcknowledgement`. `MeshRouter` now passes both message ID and authenticated `frame.origin` to the acknowledge callback. `MeshQueueStore.acknowledge(messageId, receiptOrigin)` verifies exact destination equality from the durable frame and rejects a conflicting directed-target marker before deleting inside the transaction. For direct transport, where the original frame may not be in Outbox, the persisted intent marker must exactly equal the authenticated receipt origin. Updated all Router test callback lambdas and QueueStore calls; the exact-destination regression now proves a wrong origin leaves the message queued.

Kotlin type/syntax checks passed for MeshRouter + MeshRouterReceiptTest, QueueStore + QueueStoreTest and QueueStore + GroupDeliveryLedger + LedgerTest using temporary API-shaped stubs. This does not execute Android SQLite or JUnit. Product/detailed checklist ratios are unchanged because this is a refinement of the same already-counted hardening item.

## Consolidated v7 archive — ACK-origin integration and design drafts (2026-11-29)

- The ACK callback now has type `(messageId, authenticatedReceiptOrigin) -> Int`; `MeshRouter.receive()` passes the signed ACK frame origin to the storage owner. `MeshQueueStore.acknowledge` checks both frame destination and receipt origin in its SQLite transaction. If no queued frame exists because a direct transport send was used, the stored destination intent must still match the exact origin.
- Added a combined Router/QueueStore instrumentation test source. It deliberately injects an always-true Router validator, sends a signed ACK from the wrong identity and verifies the Outbox row remains; it then sends an ACK from the exact destination and verifies retirement.
- Added a signed receipt chronology negative test and a future-snapshot timestamp negative test.
- Focused Kotlin type-shape compilation passed for the QueueStore, GroupDeliveryLedger, MeshRouter and associated test sources, plus production callback method-reference wiring. All are compiled against temporary API-shaped stubs, not Android platform/runtime libraries.
- Added `docs/PROTOCOL_V7_DESIGN.md` and `docs/SECURITY_THREAT_MODEL.md` as drafts. They make downgrade, replay, persist-before-receipt, group-key/E2E limitations, trust/onboarding, privacy, release and external review requirements explicit. Neither design document closes its workstream.
- Product acceptance remains 12/48 (25.0%) and detailed engineering status remains 34/80 (42.5%).


## 2026-11-29 — v9 source integration pass

- Corrected the AES-GCM construction: the AAD no longer contains ciphertext. The origin signature covers immutable fields and plaintext hash; route/nonce are authenticated by the per-hop GCM AAD so relay re-encryption can preserve the original signature.
- Added `V7GroupFrameFactory`, `V7GroupFrameRelayer`, and `V7GroupFrameDecryptor`; payload encryption still uses the shared v6 group key and is explicitly not E2EE/forward-secret.
- Corrected sender creation order: one immutable signed snapshot is created first, and a frame builder receives that exact snapshot, avoiding a randomized ECDSA digest race.
- Required snapshot and origin verifiers at both the sender enqueue path and SQLite outbox boundary; added snapshot lookup for verifying returning member receipts.
- Added binary frame+snapshot packet codec, strict signed receipt envelope codec, bounded chunker/assembler and a durable transport dispatcher over the existing authenticated ephemeral channel.
- Connected the active-group Android service lifecycle to the roadmap runtime and outer MeshRouter callbacks; protocol chunks are consumed before chat parsing. Added a binder API for callers that already hold a validated membership projection and peer fingerprints.
- Fixed receipt outstanding accounting for NULL receipt rows; added 90-day terminal-only cleanup and a 30-second dispatch backoff.
- New regression scenarios cover frame AAD/signature invariants, relay re-encryption, packet binding, chunk ordering/duplicates/origin isolation/expiry, signed receipt codec, and single-snapshot sender ordering.
- These are source-level integrations. Android Gradle Build, Android Instrumentation, real device tests and capability lease negotiation remain open.


## v10 continuation — 2026-11-29

A signed v6-only capability preview was connected to the active service/router ephemeral path. The current service advertises only version 6 plus a v7-disabled preview marker; it verifies the peer signature, active local membership key, group and outer origin before saving a short-lived lease. Replay-safe lease persistence now uses an issue-time watermark with v1-to-v2 local blob migration. Application v7 group-packet and receipt transfers remain blocked; the production chat composer remains v6.

Local verification: 145 Kotlin roadmap source/test files compiled with temporary Android/SQLite/JUnit API shims; 73 pure-JVM test methods passed. The source verifier passed. Android Gradle/Instrumentation, full platform builds and device testing remain NOT RUN. The nested roadmap archive now contains all populated roadmap work products; no zero-byte placeholder files remain.


## v11 — Capability inventory and user-visible boundary

The Android dashboard now shows capability status for other ACTIVE members based on signed, expiring leases. Expired leases are visible for diagnosis through a separate read-only inspection method; normal authorization lookup remains expiry-filtered. The UI explicitly reports that v7 data transfer is OFF. Targeted Kotlin tests cover V6-only, unknown, expired and future V7-ready leases while asserting that the inventory never enables data transfers. See `OFFLINE_VALIDATION_V11.md`.


## v14 — consolidated roadmap audit, registry repair and harness corrections (2026-11-29)

- Re-reviewed all 151 original roadmap roles and normalized `roadmap-scaffold/STATUS_REGISTER.csv` to one unique, non-empty entry for each actual work product. Added the original 151-slot baseline CSV and verified every original zero-byte path is now populated. Added the previously unregistered SEC-01 threat-model document and corrected NET-03 task status rows. Expanded the verifier to fail on blank fields, duplicate/missing/unregistered paths and byte mismatch with the inner ZIP.
- Rebuilt `ROADMAP_IMPLEMENTATION_STATUS.csv` with one row per registered work product. Refreshed the workspace index, dependency order, status snapshot and current master audit.
- Fixed a duplicate `EncryptedRoadmapBlobPersistence` interface declaration. Fixed `MeshIpPacketRouter` constructor callback order so legacy Kotlin trailing-lambda call sites bind to `deliverPacket`. Extracted pure VPN DNS validation/packet-drop reporting to `MeshVpnDiagnostics.kt` and included it in the local harness/source verifier.
- Added missing compile-shim support for Android URL-safe Base64 and JUnit `Assert.fail`.
- `./tools/run_roadmap_jvm_tests.sh`: **95 passed, 0 failed**. `tools/verify_roadmap_sql.py` and `tools/verify_source_bundle.py`: PASS. Full `tools/run_offline_source_checks.sh` is run after rebuilding the inner roadmap ZIP; its exact result is in `OFFLINE_VALIDATION_V14_RESULTS.txt`.
- Detailed engineering checklist updated to 38/84 (45.2%); product acceptance remains 12/48 (25.0%). No product criterion was reclassified based only on source presence.
- Offline prerequisites still report 8 missing items and 2 notices; npm lint fails because React/Vite/Tailwind/type packages are not installed. Android Gradle/Instrumentation, complete web/Rust builds and physical-device tests remain unexecuted.

No GitHub push, PR update or merge was performed.
