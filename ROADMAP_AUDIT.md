# MeshNet — current roadmap audit

**Audited:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Baseline:** `main` at `401c21c88b3c55e9623855fffcf90d153bcfc182` (2026-11-30; latest functional merge PR #64 after documentation reconciliation #63)  
**Previous relevant merges:** PR #51 (`d423e462f782fdc7d02348a1321a9c3d0f5da412`), test-only PR #57 (`db5c472decd73fe0dfe6e842010a58a296ae3972`), PR #60 (`6555b75f213d5664967b3720fe354d83b1734119`), PR #61 (`4f7372462461afb1d93482747b7f684d4d7d4786`), test-only PR #62 (`9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`), docs PR #63 (`9f571cd6abb7826bd3f6ab63fe7a03fe6cb9267c`) and functional PR #64 (`401c21c88b3c55e9623855fffcf90d153bcfc182`).

## GitHub issue and branch organization audit — 2026-11-30

The live tracker and branch inventory were re-checked against the current remote repository, not inferred from older branch-local notes.

- **Open issues:** 14 substantive issues — #17–#28, #31 and #32. Merged test-only PR #62 is tracked separately and is not included in the open-issue count. No closed requirement issue was returned by the repository issue search; none of the 14 remaining issues meets all closure criteria.
- **Open pull requests:** 0 at this post-merge snapshot; PR #63 (documentation reconciliation) and PR #64 (VPN receiver replay persistence) are merged. PR #62 is test-only; PR #64 is the latest functional/behavior merge.
- **Issue categorization:** `enhancement` on #17–#28; `documentation` additionally on #28; `bug` on the cross-cutting risk/audit registers #31 and #32. Priority and closure gates are maintained in [docs/ISSUE_TRIAGE.md](docs/ISSUE_TRIAGE.md), while [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) remains the sole unfinished engineering queue.
- **Branches:** GitHub automatically deleted the merged PR #62 test branch, PR #63 docs branch and PR #64 VPN fix branch. Remaining refs are `docs/reconcile-mainline-roadmap-20261130` and the two legacy Android branches. The reconcile branch is a stale docs snapshot; both Android branches remain divergent and overlap later mainline Android/UI changes. They were not merged or deleted without per-file rebase review.
- **CI snapshot:** PR #64 exact-head MeshNet CI #601 and native E2EE #277 passed; API 36 instrumentation completed (**454 passed, 0 failed, 0 skipped**), along with Node 22, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks. Post-merge main CI #603 had Node/offline/APK/signature steps successful and API 36 instrumentation in progress at this audit snapshot; post-merge native E2EE #278 passed. Earlier PR #61/#62 CI remains historical evidence for those separate changes; no result is inferred for an active workflow.
- **Branch governance:** the Branches API reports `protected=false` for `main`. The connected integration cannot read branch-protection details (403), so required checks/rulesets must be confirmed and configured by a repository administrator. No protection policy is claimed to be active.

## Merged test-only PR #62

PR #62 changed only `roadmap-scaffold/P0/MSG-01/tests/SqliteGroupOutboxTest.kt` (+14 lines); it added coverage that a never-dispatched CANCELLED record and recipient snapshot are pruned after 91 days. It was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`. Exact-head CI #588 and native E2EE #266 passed; the API 36 instrumentation task completed with a 449-test suite and no failures/skips reported in progress output. The receipt-event zero assertion is an invariant, not proof of deleting an existing event: cancellation requires zero dispatch attempts and the receipt store accepts only OPEN/COMPLETE status. Existing COMPLETE-retention coverage exercises actual persisted receipt-event deletion. No production source, schema, or runtime behavior changed.

## Merged functional PR #64 — VPN receiver replay persistence

PR [#64](https://github.com/esi2ei/meshnet/pull/64) was squash-merged as `401c21c88b3c55e9623855fffcf90d153bcfc182` from candidate `ef5520ee8bd44dbecfba6e5430433292d8dbbabf`. The receiver's completed-packet dedupe IDs now persist in a separate bounded (512 records / 60 seconds), group-scoped authenticated-encrypted blob using the existing outbox database owner. The receiver restores those IDs after process restart and re-ACKs duplicate fragments without delivering the packet again. ACK waits for durable marker commit; unreadable/corrupt ledger state and failed SQLite presence checks are treated as corruption/unavailable, not an empty first-run store. The existing sender retry queue and packet wire format remain unchanged.

Exact-head CI #601 passed **454 Android API 36 instrumentation tests (0 failed, 0 skipped)**, Node 22 typecheck/production build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI verification. Native E2EE #277 passed. Post-merge main CI #603 Android instrumentation was still running at this snapshot; native E2EE #278 passed.

**Limits:** this is bounded at-least-once replay suppression, not exactly-once delivery. A crash after the packet is written to TUN but before the completion marker commits can still permit redelivery. A full 512-record ledger applies backpressure instead of evicting live IDs. Physical BLE/Wi-Fi/VPN and OEM process-lifecycle tests, capacity/performance measurements and independent security review remain open; issue #32 stays open.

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
