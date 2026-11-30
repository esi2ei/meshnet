# MeshNet — GitHub issue and branch triage

**Audit date:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Audited main SHA:** `401c21c88b3c55e9623855fffcf90d153bcfc182`  
**Purpose:** Keep the GitHub tracker aligned with verified source state. This is a triage register, not a second implementation backlog. Detailed task sequencing and exit evidence remain in [ROADMAP_BACKLOG.md](../ROADMAP_BACKLOG.md).

## Repository snapshot

| Item | Verified state |
|---|---|
| Open issues | 14 substantive issues: #17–#28, #31 and #32; merged test-only PR #62 is not counted as an open issue |
| Closed issues | No closed issues returned by the repository issue search |
| Open pull requests | 0 at the post-merge snapshot: PR #63 documentation reconciliation and PR #64 VPN receiver replay persistence are both merged |
| Latest functional merges | #57 (queue migration rollback tests), #60 (Android startup/settings and lifecycle), #61 (v7 delivery evidence retention), #64 (VPN receiver replay persistence); #62 is test-only and #63 is documentation-only |
| Main CI | Post-merge main CI [#603](https://github.com/esi2ei/meshnet/actions/runs/46483596240) on `401c21c` passed Node 22 and offline validation and built/verified the APK; API 36 instrumentation was still running at this snapshot. Post-merge native E2EE [#278](https://github.com/esi2ei/meshnet/actions/runs/46483596217) passed. |
| Native E2EE CI | PR #64 native E2EE #277 passed; post-merge main native E2EE #278 passed. |
| Last full API 36 exact-head results | PR #64 CI #601: **454/454, 0 failed, 0 skipped**; includes APK build/signature/checksum and Node/offline checks |
| Main branch protection | Branch API says `protected=false`; detailed protection read returned 403 to the connected integration |

The current source baseline is not release-ready. Emulator tests do not establish physical-device radio, OEM background, VPN, battery/performance or real multi-device behavior.

## Prioritized issue register

Priority follows the active roadmap, not the age or number of comments on an issue. Composite risk registers remain open until all applicable acceptance gates are closed.

| Priority | Issue | Scope | Verified disposition | Evidence required before closure |
|---|---|---|---|---|
| P0 | [#18](https://github.com/esi2ei/meshnet/issues/18) | Identity, device trust and E2EE | Partial / security gate open. Device-key loss now fails closed and an Olm/Megolm source path exists; the legacy/default and active v7 group path still has shared-key boundaries. Vault fencing is not identity recovery. | Approved threat model and protocol; authenticated enrollment, recovery, revocation and key rotation; per-device sessions/forward secrecy; Android/JNI and physical multi-device negative tests; independent cryptographic review. |
| P0 | [#19](https://github.com/esi2ei/meshnet/issues/19) | Messaging, private groups and group delivery | Partial. Experimental v7 sender/receiver, immutable snapshots and signed per-member receipts are connected behind per-group opt-in; v6 remains default and v7 is not release-approved. | Physical 2–3+ device disconnect/reconnect, process-death, replay and membership-change tests; capacity/export/recovery UX; private per-device E2EE; security review. |
| P0 / cross-cutting | [#31](https://github.com/esi2ei/meshnet/issues/31) | Persistence, protocol compatibility, security, Android reliability and performance | Open risk register. PRs #57/#60/#61 resolve specific regressions, not the full inventory. SQLite metadata is not SQLCipher-protected; export/restore and cross-store atomicity remain open. | Close each enumerated risk with exact-head test evidence; SQLCipher/data-preserving migration; branch rules; device evidence; independent review and resource baselines. |
| P0 / cross-cutting | [#32](https://github.com/esi2ei/meshnet/issues/32) | Data-loss, group-delivery, identity and network reliability | Open evidence register. Legacy queue migration/identity-loss paths are hardened; PR #61 retains partial/expired/quarantined v7 delivery evidence; PR #64 persists a bounded group-scoped encrypted VPN receive replay ledger (512 IDs / 60 seconds), restores it after restart, and withholds ACK until durable commit. Exact-head API 36 CI #601 passed 454/454 tests. | Authenticated export/restore and capacity warnings; measure 512-entry ledger backpressure and multi-peer fairness; physical BLE/Wi-Fi/VPN, OEM and crash/restart validation; address the at-least-once TUN-write/marker-commit window; membership recovery; independent crypto review. |
| P1 | [#17](https://github.com/esi2ei/meshnet/issues/17) | Offline-first discovery and routing | Partial. BLE/GATT, Wi-Fi Direct/Aware, router and overlay source exists; route advertisements and loop/TTL controls do not establish radio convergence. | Two/three-device relay and churn tests, transport capability fallback, route-loss recovery, background/OEM acceptance and measured resource limits. |
| P1 | [#20](https://github.com/esi2ei/meshnet/issues/20) | Public-channel governance | Design-only / not implemented end-to-end. Signed policy and governance concepts are not proof of an authoritative, Sybil-resistant membership system. | Trusted user/device authority, deterministic eligibility, quorum/offline recovery, reversible suspension, auditable votes and adversarial tests. |
| P1 | [#21](https://github.com/esi2ei/meshnet/issues/21) | Reputation and abuse resistance | Design-only / not implemented end-to-end. Device signatures are not a Sybil-resistant reputation system. | Attributable endorsements, scoring/decay, reports/appeals, privacy controls, collusion/Sybil simulations and policy review. |
| P1 | [#22](https://github.com/esi2ei/meshnet/issues/22) | Distributed files and hybrid search | Partial. Local content addressing, integrity/quota checks and corruption recovery exist; this does not prove complete private discovery, secure remote backup or durable recovery. | End-to-end private ACL/search enforcement, metadata/content protection, remote backup authorization, export/restore and adversarial multi-peer tests. |
| P1 / external | [#23](https://github.com/esi2ei/meshnet/issues/23) | Internet-sharing offers and byte metering | Not implemented as a public Internet gateway/marketplace. The current overlay is a private intranet, not NAT or paid Internet resale. | Isolated gateway, receiver-measured billable-byte rules, explicit provider/relay consent, budgets, abuse tests and carrier/legal review. |
| P1 / external | [#24](https://github.com/esi2ei/meshnet/issues/24) | Signed service contracts and transfer accounting | Partial primitives only. Encrypted local receipt/voucher storage is not the live receiver-measured transfer/settlement lifecycle. | Receiver-measured accepted payload bytes/digest, mutual receipt exchange, idempotent wallet reconciliation, crash/retry/no-double-billing tests and independent review. |
| P1 / external | [#25](https://github.com/esi2ei/meshnet/issues/25) | Offline wallet and real-money settlement | Prototype / not a production ledger. Local vouchers and Devnet SOL must not be described as fiat, global balance or cross-partition double-spend prevention. | Deterministic reconciliation, provider-confirmed pending/confirmed/reversed states, budgets/recovery, audit/legal review and production payment controls. |
| P1 / external | [#26](https://github.com/esi2ei/meshnet/issues/26) | Peer arbitration and dispute resolution | Design-only / not implemented end-to-end. Source-only escrow is not deployed, integrated or audited; a single arbitrator is insufficient. | Sybil-resistant independent arbitrators, verifiable selection, quorum, timeout/replacement, privacy, appeals, local-validator adversarial tests and independent smart-contract/legal review. |
| P1 | [#27](https://github.com/esi2ei/meshnet/issues/27) | Android background operation, local companion and UX controls | Partial. Bundled dashboard/WebView and native settings exist; physical background/radio behavior and complete export/resource/spending UX are not accepted. | Physical Android API/OEM matrix, accurate queue/relay states, authenticated local bridge, accessibility review, resource controls and tested identity/data export-recovery. |
| P1 | [#28](https://github.com/esi2ei/meshnet/issues/28) | Traceability, integration tests and staged delivery | Partial. Roadmap scaffold, traceability inventory and offline validation exist; they do not prove all requirements or external gates. | Keep requirement-to-source/test/evidence trace current; run exact-head required CI, clean network-isolated build and release/device acceptance; do not close on documentation alone. |

## Merged test-only PR — [#62](https://github.com/esi2ei/meshnet/pull/62)

- Scope is one Android instrumentation test only; no production Kotlin, protocol, schema or runtime changes. It exercises cancellation before the first dispatch attempt and calls retention cleanup after 91 days, asserting that the CANCELLED outbox row and recipient snapshot are removed.
- The cancellation contract requires attempts = 0; SqliteMemberReceiptStore.recordAndAdvance accepts only OPEN or COMPLETE messages. Therefore a pre-dispatch CANCELLED record cannot have a valid receipt event. The test's zero-event assertion confirms that invariant; it does not independently prove pruning of a pre-existing receipt event. The existing fully-delivered retention test covers actual receipt-event cleanup.
- Exact-head CI #588 completed successfully: offline validator, Node 22 typecheck/build, APK build/signature/checksum and API 36 instrumentation passed; the 449-test suite reported no failures or skips in progress output. Native E2EE #266 passed. PR #62 was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`; it changes no production code.
## Merged functional PR — [#64](https://github.com/esi2ei/meshnet/pull/64)

- PR #64 was squash-merged into `main` as `401c21c88b3c55e9623855fffcf90d153bcfc182` from exact candidate `ef5520ee8bd44dbecfba6e5430433292d8dbbabf`.
- The receiver persists `(sourceNodeId, packetId)` completion IDs in a separate group-scoped authenticated-encrypted blob in the existing `MeshQueueStore` database; no parallel database or packet wire-protocol change was introduced. The ledger is capped at 512 entries / 60 seconds. A restarted receiver suppresses duplicate fragments and re-ACKs them; new packets are ACKed only after the marker is durable. Corrupt/unreadable state and SQLite presence-query errors fail closed. Full-ledger capacity applies backpressure rather than deleting live IDs.
- Exact-head CI #601 passed **454 Android API 36 tests (0 failed, 0 skipped)**, Node 22 typecheck/production build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks; native E2EE #277 passed. Post-merge main CI #603 instrumentation remained in progress at this audit snapshot; native E2EE #278 passed.
- This is at-least-once replay suppression, not exactly-once: a crash between TUN delivery and durable marker commit can still permit redelivery. Physical BLE/Wi-Fi/VPN/OEM testing and ledger capacity/performance measurement remain open, so issue #32 stays open.

## Labels and tracker conventions

- `enhancement` is applied to requirement issues #17–#28.
- `documentation` is additionally applied to traceability issue #28.
- `bug` is applied to cross-cutting risk/audit issues #31 and #32.
- Priority remains explicit in this register and the backlog. Do not equate an `enhancement` or `bug` label with completion or release severity.
- Keep requirements issues open while any acceptance criterion remains unmet. Close only with exact source SHA, relevant passing tests and any required device/audit evidence. Use `not_planned` only for an explicit product decision, not because a requirement is difficult.
- Keep external/hardware gates visibly Pending / Not Run until dated evidence is attached. Never infer them from emulator CI.

## Remote branch disposition

| Branch | Relation to current main | Disposition |
|---|---|---|
| `docs/reconcile-mainline-roadmap-20261130` | 0 ahead / 11 behind; no unique commits | Superseded snapshot. Do not merge; retain until owner-authorized cleanup. |
| `fix/android-crash-settings-ux-20261130` | 104 ahead / 12 behind; divergent | Contains a large Android/UI/test/doc diff overlapping later mainline integration. Do not merge wholesale or cherry-pick without rebase and per-file test review. |
| `fix/android-startup-settings-20261130` | 6 ahead / 12 behind; divergent | Small overlapping Android/UI diff. Do not merge until compared against the merged PR #60 behavior and rebased against current main. |
| `test/group-cancelled-evidence-retention-20261130` | PR #62 merged; branch auto-deleted by GitHub | One focused instrumentation regression; test-only change. The remote branch is no longer present. |
| `docs/issue-triage-audit-20261130` | PR #63 merged; branch auto-deleted by GitHub | Documentation/issue organization only; no runtime behavior change. |
| `fix/vpn-receiver-dedupe-persistence-20261130` | PR #64 merged; branch auto-deleted by GitHub | VPN receive-side persistence and regression tests; merged as `401c21c`. |

At the post-merge snapshot there were no open PRs; GitHub auto-deleted the merged #62, #63 and #64 branches. The remaining stale/divergent refs are retained pending per-file review and owner-directed cleanup. Main also reports `protected=false`; an administrator must verify and apply the release-required PR/check/ruleset policy.

## Documentation ownership

- [ROADMAP_BACKLOG.md](../ROADMAP_BACKLOG.md): sole ordered list of unfinished engineering tasks and exit criteria.
- [ROADMAP_AUDIT.md](../ROADMAP_AUDIT.md): current mainline/source/CI reconciliation.
- [docs/DEVELOPMENT_ROADMAP.md](DEVELOPMENT_ROADMAP.md): detailed requirements and historical execution context.
- [meshnet-roadmap-integration-audit-v27.md](../meshnet-roadmap-integration-audit-v27.md): module-level source integration inventory.
- This file: live issue/branch triage and evidence-based closure criteria.

