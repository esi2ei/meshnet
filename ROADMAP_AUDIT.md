# MeshNet — current roadmap audit

**Audited:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Baseline:** `main` at `919a368891e774a5b4d093909bd332d9e846eadb` (2026-11-30; after PR #64 functional VPN replay merge and PR #66 test-only capacity coverage; PR #65 was documentation-only).
**Previous relevant merges:** PR #51 (`d423e462f782fdc7d02348a1321a9c3d0f5da412`), test-only PR #57 (`db5c472decd73fe0dfe6e842010a58a296ae3972`), PR #60 (`6555b75f213d5664967b3720fe354d83b1734119`), PR #61 (`4f7372462461afb1d93482747b7f684d4d7d4786`), test-only PR #62 (`9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`), docs PR #63 (`9f571cd6abb7826bd3f6ab63fe7a03fe6cb9267c`) and PR #64 (`401c21c88b3c55e9623855fffcf90d153bcfc182`).

## GitHub issue and branch organization audit — 2026-11-30

The live tracker, PR state, branch inventory and workflow runs were re-checked after the VPN fix merged to `main`.

- **Open issues:** 14 substantive issues — #17–#28, #31 and #32. PR #64 resolves one tracked receiver-replay sub-gap but does not satisfy the wider acceptance criteria of #32 or other requirements.
- **Open pull requests:** 1 at this snapshot: PR #67, documentation-only reconciliation on top of PR #65/#66. PR #63/#64/#65/#66 are merged; no functional runtime PR remains open.
- **Issue categorization:** `enhancement` on #17–#28; `documentation` additionally on #28; `bug` on the cross-cutting risk/audit registers #31 and #32. Priority and closure gates are maintained in [docs/ISSUE_TRIAGE.md](docs/ISSUE_TRIAGE.md), while [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) remains the sole unfinished engineering queue.
- **Branches:** GitHub auto-deleted the merged PR #62 test, #63 docs and #64 VPN branches. The active docs reconciliation branch is `docs/meshnet-roadmap-sync-pr64-20261130` (PR #67). Remaining legacy refs include `docs/reconcile-mainline-roadmap-20261130` and the divergent Android branches `fix/android-crash-settings-ux-20261130` / `fix/android-startup-settings-20261130`; these overlap later mainline Android/UI changes and are retained for per-file review, not blindly merged or deleted.
- **CI snapshot:** PR #64 exact-head MeshNet CI #601 and post-merge main CI #603 both passed Android API 36 instrumentation (**454 passed, 0 failed, 0 skipped**), Node 22, offline validation, APK build/signature/checksum and native ABI checks; native E2EE #277/#278 passed. PR #66 adds receive-ledger capacity/backpressure coverage; current-main CI #608 and native E2EE #283 were in progress at this audit snapshot. PR #67's earlier run #606 was based on the superseded `401c` merge-base and will be rerun after rebasing to the current main SHA.
- **Branch governance:** the Branches API reports `protected=false` for `main`. The connected integration cannot read branch-protection details (403), so required checks/rulesets must be confirmed and configured by a repository administrator. No protection policy is claimed to be active.

## Merged test-only PR #62

PR #62 changed only `roadmap-scaffold/P0/MSG-01/tests/SqliteGroupOutboxTest.kt` (+14 lines); it added coverage that a never-dispatched CANCELLED record and recipient snapshot are pruned after 91 days. It was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`. Exact-head CI #588 and native E2EE #266 passed; the API 36 instrumentation task completed with a 449-test suite and no failures/skips reported in progress output. The receipt-event zero assertion is an invariant, not proof of deleting an existing event: cancellation requires zero dispatch attempts and the receipt store accepts only OPEN/COMPLETE status. Existing COMPLETE-retention coverage exercises actual persisted receipt-event deletion. No production source, schema, or runtime behavior changed.

## PR #64 — persistent VPN receiver deduplication (2026-11-30)

PR #64 was squash-merged into `main` as `401c21c88b3c55e9623855fffcf90d153bcfc182`; its exact tested head was `ef5520ee8bd44dbecfba6e5430433292d8dbbabf`. The change persists a bounded (512-entry, 60-second), group-scoped receiver completion ledger through the existing Android Keystore-encrypted SQLite blob adapter. The receiver restores it after process restart and re-ACKs duplicate fragments without delivering the packet to TUN again. If the durable write or presence/read path is unavailable or corrupt, the router withholds ACKs and fails closed; the outbound retry blob and wire format are unchanged.

Exact-head PR CI #601 passed the Node 22 web typecheck/build, offline infrastructure/roadmap validator, Android debug APK build and signature/checksum verification, and the full API 36 emulator instrumentation task. Native E2EE #277 passed Rust Olm/Megolm tests, Android native-library builds and ABI verification. The change improves replay suppression only after the completion record is committed. A crash between TUN delivery and that commit can still cause redelivery; transport semantics remain at-least-once, not exactly-once. Physical-device VPN/TUN, radio, process-kill/restart and storage-failure acceptance remain open under #32 / NET-03.

## Merged functional PR #64 — VPN receiver replay persistence

PR [#64](https://github.com/esi2ei/meshnet/pull/64) was squash-merged as `401c21c88b3c55e9623855fffcf90d153bcfc182`. The receiver's completed-packet dedupe IDs persist in a separate bounded (512 records / 60 seconds), group-scoped authenticated-encrypted blob using the existing `MeshQueueStore` SQLite owner. The receiver restores IDs after process restart and re-ACKs duplicates without delivering them again. ACK waits for durable marker commit; unreadable/corrupt state and SQLite presence-query failures fail closed. At capacity, new packets are not delivered or ACKed; live markers are retained.

Exact-head PR #64 CI #601 and post-merge main CI #603 passed **454 Android API 36 tests (0 failed, 0 skipped)**, plus Node 22, offline validation, APK/signature/checksum and native ABI checks; native E2EE #277/#278 passed. PR #66 adds a new capacity/backpressure regression test; main CI #608 and native #283 were in progress on the current main SHA at this audit snapshot.

**Limit:** this is bounded at-least-once replay suppression, not exactly-once. A crash between TUN write and completion-marker commit can still permit redelivery. Physical BLE/Wi-Fi/VPN, OEM lifecycle, capacity/performance and independent security-review evidence remain open. Issue #32 remains open.

## Merged test-only PR #66 — receive-ledger capacity coverage

PR #66 adds an instrumentation regression test for replay-ledger capacity/backpressure. The test source is merged into `main`; post-merge CI #608/#283 were still running at this documentation snapshot.

## Current source and evidence

The current integration inventory is maintained in [meshnet-roadmap-integration-audit-v27.md](meshnet-roadmap-integration-audit-v27.md), with module-by-module dispositions in [ROADMAP_MODULE_INTEGRATION_DECISIONS.md](ROADMAP_MODULE_INTEGRATION_DECISIONS.md). The only active execution queue is [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md). GitHub issue priority, branch disposition and closure evidence are tracked in [docs/ISSUE_TRIAGE.md](docs/ISSUE_TRIAGE.md).

The v27 inventory classifies 77/104 modules as active wired/adapter/experimental/release-gated, 15/104 as superseded by stronger active adapters, and 12/104 as genuinely unconnected due to external authority or infrastructure requirements. These are source-integration classifications, not product-completion percentages.

The roadmap workspace contains 241 registered work products and retains all 151 original roadmap slots. The expanded `roadmap-scaffold/` directory and `roadmap-scaffold.zip` are synchronized implementation work products containing code, tests, specifications and evidence templates. They are not disposable completed-task documentation.

## Verified and unverified boundaries

PR #51 was merged; its exact-head CI evidence remains the earlier focused run (236 Android API 36 tests). Test-only PR #57 was subsequently merged as `db5c472decd73fe0dfe6e842010a58a296ae3972` after exact-head CI completed successfully:
- Node 22 dependency installation, TypeScript typecheck and Vite production build.
- Offline infrastructure, security and roadmap validation.
- Android debug APK assembly and signature/checksum verification.
- Full API 36 emulator instrumentation: **435 passed, 0 failed, 0 skipped**.
- Native E2EE Rust Olm/Megolm tests: **6 passed, 0 failed**; Android native library build and both ABI artifact checks passed.

The full emulator suite now has CI evidence at PR #57's exact head. Physical-device BLE/Wi-Fi/VPN behavior, production recovery and independent cryptographic review remain unverified.

## PR #60 — Android startup, settings and lifecycle integration (2026-11-30)

PR #60 was squash-merged as `6555b75f213d5664967b3720fe354d83b1734119`; its exact code head was `f8835b7aef135fb46b22aba2162d3e201b887867`. The 24-file change adds bounded local-WebView recovery, responsive Settings and permission navigation, native/browser runtime-status parity, truthful Devnet handoff feedback, lazy durable-store initialization after explicit foreground promotion, guarded group-credential rollback, E2EE vault-generation fencing on Forget, and durable replay-marker persistence before v6 receipt/relay. The offline-first outbox remains in place; group E2EE, optional online integrations and experimental v7 delivery remain opt-in.

Exact-head MeshNet CI #577 passed Node 22 dependency installation/typecheck/production build, offline infrastructure/roadmap validation, Android debug APK build/signature/checksum and the API 36 `:app:connectedDebugAndroidTest` task. Native E2EE #257 passed Rust Olm/Megolm tests (6/6), Android native-library build and ABI verification. Review API returned no unresolved PR threads/comments. These results do not prove physical-phone startup/recovery, OEM behavior, BLE/GATT or Wi-Fi Aware/Direct interoperability, real wallet authorization/chain confirmation, accessibility review or independent cryptographic audit; those gates remain open.

## PR #61 — group delivery evidence retention (2026-11-30)

PR #61 was squash-merged into `main` as `4f7372462461afb1d93482747b7f684d4d7d4786`; candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` changed only the active v7 outbox cleanup predicate and its Android SQLite regression tests. Automatic 90-day cleanup now applies only to `COMPLETE` messages (every immutable snapshot recipient has a DELIVERED or READ receipt) and `CANCELLED` messages cancelled before dispatch. `EXPIRED` (including partial-delivery) and `QUARANTINED` records retain their immutable recipient snapshots and signed receipt events; there is no silent deletion of these records.

Exact-head MeshNet CI #581 passed Node 22 dependency installation/typecheck/production build, offline infrastructure and roadmap validation, APK build/signature/checksum, and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**). Native E2EE #260 passed Rust crypto tests and Android native-library/ABI checks. Main native E2EE #261 also passed on the merge commit. Subsequent docs-only mainline workflows are tracked separately. Emulator output showed transient console/ADB startup retries before recovering and completing all 448 tests. This is emulator evidence, not physical-device acceptance.

The fix does not implement export/import or restore. Retained EXPIRED/QUARANTINED evidence can still consume capacity; enqueue remains fail-closed when limits are reached. Physical multi-device acceptance, independent review, capacity-warning UX and authenticated export/recovery remain open.

## Remaining acceptance work

The product is not roadmap-complete or release-ready. The active queue records only unfinished work, including:
- Android/JNI/Keystore integration, physical-device interoperability and independent cryptographic review.
- Group-delivery v7 multi-device, process-death, replay and reconnect acceptance.
- Physical Android network, VPN/DNS, route convergence and OEM lifecycle testing.
- SQLite/Keystore corruption, migration, restore and revocation acceptance.
- Production gateway deployment, legal consent and independently payable usage evidence.
- Audited escrow/financial finality, distributed reconciliation and legal review.
- Reproducible offline toolchains, full build/test execution, production signing and store/release gates.

See [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) for the ordered tasks and exit evidence. Do not close an item based only on source presence, scaffold population, static wiring checks or emulator-only evidence.

## Documentation ownership

| File | Purpose |
|---|---|
| `ROADMAP_BACKLOG.md` | Sole active list of unfinished work |
| `ROADMAP_AUDIT.md` | Current concise audit and validation boundary |
| `meshnet-roadmap-integration-audit-v27.md` | Current module integration inventory |
| `ROADMAP_MODULE_INTEGRATION_DECISIONS.md` | Superseded/active/unconnected module decisions |
| `docs/GROUP_DELIVERY_PROTOCOL.md` | Current v6/v7 membership and group-delivery protocol, trust boundaries, retention and capacity |
| `docs/DEVELOPMENT_ROADMAP.md` | Detailed product/workstream requirements and acceptance criteria |
| `ROADMAP_IMPLEMENTATION_WORKSPACE.md` | Scaffold organization, source sets and verifier boundaries |
| `roadmap-scaffold/STATUS_REGISTER.csv` | Per-work-product traceability register |

Historical versioned audit snapshots and duplicate root-level status exports are intentionally excluded from the active documentation set. The git commit history remains the source of historical change traceability.
