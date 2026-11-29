# MeshNet roadmap audit — source ZIP snapshot

Audit date: 2026-11-29  
Input: `meshnet-source-with-roadmap-zip.zip` (local archive snapshot)  
Mode: offline source inspection only; no GitHub, web fetch, remote branch inspection, push or merge.

## Executive result

The project is a substantial Android/web/Solana prototype with many source-level capabilities, but it is **not roadmap-complete and not release-ready**. The most important distinction is that some persistence and protocol primitives exist without being connected to the production runtime path. In particular, group-message storage is transactionally correct in the source, but the actual group sender still uses the generic protocol-v6 outbox/ACK route.

**Primary progress measure:** 12 of 48 product acceptance checklist items are marked complete from direct source/document evidence (**25.0%**). This is a checklist ratio, not a weighted product-completeness score, release-readiness score, or claim that the completed items have all passed a local build. The 36 remaining acceptance items are organized in `ROADMAP_BACKLOG.md` and in the nested `roadmap-scaffold.zip`.

A separate detailed engineering checklist in `docs/DEVELOPMENT_ROADMAP.md` records 34 of 80 sub-items complete (**42.5%**). It has a different denominator and includes finer-grained implementation subtasks; it must not be averaged with the product acceptance percentage. Its detailed breakdown is recorded below.

## 1. Progress calculation

### Product acceptance workstreams

Counted from `docs/PRODUCT_COMPLETION_PLAN.md`. Two items were reclassified complete only where the exact source supports them: (a) immutable SHA-pinned GitHub Actions and read-only `contents` workflow permissions, and (b) explicit non-monetary treatment of offline vouchers. All other unchecked items remain open.

| Workstream | Priority | Complete | Open | Total | Checklist progress |
|---|---:|---:|---:|---:|---:|
| SEC-01 — cryptographic device trust/private messaging | P0 | 0 | 6 | 6 | 0% |
| MSG-01 — durable group delivery/outbox | P0 | 3 | 5 | 8 | 37.5% |
| NET-01 — overlay address allocation | P1 | 1 | 3 | 4 | 25% |
| NET-02 — VPN packet reliability | P1 | 4 | 1 | 5 | 80% |
| DATA-01 — at-rest protection/file authorization | P1 | 2 | 5 | 7 | 28.6% |
| QA-01 — reproducible builds/automated verification | P1/P2 | 1 | 4 | 5 | 20% |
| HW-01 — physical-device/performance validation | External | 0 | 4 | 4 | 0% |
| PAY-01 — wallet/escrow safety | External | 1 | 3 | 4 | 25% |
| REL-01 — release/licensing/repository governance | P1 | 0 | 5 | 5 | 0% |
| **Total product acceptance checklist** |  | **12** | **36** | **48** | **25.0%** |

The separate `Execution status` checklist has 3/7 checked. It concerns branch/CI administration rather than delivered product capabilities and is excluded from the 25.0% product ratio. If mechanically included, the combined document checkbox ratio would be 15/55 (27.3%), but that figure is less meaningful and is not reported as product completion.

### Detailed development checklist

The independent detailed checklist in `docs/DEVELOPMENT_ROADMAP.md` has 34/80 sub-items checked (42.5%). The source document breaks down as follows:

| Detail area | Complete / total | Open |
|---|---:|---:|
| NET-01 address lifecycle | 3/5 | 2 |
| NET-02 DNS correctness | 3/5 | 2 |
| NET-03 VPN lifecycle | 0/5 | 5 |
| NET-04 packet plane | 4/8 | 4 |
| SEC-01 device/session security | 10/16 | 6 |
| MSG-01 group ACK/receipt chronology hardening | 2/2 | 0 |
| DATA-01 offline library | 7/9 | 2 |
| UX-01 usability/disclosure | 1/5 | 4 |
| PAY-01 wallet/escrow | 2/6 | 4 |
| REL-01 release engineering | 2/6 | 4 |
| IOS-01 (deferred) | 0/1 | 1 |
| Physical-device evidence | 0/12 | 12 |
| **Total** | **34/80** | **46** |

The 42.5% figure reflects subtask progress in that document, including code primitives and source-level tests; it does not mean 42.5% of the product is production-ready. Physical evidence remains 0/12.

### GitHub issue acceptance (#17–#28)

Based on the issue-traceability matrix in `docs/DEVELOPMENT_ROADMAP.md`: **0 of 12 issues are fully accepted in the snapshot; 8 are partial and 4 are not implemented.** A related primitive or source file does not close an issue.

| Issue | Area | Snapshot status | Main unfinished acceptance |
|---|---|---|---|
| #17 | discovery/multi-hop routing | Partial | authenticated route control plane, abuse/loop convergence tests, hardware relay |
| #18 | device trust/E2E security | Partial | onboarding/revocation, per-device sessions/ratchet, forward secrecy, audit |
| #19 | messaging/groups/multimedia | Partial | protocol v7, runtime snapshot/receipt path, ACLs, physical validation |
| #20 | public governance | Not implemented | eligibility, quotas, voting, manager lifecycle, Sybil resistance |
| #21 | reputation/trust scoring | Not implemented | endorsements, abuse-resistant scoring, appeals, privacy/adversarial tests |
| #22 | distributed storage/search | Partial | private encryption/ACL, authorized search, durable recovery/revocation |
| #23 | metering/Internet sharing | Not implemented | explicit offers/consent, byte metering, relay/gateway, legal review |
| #24 | signed contracts/fair settlement | Partial | accepted-byte accounting, offer/receipt/wallet integration, no-double-billing tests |
| #25 | offline wallet/real-money controls | Partial | double-spend reconciliation, confirmed/reversed ledger, budgets/recovery |
| #26 | arbitration/disputes | Not implemented | arbitrator selection, quorum, evidence/privacy, appeal and deterministic tests |
| #27 | Android operation/local companion/UX | Partial | companion security, export/recovery, resource/spending controls, UX and device tests |
| #28 | traceability/integration tests | Partial | acceptance-to-evidence mapping, cross-feature/adversarial integration tests |

## 2. What is actually present in source

### Android and dashboard foundation

- 29 production Kotlin source files and 25 Android instrumentation-test source files are present.
- The React/Vite dashboard is bundled into the Android app at build time; native Android code owns radio/service state and the local JavaScript bridge.
- Android sources include BLE/GATT, Wi-Fi Direct, optional Wi-Fi Aware, routing/peer registry, VPN/private IPv4 overlay, mesh DNS/portal, resumable file transfer, voice note/live voice, queue persistence, device identity, and wallet prototypes.
- Source presence is not proof of an emulator or physical-device test pass.

### Messaging and membership

- Protocol v6 authenticates device origin using a P-256 Android Keystore identity/signature. Group traffic is encrypted using a shared AES-GCM group key; that is not per-device E2E session security, Signal Protocol, forward secrecy or ratcheting.
- Signed membership JOIN/LEAVE events and paged, crash-resumable reconciliation exist over v6 ephemeral frames. Persisted cursors are now scoped by group, peer and remote-store identity; unscoped v2 cursors are quarantined in schema v3. This is a local observed replica, not global membership consensus. Physical convergence remains unverified.
- MSG-01a is implemented in source: `MeshQueueStore.enqueueGroupMessage` stores the original frame, immutable signed recipient snapshot and recipient rows in one transaction in `meshnet-outbox.db`; `MeshGroupDeliveryLedger` delegates to that same helper. Instrumentation test source covers atomic success, injected rollback and restart/first-run persistence.
- **Runtime gap:** `MeshForegroundService` still enqueues group sends through generic `outbox.enqueue(frame)` and `MeshRouter` still uses v6 ACK semantics. The production path does not call `enqueueGroupMessage`; v6 ACKs are not per-member v7 receipts. The broadcast path must remain fail-closed. Do not duplicate MSG-01a or introduce a second delivery database.

### Network and data

- IPv4 parser rejects non-canonical dotted-decimal forms. This does not solve hash-derived address collision allocation or partition convergence.
- VPN packet router has a bounded in-memory retry queue (32 packets), receiver ACK, duplicate suppression, up to four dispatch attempts (initial plus three retries), 15-second expiry and capped retry dispatch per service tick. Instrumentation source covers packet boundaries, invalid checksums, truncated DNS/UDP, duplicate/conflicting fragments and incomplete assembly expiry; sender-flood/assembly-exhaustion tests and actual Android execution remain open. State is not durable across VPN/service/process stop.
- Offline-library removal now persists owner/content/revision-bound tombstones and replays versioned ephemeral revocations on reconnect; the v1 fallback remains best effort, per-peer ACKs are not implemented, and downloaded copies are not remotely deleted.

### Wallet and escrow

- Offline voucher prototype is explicitly `MESH-LOCAL-UNIT` and non-monetary; it has no authoritative balance, global double-spend prevention or settlement.
- MWA wallet authorization and native SOL transfer code target Devnet only and require optional online connectivity/user wallet approval. This is not escrow or production payments.
- Anchor escrow source/manifests are present, but no `Cargo.lock`, reproducible build evidence, deployment, exact program/admin verification, audit or legal approval is included.

## 3. Contradictions corrected in this archive

The following older statements conflicted with the checked-in code/tests and have been corrected or explicitly marked historical:

1. Issue #19 incorrectly said no atomic outbox+snapshot transaction existed and repeated paged membership synchronization as future work. MSG-01a and PR #46 source are already present.
2. `GROUP_DELIVERY_PROTOCOL.md` described a third `meshnet-group-delivery.db` and isolated transactions. Current source uses `meshnet-outbox.db` as the single transaction owner; membership remains in `meshnet-group-membership.db`.
3. The same protocol document said the snapshot was not committed atomically with the original message. It now distinguishes atomic local persistence from the still-missing production sender/router/receipt integration.
4. `FEATURE_PRESERVATION_PLAN.md` contained unchecked work for atomic snapshot/outbox persistence and crash-resumable membership sync, and its PR disposition was stale. It now marks the source-completed slices and labels old PR details as historical.
5. `mobile/RELEASE_TEST_PLAN.md` said there was no fragment retry/packet retransmission. It now documents the current bounded, memory-only packet ACK/retry behavior and its limitations.
6. The release test plan's toolchain versions were older than active build configuration. The instructions now point to the active versions recorded in `OFFLINE_DEPENDENCIES.md`.

## 4. Build and verification status in this environment

### Static checks rerun for this audit

- `tools/verify_source_bundle.py`: PASS (required source/config files, JSON and XML).
- `bash -n mobile/scripts/*.sh`: PASS.
- The final root ZIP and nested roadmap ZIP both passed `zipfile.testzip()` after repacking; all 151 blank placeholders and 151 matching register rows were re-counted.
- GitHub Actions source inspection: `uses:` actions are pinned to immutable commit SHAs; workflow has `permissions: contents: read`. This verifies configuration only, not a live CI run.

### Actual build blockers

`mobile/scripts/verify-offline-bundle.sh` reports **8 missing items and 2 notices** in this environment:

1. Gradle 9.3.1 executable / complete wrapper distribution.
2. `gradle-wrapper.jar` (and wrapper launch scripts `gradlew`, `gradlew.bat` are absent).
3. Android SDK Platform 37.
4. Android Build Tools 37.x.
5. Root `package-lock.json`.
6. Installed npm dependencies / Vite.
7. Gradle dependency cache.
8. `solana/Cargo.lock`.

Notices: Rust/Cargo/Anchor toolchain not installed; Cargo registry cache absent. This audit environment has Java 21 and Node 22/npm, but that alone does not make the project buildable offline.

No full Android Gradle build, Kotlin project compile, Android instrumentation run, Vite typecheck/build, Anchor build/test, or physical-device run is claimed. The prior execution report records a focused standalone Kotlin compile/harness for the packet router; it is not a full application build. Independent crypto/contract audits, release signing, legal/store review and owner decisions are external gates.

## 5. Dependency-ordered completion plan

The authoritative ordered work list is `ROADMAP_BACKLOG.md`. The recommended order is:

1. **QA-01 bootstrap** — provision authentic wrapper/SDK/dependency locks and offline caches; then run real web/Android tests.
2. **P0 SEC-01 decision and model** — threat model, protocol selection, device enrollment/recovery/revocation, key lifecycle and at-rest database protection.
3. **P0 MSG-01b–e** — v7 negotiation/frame binding; production sender snapshot creation; receiver persistence-before-receipt; signed per-member receipt transport; stateful UI; adversarial tests.
4. **P1 NET-01..04** — authenticated address allocation/convergence, DNS decisions, VPN lifecycle/OEM tests, packet/route/fragment abuse testing and metrics.
5. **P1 DATA-01** — private content authorization, Keystore-backed metadata encryption, durable revocation queue and corruption/recovery tests.
6. **UX-01 / issues #17–#22 / #27–#28** — honest capability UI, accessibility, traceability, routing/security/storage feature acceptance.
7. **Issues #20–#26 / PAY-01** — governance, reputation, marketplace, contracts, wallet reconciliation and arbitration; only after product policy, security and legal decisions.
8. **HW-01 and external audits** — two/three device evidence, crypto and contract audit, performance/battery data.
9. **REL-01** — owner-selected license, branch rules, production signing/AAB, store/privacy/legal materials and release approval.
10. **IOS-01** — remain deferred until Android architecture/security/release scope is accepted.

Do not count hardware, independent-audit, owner-signing or legal gates as complete because a placeholder or source file exists.

## 6. Archive layout

- `docs/DEVELOPMENT_ROADMAP.md` — detailed engineering workstream roadmap.
- `docs/PRODUCT_COMPLETION_PLAN.md` — product acceptance checklist and release gates.
- `ROADMAP_AUDIT.md` — current evidence-based completion percentages and corrected source status.
- `ROADMAP_BACKLOG.md` — dependency-ordered open implementation tasks.
- `ROADMAP_WORKSTREAM_STATUS.csv` — machine-readable status counts.
- `roadmap-scaffold.zip` — nested archive of intentionally empty future-work/evidence placeholders; see its `README.md`, `STATUS_REGISTER.csv` and `DEPENDENCY_ORDER.md`.

The empty `.kt` placeholders are not Android source and remain outside `mobile/app/src`. Do not compile, import or treat them as implemented features.


## Additional offline implementation — membership cursor isolation and credential cleanup (2026-11-29)

A second source review found that membership-sync cursors were keyed only by peer and remote store identity, even though the same local membership database stores multiple groups. Reusing a peer/store cursor across different groups could skip membership events after a group switch.

- Upgraded `MeshGroupMembershipStore` schema from v2 to v3 and scoped active cursors by `(group_id, peer_id, remote_store_id)`.
- Quarantined legacy v2 cursor rows because they have no group identifier and cannot be safely attributed; receivers now restart affected syncs from cursor zero.
- Added group-scoped cursor monotonicity, legacy-v2 upgrade/quarantine, `clearGroup`, and `clearAll` regression test source.
- Connected group switching to removal of the previous group's local membership history and sync cursors, with store-ID rotation to force safe remote resynchronization after rowid reuse is possible.
- Connected explicit credential forgetting to deletion of all membership history, active/quarantined cursor state and rotation of the membership store ID. The service now emits an explicit failure message if membership cleanup fails rather than reporting complete deletion.

This remains source-level work: Android/Kotlin compilation and instrumentation are not run in this environment. Product acceptance counts remain 12/48 because the broader security/data acceptance gates still require encrypted-at-rest storage, key recovery, private-file ACL and other evidence.


## DATA-01 durable versioned offline-library revocation — 2026-11-29

- `MeshOfflineLibrary` now persists owner/content/revision-bound revocation tombstones in its AtomicFile catalogue. Removal persists the tombstone before deleting the local blob; an unindexed orphan is not servable and startup cleanup retries file deletion.
- Each publication receives a random 128-bit revision. Re-publishing the same content creates a new revision; an old delayed revoke cannot remove the new generation.
- New versioned controls (`~L1A2`, `~L1R2`, `~L1R2B`) travel over the authenticated ephemeral channel, so old clients do not display unknown v2 controls as chat. Existing v1 broadcast advertisements/revokes remain for compatibility.
- Local revocations are replayed in bounded batches of 16 on mesh/peer reconnect. Tombstones are retained for up to eight days, capped at 512 globally and 128 per origin; remote advertisement entries expire after seven days.
- Remote tombstones persist and suppress stale advertisements after process restart. Legacy unversioned ads are suppressed while an owner/content tombstone is live.
- No per-peer ACK ledger was added. The sender cannot prove every recipient applied the revoke, and downloaded copies are not remotely erased. DATA-01 therefore remains partially open; its detailed checklist is 7/9 while the product acceptance gate remains open.


## DATA-01 group-scoped offline-library storage — 2026-11-29

- `MeshOfflineLibrary` now places each catalogue, blob store, remote listing and revocation ledger in a directory derived from a SHA-256 namespace of the active group ID. The group ID is never interpolated directly into a filesystem path.
- `MeshForegroundService` resolves the current saved group credential and switches its cached library instance when that credential changes. Group A content and tombstones are therefore not announced in group B.
- Added an instrumentation regression test covering local-file and revocation isolation across two group namespaces.
- The previous unscoped catalogue is not auto-imported into a group namespace. The project remains pre-release; no released-app migration is assumed. Secure encryption-at-rest and explicit secure deletion on credential forgetting remain open.


## Follow-up source correction — group namespace wiring and stale advertisements (2026-11-29)

A direct re-audit of the v3 archive found that the then-current `MeshOfflineLibrary` still used one shared `filesDir/meshnet-library` root. A `namespaceFor(groupId)` helper existed but was not used by the constructor, and `MeshForegroundService` instantiated the library once without a group identity. Therefore the v3 report's claim that group-scoped library isolation was already active was incorrect. This revision corrects the implementation and the report: `MeshOfflineLibrary` now requires a validated 64-character group ID and stores catalogues/blobs below `meshnet-library/groups/<sha256-prefix>`. The service restores only the namespace selected by its locally encrypted saved group credential, switches to the new namespace after unlock, detaches the old namespace during credential changes, and clears all group namespaces on explicit credential forgetting. No automatic migration of the unscoped pre-release catalogue is performed.

The same review found a stale-advertisement contract mismatch: a stale remote advertisement threw `IllegalArgumentException` although the instrumentation test expected an ordinary rejection (`false`). Stale but otherwise well-formed advertisements now return `false`; malformed identities/digests/sizes and timestamps beyond the allowed future skew still throw. Added tests cover stale v2 advertisements, cross-group namespace isolation and credential-forget cleanup.

At that earlier DATA-01 checkpoint, these changes remained source-level until Android instrumentation could run. They did not close DATA-01 private ACL, encryption-at-rest, per-peer revocation acknowledgement or downloaded-copy deletion acceptance. The then-current detailed development progress was 32/78; the latest aggregate is recorded in the later MSG-01 hardening addendum.

### Focused validation evidence for this follow-up

- `MeshOfflineLibrary.kt` compiles with the installed `kotlinc` 1.9.0 against temporary API-shape stubs for Android `Context`/`Uri`/`AtomicFile` and `org.json`.
- `MeshOfflineLibraryTest.kt` also compiles against temporary AndroidX/JUnit/JSON API-shape stubs. This checks Kotlin syntax and call signatures only; the stubs do not execute Android persistence or the JUnit assertions.
- A local harness using the compiled `MeshOfflineLibrary` passed group-directory separation, non-disclosure of raw group IDs in paths, stale-advertisement rejection, invalid future-timestamp rejection, all-namespace cleanup, injected publication/pending/download persistence failures, restoration of pre-commit state and removal of unindexed blobs.
- `MeshForegroundService` integration is source-checked but not compiled with Android framework classes. Full instrumentation/build remains blocked by the missing Gradle wrapper and SDK.

## Latest archive snapshot

The current deliverable is `meshnet-source-roadmap-audited-v5.zip` (118 outer files; nested roadmap archive separately validated with 151 blank placeholders and 151 register entries). The checksum is provided with the download link; it does not imply an Android/Gradle build or instrumentation pass. v5 also includes catalogue commit-failure rollback for publish/remote/pending/download mutations and fault-injection test source.


## DATA-01 catalogue commit failure handling — 2026-11-29

A further failure-path review found that several `MeshOfflineLibrary` mutations updated in-memory maps before calling `AtomicFile`, but did not restore those maps if the durable catalogue write failed. In the publication path this could leave a file visible in the live process even though the API returned a persistence error and the item would disappear after restart. Added a snapshot/rollback wrapper for publication commits, remote advertisement updates, pending-download mutations and download promotion. Failed commits restore all in-memory catalogue maps and prune any newly written but now-unindexed blob. Added an internal persistence fault-injection seam and three instrumentation regression tests covering failed publication, pending-state commits and failed download promotion.

The changed library and its test source compile against temporary API-shape stubs; a focused local harness checks that injected persistence failures do not expose the new item/advertisement and remove the unindexed published blob. Android `AtomicFile`, SQLite, real JUnit and instrumentation execution remain unverified in this environment. No roadmap acceptance percentage is increased on source-only evidence.


## MSG-01 generic ACK retirement guard — 2026-11-29

A follow-up review found that `MeshQueueStore.acknowledge(messageId)` relied on its caller to have validated a directed ACK. The storage API itself deleted any queued MESSAGE with the matching ID, and `receiptMatches()` could return true from a stale `directed_targets` row before checking whether the durable frame was actually a broadcast. That was a defense-in-depth gap: a stale/inconsistent target marker or an incorrectly permissive caller could retire a broadcast through the generic v6 ACK path.

- `recordDestination()` now writes its cleanup/target update in one SQLite transaction, refuses to write a destination marker when a group snapshot exists or an already queued frame is not a directed MESSAGE to that exact destination, and refuses to overwrite a conflicting existing marker.
- `receiptMatches()` rejects any message with a delivery snapshot; while the frame is queued, its decoded ID/kind/destination are authoritative, and a conflicting target row is rejected. Destination-only crash-recovery records remain supported only when no queued frame exists.
- `acknowledge(messageId, receiptOrigin)` receives the authenticated ACK origin from `MeshRouter` and rechecks it against the durable frame destination inside the same SQLite transaction as deletion. If direct transport did not queue the frame, the durable target marker must match that exact origin. Group snapshots, broadcasts and conflicting markers remain non-retirable.
- Added regression test source for injected stale target rows against ordinary broadcasts and signed group snapshots, an incorrect ACK origin against queued unicast, conflicting target markers, plus exact-destination unicast compatibility.
- Snapshot verification rejects creation timestamps more than five minutes in the future. Receipt persistence rejects a signed receipt timestamp earlier than the immutable snapshot creation time; the new regression creates a validly signed but chronologically impossible receipt and proves it does not advance progress.

Focused Kotlin type/syntax compilation of `MeshQueueStore.kt` + `MeshQueueStoreTest.kt`, and `MeshQueueStore.kt` + `MeshGroupDeliveryLedger.kt` + `MeshGroupDeliveryLedgerTest.kt`, passed against temporary Android/SQLite/JUnit/JSON API-shape stubs. A source verifier checks the new guard/test names. A Python SQLite decision-model check passed stale-marker broadcast rejection, group-snapshot rejection and exact directed-unicast behavior. These are not Android framework builds or instrumentation execution; no real Android SQLite/JUnit test suite was run. Product acceptance remains 12/48 (25.0%). The detailed development register now has 34/80 items checked (42.5%) because two narrowly scoped source-hardening items were added and marked implemented; release readiness and MSG-01 runtime integration remain open.


## MSG-01 signed receipt chronology guard — 2026-11-29

A validly signed receipt could previously be persisted even when its signed timestamp was earlier than the immutable message snapshot. The ledger now reads the snapshot creation timestamp together with its group ID/digest and rejects any receipt whose signed `createdAt` predates the snapshot. Snapshot verification also rejects creation times more than five minutes in the future. The regression test constructs a cryptographically valid member receipt with a pre-snapshot timestamp and verifies it is not appended and does not increase delivery progress.

`MeshQueueStore.kt`, `MeshGroupDeliveryLedger.kt` and the focused queue/ledger instrumentation test sources passed Kotlin syntax/type-shape compilation using temporary Android/SQLite/JSON/JUnit stubs. The stubs do not execute the Android SQLite implementation or JUnit tests. Product acceptance remains 12/48 (25.0%); detailed engineering status is 34/80 (42.5%). The complete v7 sender/receiver/ACK path, cryptographic session protocol and physical multi-device validation remain open.

## Latest consolidated archive — v6 (2026-11-29)

- Output: `meshnet-source-roadmap-audited-v6.zip`.
- The outer ZIP contains 118 files. The standalone `roadmap-scaffold.zip` remains inside the source root.
- The nested roadmap archive contains 157 file entries: 151 intentionally empty implementation/evidence placeholders, six populated index/register documents, and 151 corresponding `STATUS_REGISTER.csv` data rows. All 151 placeholders remain zero-byte and outside compilable source directories.
- New source changes: storage-level fail-closed directed ACK checks for group snapshots/broadcasts and stale/conflicting target markers; snapshot/receipt chronology validation; targeted regression-test source; source-verifier invariants; updated backlog/audit/execution records.
- Validation: source bundle verifier PASS; shell syntax checks PASS; Python verifier bytecode compile PASS; JSON/XML parse PASS; focused Kotlin type-shape compilation PASS for QueueStore/QueueStoreTest and QueueStore/GroupDeliveryLedger/GroupDeliveryLedgerTest using temporary API stubs; local Python SQLite decision model PASS; outer/nested archive integrity PASS.
- `verify-offline-bundle.sh` exits 1 with 8 missing build items and 2 notices. Gradle executable/wrapper JAR, Android SDK Platform 37/Build Tools, npm lock/dependencies, Gradle cache and Cargo lock/toolchain/cache are not supplied.
- Current counts: product acceptance 12/48 (25.0%); detailed engineering register 34/80 (42.5%). These are checklist ratios only, not release readiness. Android/Gradle builds, Android instrumentation, Vite build, Solana/Anchor build, physical-device runs and external audits remain unexecuted.


## MSG-01B protocol v7 design proposal — 2026-11-29

Added `docs/PROTOCOL_V7_DESIGN.md` as a detailed, explicitly non-normative proposal for the next group-delivery phase. It records the v6 baseline and non-goals; v7 capability request/response and leases; strict no-silent-downgrade rules; separate v7 envelope and canonical signature/AAD transcript; receiver persist-before-receipt ordering; signed per-member receipt validation; sender/outbox states; replay, equivocation and cross-version negative tests; and required database boundaries. It explicitly states that v7 does not provide per-device E2E/forward secrecy and does not prove a human read a message.

This document is a design artifact only. The v7 codec, capability persistence, production sender/receiver transport, UI integration and independent review remain unimplemented; MSG-01B is still open until the proposal is reviewed and deterministic wire vectors and interoperability tests exist. No completion percentage is increased for a draft.


## SEC-01 working threat model and MSG-01B design cross-link — 2026-11-29

Added `docs/SECURITY_THREAT_MODEL.md`, a source-derived working draft covering system boundaries, assets, attacker profiles, existing controls, high-priority threat scenarios and required security invariants. It distinguishes device-key possession from human/member authorization; shared-key group encryption from per-device E2E; group-visible content from private files; signed device receipts from proof that a human read a message; and local prototype wallet/escrow behavior from real-money settlement. The document lists release blockers and owner decisions rather than making them silently.

The threat model links to `docs/PROTOCOL_V7_DESIGN.md`. Both are explicitly drafts. Neither selects an audited cryptographic protocol, constitutes an independent audit, or closes SEC-01/MSG-01. No completion percentage is increased for design documents.


## MSG-01 storage revalidation of authenticated ACK origin — 2026-11-29

The previous storage guard rejected broadcasts but still relied on the router's validator for the identity of the ACK sender when retiring a directed message. The boundary is now explicit end-to-end: `MeshRouter` calls `acknowledge(messageId, frame.origin)`, and `MeshQueueStore` independently requires `receiptOrigin == decoded.destination` for a queued directed frame. When direct transport has no Outbox frame, the durable destination intent marker must equal the same authenticated origin. A mismatched origin returns zero and leaves the message queued.

Updated all `MeshRouter` acknowledgement callback test lambdas and added a storage-level negative assertion that a wrong origin cannot delete a queued unicast even after the receipt validation helper has not been called. Focused Kotlin type-shape compilation passed for the real `MeshRouter.kt` plus `MeshRouterReceiptTest.kt`, and the QueueStore/QueueStoreTest + Ledger/ledger-test slices (temporary API stubs only). The change refines an existing checked hardening item; detailed progress remains 34/80 and product acceptance remains 12/48.

## Latest consolidated archive — v7 (2026-11-29)

- Output: `meshnet-source-roadmap-audited-v7.zip`.
- The outer archive contains 120 files, including the independent `roadmap-scaffold.zip` nested inside the source root.
- The inner roadmap archive remains 157 entries: 151 zero-byte placeholders plus six populated index/register documents; `STATUS_REGISTER.csv` has 151 matching data rows. The blank scaffold remains untouched.
- Added `docs/PROTOCOL_V7_DESIGN.md` (draft only) and `docs/SECURITY_THREAT_MODEL.md` (working draft only); `PROJECT_STRUCTURE.md`, backlog, workstream CSV and execution records link to them.
- Further hardened directed ACK retirement: the authenticated ACK origin now travels from `MeshRouter` into `MeshQueueStore.acknowledge(messageId, receiptOrigin)` and is rechecked against the actual frame destination or direct-send intent marker within SQLite. Added an integration-test source that intentionally makes the Router validator permissive and verifies SQLite still rejects an attacker-signed wrong-origin ACK, then accepts the exact destination's ACK.
- Added regression source for future-skew group snapshots and validly signed member receipts whose timestamp predates the snapshot.
- Validation includes source verifier, shell syntax, JSON/XML parsing, Kotlin type-shape compilation for QueueStore/ledger/Router tests and service method-reference wiring using temporary API stubs, and a local SQLite decision model. None of those stub/model checks is a substitute for Android instrumentation.
- The offline prerequisite script still reports 8 missing build items and 2 notices. Android Gradle/Instrumentation, Vite, Solana/Anchor and physical device validation remain unexecuted.
- Current counts remain product acceptance 12/48 (25.0%) and detailed engineering checklist 34/80 (42.5%); two new design documents are drafts and do not increase completion.


## Addendum — 2026-11-29: roadmap paths populated with work products

The 151 original registered work-product paths have been filled according to role. Kotlin source modules are isolated under `com.meshnet.app.roadmap` and included by Gradle source sets; JUnit files are assigned to `androidTest`. Additional shared modules provide bounded atomic file persistence, AES-GCM blob envelopes, an AndroidKeyStore provider adapter, durable capability/downgrade/replay state, device trust revocation and file revocation ACK persistence. Issue 17–28 paths contain domain policies/state machines and targeted tests. Evidence/audit/legal/signing/device files contain structured collection records, not fabricated PASS evidence.

Local verification: Kotlin main and test sources compiled with the installed Kotlin compiler (temporary JUnit API stubs used only in the container), and the roadmap test runner reported 54 passing assertions before the last capability/policy test addition; the refreshed run is recorded in `ROADMAP_IMPLEMENTATION_WORKSPACE.md`. This is not Android Gradle, Android Instrumentation, Anchor, browser or physical-device validation.

The v7 modules remain build-included but not production-wired. The binary frame prototype is explicitly not approved and differs from the JSON-envelope proposal. Product acceptance remains unchanged until live-path integration and external gates pass.


## Implementation addendum — receiver persistence and retry


The current offline source workspace adds a concrete encrypted receiver store and deterministic receipt retry outbox. The receiver transaction includes message body, signed snapshot and replay marker; receipt dispatch is retried for duplicate delivery, closing the crash gap between message commit and first receipt send. Receipt identity is stable across retries and retained after send to prevent duplicate emission. A local file-backed implementation is provided for bounded testing, but it does not replace the required shared SQLite production adapter.


## v9 audit addendum — 2026-11-29

The previous product acceptance baseline remains 12/48 (25%) because no Android end-to-end test or real-device evidence has closed a product acceptance criterion in this pass. New source implementation was added in MSG-01/CORE and service/router integration, but those items remain `SOURCE_PRESENT / ANDROID_AND_INTEROP_VERIFICATION_PENDING`; they are not counted as release-accepted.

The 151 planned roadmap file roles are now populated with role-specific content rather than empty display placeholders. Kotlin implementation/test slots contain source; specification and external evidence slots contain specifications/checklists. Zero-byte files are not treated as completed behavior. See `roadmap-scaffold/STATUS_REGISTER.csv` and `STATUS_SNAPSHOT.md`.

Newly identified hard gates: (1) live capability lease negotiation, (2) composer integration and validated roster projection source, (3) cross-language v7 wire vectors, (4) Android Gradle/Instrumentation, (5) real multi-device BLE/Wi-Fi tests, and (6) independent cryptographic review.


## v10 continuation — 2026-11-29: signed capability preview, fail-closed data plane

The latest source bundle is now based on `meshnet-source-roadmap-implementation-v10.zip`. This addendum supersedes older statements that all v7 runtime integration was absent, and it also corrects the earlier overstatement that the live service had a reliable group-message send API. The actual current state is narrower:

- `MeshForegroundService` composes `AndroidGroupDeliveryRuntime` with SQLite-backed stores and configures transport callbacks against the existing authenticated v6 ephemeral router overlay.
- `~V7C1` is intercepted before user-chat parsing. A new signed capability-preview transfer is advertised and accepted only for an ACTIVE local roster member whose outer origin, inner public key, group ID and P-256 signature all match.
- The local advertisement is intentionally **v6 only** and includes `group-delivery-v7-preview-disabled`. Leases include `issuedAt`; the capability store upgrades its local format to v2, rejects older announcements for the same key and prunes expired rows.
- The service calls `acceptTransportChunk(..., allowDataTransfers=false)`. This consumes but does not process v7 group-packet or receipt transfers. The user chat bridge still uses v6 `sendMessage`; there is no production v7 send/receive API or reliable UI state.
- The previous `ReceiptVerifierTest` fixture used an arbitrary receipt ID and therefore never reached replay/equivocation storage logic. It was corrected to use the deterministic receipt-ID formula and to test equivocation with a changed signed timestamp under the same ID. The verifier policy itself was not weakened.
- A stale capability lease cannot overwrite a newer issue timestamp. The legacy v1 lease-blob format remains readable and is rewritten in v2 on the next save.

### v10 source checks

- 145 Kotlin roadmap source/test files compile with the installed Kotlin compiler against temporary Android/SQLite/JUnit API shims.
- 73 pure-JVM test methods pass in the local reflection runner (the run includes capability signature/round-trip, v6-only state, replay watermark, v1→v2 lease migration and chunk-reassembly cases).
- `tools/verify_source_bundle.py` passes structural source/configuration checks.
- `tools/verify_roadmap_workspace.py` passes after rebuilding the independent inner roadmap ZIP; all 212 workspace files are non-empty and all 211 non-register work products have register rows.
- The Android Gradle build, Android Instrumentation, real SQLite/AndroidKeyStore runtime, web build, Solana/Anchor build and multi-device tests were not run. The Gradle wrapper JAR/scripts, npm lockfile/cache, Cargo lockfile/cache and Android SDK remain absent.

No product-acceptance percentage was increased: capability preview is not v7 negotiation or reliable group delivery. No GitHub operation was performed.

## v12 continuation — durable per-recipient evidence UI and bounded cancellation — 2026-11-29

This addendum is the current state and supersedes the older archive counts and descriptions above. Older v5–v10 paragraphs are retained as historical snapshots; their statements about blank roadmap files and earlier file counts do not describe the current archive.

- Source baseline: `meshnet-source-roadmap-implementation-v11.zip`; output: v12 consolidated offline source bundle.
- The service now projects `v7_group_outbox` plus `v7_group_recipients` from the existing Outbox SQLite database into per-message/per-member delivery evidence. The local dashboard displays queue, dispatch attempts, accepted/delivered/read receipt counts and each member's highest committed receipt. Missing receipt remains `unconfirmed`; no offline/liveness inference is made.
- Explicit cancellation is allowed only for a current-group OPEN outbox row with zero dispatch attempts and an unexpired deadline. The dispatcher claims the first send by incrementing `attempts`, so once dispatch has started the cancel predicate rejects the operation. The UI offers the control only for `QUEUED` rows with zero attempts.
- Added Android SQLite test source for queued/partial/complete progress, terminal cancel and the cancel/dispatch race; pure JVM projection tests cover truthful labels and impossible counters. Android Instrumentation has not run.
- Added an offline JVM runner using compile-only Android/identity/crypto shims. Latest run: **84 pure JVM tests passed, 0 failed**. The two Android SQLite test classes are excluded from this runner.
- Added a SQLite source verifier that executes the exact progress aggregation SQL extracted from Kotlin against Python SQLite; it passes group scoping, receipt aggregation and cancellation predicate cases.
- Fixed a test/contract mismatch: a chunk assembler's idle TTL is 10 minutes per the protocol design; the test now proves it remains at 121 seconds and is pruned after 10 minutes.
- Fixed a duplicate key in the source verifier that had silently shadowed a block of service checks; the complete check set now includes service capability and delivery-progress APIs, bounded cancellation, and dashboard truthful-label behavior.
- File coverage: all **151 original roadmap roles** are populated; the expanded scaffold has **214 non-empty files**, 146 Kotlin files (94 implementation/support + 52 test sources), 62 Markdown, 3 CSV, 2 Rust and 1 TypeScript files. The status register has 213 data rows, excluding the register itself.
- Acceptance progress has **not** increased: product acceptance remains 12/48 (25.0%) and detailed engineering checklist remains 34/80 (42.5%). v12 is a partial source/UI milestone, not a live v7 messaging release.

### v12 remains gated

The production application data plane continues to use v6. The v7 capability preview is v6-only and `allowDataTransfers=false` remains explicit. The new UI can only display persisted v7 rows that exist; it does not activate the composer, live sender, live receiver, or per-device session security. The reviewed session protocol/ratchet, cross-language interoperability, Android SQLite Instrumentation, real Gradle build, web dependency-backed build, Rust/Anchor build, multiple physical devices, independent cryptographic/contract audits, legal decisions and production signing remain open.

No network access, GitHub push, PR update or merge was performed.

## v13 continuation — group-scoped encrypted VPN retry persistence — 2026-11-29

This addendum supersedes v12's current-state section for NET-03. Earlier addenda remain historical snapshots.

- Added `EncryptedRoadmapBlobPersistence`, implemented by `SqliteRoadmapBlobPersistence`. In production, the retry blob is encrypted with the current group's Android Keystore AES-GCM key and namespace-bound AAD before storage in the existing Outbox SQLite blob table.
- Added `GroupScopedEncryptedIpRetryStore`: versioned binary encoding; strict UTF-8; canonical unpadded URL-safe Base64; packet ID/index/count binding; 32-record maximum; 64 KiB aggregate encoded limit; 1,500 bytes per packet; 15-second packet age; four total attempts; 64-byte fragments. Malformed, unreadable, future-clock or unauthenticated state fails closed. Expired rows are removed by an atomic clean-snapshot commit.
- The current `AndroidGroupDeliveryRuntime` owns the group-specific queue. `MeshIpPacketRouter` restores pending rows, commits initial send and each retry-attempt update before network I/O, and commits ACK removal before removing the in-memory row. A failed durable write prevents initial send/retry; a failed ACK removal leaves a duplicate-safe pending row.
- `MeshForegroundService.startIpOverlay` injects the active group's retry store and refuses memory-only production fallback if group-scoped encrypted persistence is unavailable. VPN stop preserves bounded encrypted pending rows; reset of group-scoped storage removes them.
- Added eight pure JVM codec/policy tests and an Android Instrumentation test source for router recreation, duplicate-safe receiver behavior and persisted ACK removal. The new router test source is compile-checked with shims but is not executed against Android.
- The last confirmed pure-JVM count before v13 NET-03 tests was 87 passed, 0 failed. The v13 harness has eight additional tests; no post-change count is claimed until the final combined run is independently confirmed.
- File inventory now has 217 non-empty files in `roadmap-scaffold/`: 148 Kotlin (95 implementation/support and 53 tests), 63 Markdown, 3 CSV, 2 Rust, 1 TypeScript; 216 register rows excluding `STATUS_REGISTER.csv` itself. Original 151 roadmap roles remain populated.
- Acceptance progress remains unchanged: product 12/48 (25.0%); detailed engineering 34/80 (42.5%). NET-03 source progress is not accepted until Android Instrumentation and physical VPN/process-death tests pass.

### v13 limitations

This is short-window best-effort IP retry, not durable long-term store-and-forward or guaranteed VPN delivery. It is not proof of network reachability. Android Gradle build, Android SQLite Instrumentation, real process-death, device reboot/clock-change, BLE/Wi-Fi multi-peer and performance tests remain unrun. v7 group messaging and per-device session security remain separate gated workstreams. No GitHub push, PR update or merge was performed.


## 2026-11-29 — v17 live feature connections

Connected ISSUE-19 sender-side group/direct ACL enforcement to the active MeshForegroundService send path, and ISSUE-25 wallet budget caps to signed-voucher persistence plus Android bridge/UI configuration. Added three pure-JVM budget policy tests and a 28-assertion live-wiring guard. The completed offline JVM harness run recorded 109 passed, 0 failed. A process-wide lock now serializes budget reads/configuration/spend commits across the separate activity and foreground-service store instances. Original 151 roadmap slots remain populated; workspace inventory is now 225 registered work products plus the register (226 files). Android, browser dependency-backed builds and physical-device acceptance remain open.
