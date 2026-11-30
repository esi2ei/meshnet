# MeshNet — GitHub issue and branch triage

**Audit date:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Audited main SHA:** `919a368891e774a5b4d093909bd332d9e846eadb`  
**Purpose:** Keep the GitHub tracker aligned with verified source state. This is a triage register, not a second implementation backlog. Detailed task sequencing and exit evidence remain in [ROADMAP_BACKLOG.md](../ROADMAP_BACKLOG.md).

## Repository snapshot

| Item | Verified state |
|---|---|
| Open issues | 14 substantive issues: #17–#28, #31 and #32; #32 remains open after PR #64 and #66 because broader data/network/device gates remain |
| Closed issues | No substantive requirement issue was closed by PR #64 or #66 |
| Open pull requests | 1: PR [#68](https://github.com/esi2ei/meshnet/pull/68), documentation-only NET-03/persistence reconciliation; PRs [#65](https://github.com/esi2ei/meshnet/pull/65) (docs) and [#66](https://github.com/esi2ei/meshnet/pull/66) (receiver-ledger capacity test) are merged; PR #67 was closed as superseded |
| Latest runtime merge | PR #64, persistent group-scoped receiver replay ledger; PR #66 is test-only and does not change runtime behavior |
| Main CI | PR #64 exact-head MeshNet CI [#601](https://github.com/esi2ei/meshnet/actions/runs/46481567207): 454 API 36 tests passed. PR #66 exact-head CI [#605](https://github.com/esi2ei/meshnet/actions/runs/46484507605): 455 API 36 tests passed. Post-merge main CI [#603](https://github.com/esi2ei/meshnet/actions/runs/46483596240) passed; current-main CI [#608](https://github.com/esi2ei/meshnet/actions/runs/46486415735) was still in progress at this snapshot. |
| Native E2EE CI | Exact-head native E2EE #277 (PR #64), #280 (PR #66), post-merge #278 and current-main #283 all passed. |
| Docs CI | PR #65 docs CI #604 and native #279 passed. PR #68 docs CI #609 and native #284 were in progress at this snapshot. |
| Last full API 36 exact-head result | PR #66 CI #605: **455 passed, 0 failed, 0 skipped**; PR #64 CI #601: **454 passed, 0 failed, 0 skipped** |
| Main branch protection | Branch API says `protected=false`; detailed protection read returned 403 to the connected integration |

The current source baseline is not release-ready. Emulator tests do not establish physical-device radio, OEM background, VPN, battery/performance or real multi-device behavior.

## Prioritized issue register

Priority follows the active roadmap, not the age or number of comments on an issue. Composite risk registers remain open until all applicable acceptance gates are closed.

| Priority | Issue | Scope | Verified disposition | Evidence required before closure |
|---|---|---|---|---|
| P0 | [#18](https://github.com/esi2ei/meshnet/issues/18) | Identity, device trust and E2EE | Partial / security gate open. Device-key loss now fails closed and an Olm/Megolm source path exists; the legacy/default and active v7 group path still has shared-key boundaries. Vault fencing is not identity recovery. | Approved threat model and protocol; authenticated enrollment, recovery, revocation and key rotation; per-device sessions/forward secrecy; Android/JNI and physical multi-device negative tests; independent cryptographic review. |
| P0 | [#19](https://github.com/esi2ei/meshnet/issues/19) | Messaging, private groups and group delivery | Partial. Experimental v7 sender/receiver, immutable snapshots and signed per-member receipts are connected behind per-group opt-in; v6 remains default and v7 is not release-approved. | Physical 2–3+ device disconnect/reconnect, process-death, replay and membership-change tests; capacity/export/recovery UX; private per-device E2EE; security review. |
| P0 / cross-cutting | [#31](https://github.com/esi2ei/meshnet/issues/31) | Persistence, protocol compatibility, security, Android reliability and performance | Open risk register. PRs #57/#60/#61 resolve specific regressions, not the full inventory. SQLite metadata is not SQLCipher-protected; export/restore and cross-store atomicity remain open. | Close each enumerated risk with exact-head test evidence; SQLCipher/data-preserving migration; branch rules; device evidence; independent review and resource baselines. |
| P0 / cross-cutting | [#32](https://github.com/esi2ei/meshnet/issues/32) | Data-loss, group-delivery, identity and network reliability | Open evidence register. PR #64 persists receiver VPN deduplication across restart after a durable completion-marker commit. PR #66 verifies the 512-record capacity boundary: packet 513 is not delivered or ACKed and live markers are not evicted. Sender retry remains bounded and the TUN reader reports failed queue admission. | Authenticated export/restore and capacity warnings; crash window between TUN delivery and ledger commit; no TUN read-level backpressure or per-destination fairness; membership recovery; physical network/multi-device tests and independent crypto review. |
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
## Merged test-only PR #66 — receiver replay-ledger capacity (2026-11-30)

PR #66 adds `MeshIpPacketRouterTest.receiverReplayLedgerAtCapacityFailsClosedWithoutEvictingLiveRecords`. It fills all 512 receiver completion slots, verifies the next packet is neither delivered nor ACKed, and checks that no existing completion marker is evicted. Exact-head MeshNet CI #605 passed 455 API 36 tests (0 failed, 0 skipped); native E2EE #280 passed. This does not resolve TUN read backpressure, multi-peer fairness, the TUN-write/ledger-commit crash window or physical-device acceptance. Issue #32 therefore remains open.

## Labels and tracker conventions

- `enhancement` is applied to requirement issues #17–#28.
- `documentation` is additionally applied to traceability issue #28.
- `bug` is applied to cross-cutting risk/audit issues #31 and #32.
- Priority remains explicit in this register and the backlog. Do not equate an `enhancement` or `bug` label with completion or release severity.
- Keep requirements issues open while any acceptance criterion remains unmet. Close only with exact source SHA, relevant passing tests and any required device/audit evidence. Use `not_planned` only for an explicit product decision, not because a requirement is difficult.
- Keep external/hardware gates visibly Pending / Not Run until dated evidence is attached. Never infer them from emulator CI.

## Remote branch disposition

| Branch | Current disposition |
|---|---|
| `docs/vpn-replay-ledger-acceptance-20261130` | PR #68, documentation-only; currently open and awaiting exact-head CI #609 / native #284. |
| `docs/meshnet-roadmap-sync-pr64-20261130` | PR #67 closed as a stale/conflicting draft after non-overlapping documentation changes were transferred to PR #68; branch retained for reference, not merged. |
| `docs/reconcile-mainline-roadmap-20261130` | Legacy reconciliation ref; no open PR. Retain pending an explicit comparison/rebase review; not merged or deleted. |
| `fix/android-crash-settings-ux-20261130` | Divergent Android/UI ref; no open PR. Contains older router/E2EE patterns that regress current main; not merged or deleted. |
| `fix/android-startup-settings-20261130` | Legacy Android ref overlaps PR #60/current startup/settings work and lacks newer lifecycle fencing; not merged or deleted. |

The current Branches API lists these five non-main refs plus `main`. PR #64 and #65 source branches were removed after merge; PR #66 branch was removed after merge. No legacy branch was deleted as part of this audit. `main` reports `protected=false`; the connected integration cannot read protection details, so an administrator must verify and apply the required PR/check/ruleset policy.

## Documentation ownership

- [ROADMAP_BACKLOG.md](../ROADMAP_BACKLOG.md): sole ordered list of unfinished engineering tasks and exit criteria.
- [ROADMAP_AUDIT.md](../ROADMAP_AUDIT.md): current mainline/source/CI reconciliation.
- [docs/DEVELOPMENT_ROADMAP.md](DEVELOPMENT_ROADMAP.md): detailed requirements and historical execution context.
- [meshnet-roadmap-integration-audit-v27.md](../meshnet-roadmap-integration-audit-v27.md): module-level source integration inventory.
- This file: live issue/branch triage and evidence-based closure criteria.

