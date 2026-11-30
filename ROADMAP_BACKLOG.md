# MeshNet — unfinished roadmap work only

> **Tracker reconciliation (2026-11-30, main `401c21c88b3c55e9623855fffcf90d153bcfc182`):** The live GitHub tracker has 14 substantive open issues (#17–#28, #31 and #32). PR #63 (documentation reconciliation) and PR #64 (VPN receiver replay persistence) are merged; there were no open PRs at this post-merge snapshot. No requirement issue has passed all acceptance gates. Issue categorization and evidence-based closure conditions are in [docs/ISSUE_TRIAGE.md](docs/ISSUE_TRIAGE.md). Keep this file as the sole engineering backlog; do not duplicate its work as new issues. The `main` branch is reported `protected=false`; the connected integration cannot read detailed protection settings (403), so administrator verification remains required. PR #64 exact-head MeshNet CI #601 and native E2EE #277 passed; the API 36 emulator suite completed **454 tests, 0 failed, 0 skipped**, with Node 22, offline validation, APK build/signature/checksum and native ABI checks successful. Post-merge main CI #603 had Node/offline/APK steps successful and API 36 instrumentation in progress; post-merge native E2EE #278 passed.

**Reconciled:** 2026-11-30  
**Source baseline:** `main` at `401c21c88b3c55e9623855fffcf90d153bcfc182` (2026-11-30; PR #63 documentation reconciliation and PR #64 latest functional runtime merge). PR #60 integrated Android startup recovery/settings, foreground-service ordering, group-switch rollback, durable v6 receipt ordering and E2EE vault fencing. PR #61 narrowed 90-day v7 cleanup to fully delivered and pre-dispatch cancelled records; EXPIRED/QUARANTINED evidence is retained. PR #64 adds a bounded, group-scoped encrypted receiver packet replay ledger alongside the existing outbound VPN retry queue; its exact-head CI #601 passed API 36 instrumentation (**454/454, 0 failed, 0 skipped**) plus Node 22, offline validation and APK signature/checksum, and native E2EE #277 passed. The post-merge main API 36 run #603 was still in progress at this documentation snapshot; native E2EE #278 passed. Physical-device and independent-review evidence remains a separate requirement.  
**Rule:** This file is the active execution queue. Completed implementation tasks and superseded duplicate modules are intentionally omitted. Historical implementation evidence remains in `ROADMAP_AUDIT.md`, `meshnet-roadmap-integration-audit-v27.md`, and `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`. The populated scaffold is retained because it contains source, tests, specifications and external-evidence forms—not merely completed-task notes.

## P0 — security and messaging acceptance

### SEC-01 — device lifecycle and cryptographic acceptance
- Complete the owner recovery lifecycle: recover access without claiming transfer/export of a lost Android Keystore root key; define how existing group memberships are re-established and prove it with restart, loss and replay tests.
- Make global device revocation delivery resilient beyond peer polling: durable retry scheduling, offline-peer expiry/reconciliation and observable per-recipient ACK completion.
- Complete real Android Keystore/JNI integration and multi-device interoperability for the opt-in Olm/Megolm path; commission an independent cryptographic review and close its findings.
- Establish the trust/identity policy boundary: the owner-root device registry and ten-device cap do not prove one physical human per identity.

**Exit evidence:** exact Android/native builds, instrumented recovery/revocation lifecycle tests, two-or-more-device protocol tests, and a dated independent security report with findings dispositioned.

### MSG-01 — reliable group delivery acceptance
- Validate v7 sender/receiver behavior on physical devices across disconnect, process death, membership change, replay, queue pressure and reconnect.
- Complete adversarial cross-layer protocol review and independent security review. Preserve the existing single SQLite transaction owner for message, snapshot, recipient and replay/receipt state; do not reintroduce parallel stores.
- Keep v7 explicitly opt-in and experimental until acceptance is complete; v6 compatibility is not equivalent to reliable v7 delivery.
- Define authenticated export/import, restore and owner-authorized deletion for pending outbox, quarantine and v7 delivery evidence. The active v6 queue is capped at 6,000 rows; frames beyond the 30-day protocol-validity window move transactionally to quarantine and are not replayed. The active service runtime uses `v7_group_outbox` / `v7_group_recipients` / `v7_group_receipt_events`: 2,000 messages, at most 512 recipients per snapshot and 100,000 total recipient rows; it fails closed at capacity. Only fully delivered `COMPLETE` and never-dispatched `CANCELLED` records are eligible for 90-day cleanup. `EXPIRED` (including partial delivery) and `QUARANTINED` evidence is retained; there is no export/restore or user-facing capacity-warning workflow yet. The separate legacy `delivery_*` helper/tables have 6,000 snapshot / 250,000 recipient / 250,000 receipt-event limits but are not called by the current foreground-service v7 runtime. Define terminal handling for departed/revoked members and recovery/capacity management; never silently prune pending, partial or quarantined evidence.

**Exit evidence:** physical multi-device test matrix, Android instrumentation results, protocol review and documented release decision.

## PR #62 — cancelled-message retention test (merged 2026-11-30)

- PR #62 was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`; it adds one API 36 instrumentation regression for cleanup of pre-dispatch CANCELLED v7 messages after 91 days.
- No production source changes. The test checks the outbox row and recipient snapshot are removed; the receipt-event assertion confirms no receipt can exist before a dispatch attempt (it is not evidence that a non-empty event set is pruned).
- Exact-head CI #588 and native E2EE #266 passed. The Android instrumentation task succeeded (449-test suite; no failures/skips reported in runner progress). No production source changed; PR #62 is merged.

## PR #64 — durable VPN receiver replay suppression (merged 2026-11-30)

PR [#64](https://github.com/esi2ei/meshnet/pull/64) was squash-merged into `main` as `401c21c88b3c55e9623855fffcf90d153bcfc182` from exact candidate `ef5520ee8bd44dbecfba6e5430433292d8dbbabf`. It persists recently completed `(sourceNodeId, packetId)` receiver records in a separate versioned, group-scoped authenticated-encrypted blob using the existing `MeshQueueStore` / `SqliteRoadmapBlobPersistence` owner; no parallel database or wire-protocol change was introduced. The ledger is bounded to 512 records and 60 seconds, restores after receiver restart, and re-ACKs duplicate fragments without delivering the packet again. ACK is withheld until the replay marker is durable; unreadable/corrupt state and SQLite presence-query failures fail closed. At capacity, new packets are not delivered or ACKed; live records are not silently evicted.

Exact-head MeshNet CI #601 passed Android API 36 instrumentation (**454 passed, 0 failed, 0 skipped**), Node 22 typecheck/production build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks. Native E2EE #277 passed. Post-merge main CI #603 had its Node, offline and APK/signature steps complete successfully while full API 36 instrumentation was still running; main native E2EE #278 passed at this snapshot.

The ledger reduces duplicate delivery after restart once its durable marker is committed; it does not provide exactly-once delivery because a crash can occur after writing to TUN and before committing the completion marker. Capacity/throughput and BLE/Wi-Fi/VPN behavior still require multi-device physical testing. Keep NET-03/NET-04 open until those gates pass.

## PR #61 — group delivery evidence retention (2026-11-30)

PR #61 was squash-merged into `main` as `4f7372462461afb1d93482747b7f684d4d7d4786`; candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` changed only the active v7 outbox cleanup predicate and its Android SQLite regression tests. Automatic 90-day cleanup now applies only to `COMPLETE` messages (every immutable snapshot recipient has a DELIVERED or READ receipt) and `CANCELLED` messages cancelled before dispatch. `EXPIRED` (including partial-delivery) and `QUARANTINED` records retain their immutable recipient snapshots and signed receipt events; there is no silent deletion of these records.

Exact-head MeshNet CI #581 passed Node 22 dependency installation/typecheck/production build, offline infrastructure and roadmap validation, APK build/signature/checksum, and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**). Native E2EE #260 passed Rust crypto tests and Android native-library/ABI checks. After merge, main native E2EE #261 passed; main CI #583 is the post-merge recheck. Emulator output showed transient console/ADB startup retries before recovering and completing all 448 tests. This is emulator evidence, not physical-device acceptance.

The fix does not implement export/import or restore. Retained EXPIRED/QUARANTINED evidence can still consume capacity; enqueue remains fail-closed when limits are reached. Physical multi-device acceptance, independent review, capacity-warning UX and authenticated export/recovery remain open.

## P1 — network, data and runtime acceptance

### NET-01..04 — network convergence and device behavior
- Define deterministic authority and convergence for conflicting address claims across partitions and after partition merge.
- Verify VPN/DNS lifecycle, Private DNS, captive portal, OEM background restrictions, process death/restart and cross-device route recovery on physical Android devices.
- Exercise global application relay across independent regions, interruptions, queue pressure and loop/replay conditions. This is not a general IP/UDP VPN or satellite transport.
- Measure the receiver replay ledger's 512-record / 60-second capacity under concurrent peers and queue pressure; preserve live replay markers and fail closed at capacity rather than evicting them.
- Validate the at-least-once boundary on physical devices: a crash after a TUN write but before the durable receive marker commits can still permit redelivery. Do not claim exactly-once delivery.

**Exit evidence:** deterministic partition/merge tests, multi-peer capacity/latency measurements, crash/restart fault injection and reproducible physical-device/network reports.

### DATA-01 — private files and durable storage
- Run Android SQLite/Keystore instrumentation for corruption, backup/restore, key loss, migration, revocation retry/ACK and recipient-grant supersession.
- Keep the source-backed storage inventory current: [`docs/PERSISTENCE_INVENTORY.md`](docs/PERSISTENCE_INVENTORY.md). It documents active owners and encryption boundaries but does not close the encryption/migration acceptance gates.
- Document and test the irreducible downloaded-copy boundary: revocation cannot erase plaintext already copied by a recipient.
- Complete independent security review of the private-file authorization, key-wrapping and storage lifecycle.

**Exit evidence:** Android instrumentation on supported API levels, restore/corruption matrix and security review.

## P1 — external services, governance and financial boundaries

### ISSUE-20 / ISSUE-21 / ISSUE-26 — authority and governance
- Validate owner-root linking, recovery, revocation and arbitration workflows in deployed service environments.
- Add trusted evidence/identity authority only through an explicit reviewed policy; device signatures and advisory tallies are not proof of factual claims or binding decisions.
- Complete legal/privacy review for identity, evidence retention, consent and arbitration. Arbitration remains advisory unless valid independent authority is established.

### ISSUE-23 — internet sharing
- Deploy and independently operate multiple gateway data-plane workers; connect routing/TUN only after security review, abuse controls, quota enforcement and fail-closed consent withdrawal are verified.
- Prove byte accounting end-to-end against real payload delivery. Current capacity reservation and receiver attestations are not independently payable evidence.
- Obtain legal-policy approval for provider offers and consent/withdrawal.

### ISSUE-24 / ISSUE-25 / PAY-01 — settlement and wallet
- Deploy and initialize the escrow program only after independent smart-contract/financial audit; establish trusted RPC/indexer operations, mint/program configuration and finalized-event monitoring.
- Validate bilateral debit/credit reconciliation, receiver evidence and reversal handling end-to-end in a controlled environment. Consent and a finalized event lookup alone are not payment completion.
- Keep offline `MESH-LOCAL-UNIT` vouchers explicitly local and non-monetary. Local journal replay checks do not prevent the same voucher being spent on another disconnected device.
- `ClusterMintConfirmation` remains deferred unless an SPL-token instruction path is introduced; do not apply an SPL mint allow-list to native SOL transfers.

**Exit evidence:** deployed audited contracts/services, finality and reversal tests, independent financial/legal review and clear user disclosures.

## P1 — QA, hardware and release

### QA-01 — reproducible offline build
- Provision authentic Gradle wrapper JAR/distribution, Android SDK/build-tools and exact Gradle dependency cache on a trusted host.
- `package-lock.json` (lockfile v3) is committed from the exact `package.json` manifest. The historical generation run (CI run `46438318187`, PR #55 head `c776a6d7`) passed `npm ci`, TypeScript and the Vite production build. The web job keys its npm cache from this lockfile and installs only with `npm ci`; the later PR #60 exact-head Node 22 job also passed dependency installation, typecheck and production build.
- Provision the matching npm cache and prove installation in a clean network-isolated build. The lockfile pins the dependency graph but its tarballs still need a populated cache; do not claim offline installation until that test passes.
- Provision Rust/Anchor toolchain, reviewed Cargo lockfile and matching registry/git cache.
- Prove the documented offline build from a clean, network-isolated environment; do not fabricate binaries or lockfiles.

### HW-01 — physical-device acceptance
- Run BLE/GATT, Wi-Fi Aware/Direct, VPN, process-death, battery/performance and multi-region tests on a documented device/OS matrix.
- Attach reproducible logs and distinguish emulator evidence from physical-device evidence.

### REL-01 — production release gates
- Finalize license and privacy/support disclosures, production signing custody, signed AAB provenance, branch/release governance, store review and rollback/incident procedures.
- Do not infer production readiness from PR CI, debug APK assembly or source-wiring counts.
- Configure a GitHub ruleset for `main`: require pull requests, block force-push/deletion, and require the Node 22 build/typecheck, offline infrastructure/roadmap validation, Android API 36 instrumentation and native E2EE checks. As checked on 2026-11-30, the branch API reported `protected=false` and the repository/inherited ruleset queries returned no rulesets; the branch-protection details endpoint was inaccessible to the connected integration, so an administrator must verify and apply the required settings.

---

## Explicitly not backlog items

The following are implemented or intentionally superseded and must not be re-added as duplicate work without a new failing regression:

- Local offline-wallet voucher signature/journal integrity and nonce/recipient/asset conflict checks are wired before outgoing commit. They remain local-only.
- Owner-signed, group-scoped device approval cache and authenticated member-key retrieval are wired. This is not global revocation or recovery.
- The ten v27 partial control-plane/application adapters are present; their external deployment, authority and product acceptance limits are listed above.
- Fifteen source modules are superseded by active SQLite/Keystore, router/receiver or vodozemac adapters. Do not instantiate parallel stores, replay authorities or cryptographic session managers.
- The nested `roadmap-scaffold.zip` and expanded `roadmap-scaffold/` are implementation work products and must remain synchronized. Do not delete populated source/test/spec/evidence files merely to reduce documentation volume.

## Verification note

PR #51's focused CI evidence remains historical (236 Android API 36 tests). Afterward, test-only PR #57 was merged into `main` as `db5c472decd73fe0dfe6e842010a58a296ae3972`. Exact-head CI for PR #57 passed Node 22 typecheck/Vite build, offline infrastructure and roadmap validation, Android APK assembly/signature/checksum, the full API 36 emulator instrumentation suite (435 passed, 0 failed, 0 skipped), Rust E2EE tests (6 passed), native library build and both ABI checks. This is emulator/CI evidence only; it does not close physical-device, production-service, legal, independent-audit or release gates. Re-run relevant checks whenever code changes.

PR #60 was squash-merged as `6555b75f213d5664967b3720fe354d83b1734119`; its exact candidate checks passed CI #577 and native E2EE #257. PR #61 was squash-merged as `4f7372462461afb1d93482747b7f684d4d7d4786`; its exact candidate checks passed CI #581 with API 36 (**448/448, 0 failed, 0 skipped**) and native E2EE #260. Main native E2EE #261 also passed on the merge commit. Subsequent docs-only mainline workflows are tracked separately. Physical-phone, OEM, BLE/Wi-Fi interoperability, MWA/Devnet confirmation, TalkBack/visual review and independent cryptographic review remain open.
