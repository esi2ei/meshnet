# MeshNet product completion plan

Recorded baseline in this archive: `main` at `0c93cfc0500fe751efc52c12d642c9c051f1c74b` (2026-11-29). This is snapshot metadata, not a live remote-branch check.
Execution branch recorded by the snapshot: `docs/record-membership-sync-verification`. The ZIP has no Git metadata; current remote branch/PR state is not asserted. See `ROADMAP_AUDIT.md` for the offline source audit.
This plan is deliberately evidence-driven: source presence, CI success, physical-device validation and independent audits are separate states.

## Delivery rules

- Keep all remediation work for this request on the single execution branch and one draft pull request.
- Do not rewrite or discard existing user data. Every schema/protocol migration must preserve incompatible records in quarantine or provide a tested export/recovery path.
- Do not replace the existing transport, queue, identity or storage architecture wholesale without a measured reason.
- Do not claim production E2E security, Internet access, financial settlement, or hardware compatibility from source code or emulator results.
- Do not merge automatically. The PR must pass CI and receive review.
- Treat the existing PR #29 and its `work/offline-mesh-completion` branch as prior work to inspect and selectively reuse, not as a second parallel implementation.
- No production signing keys, wallet secrets, API credentials or private user data may enter Git.

## Workstreams and acceptance gates

### SEC-01 — Cryptographic device trust and private messaging (P0)
Current boundary (v24): protocol v6 remains the default. The source now includes pinned vodozemac 0.11.2 through Rust/JNI and the Android E2EE coordinator, with Olm direct sessions, Megolm group distribution, signed provider identity/OTKs, roster-bound epochs and Keystore-protected state. Native build, Android Keystore execution, interoperability, recovery semantics and independent review are not yet verified; do not claim production-secure messaging.

- [ ] Select and pin an actively maintained, independently reviewed session/group protocol and compatible Android implementation; document threat model and interoperability constraints.
- [ ] Implement authenticated device onboarding, fingerprint comparison, explicit approval, revocation and recovery.
- [ ] Implement per-device session keys, ratcheting/forward secrecy and authenticated group-key distribution/rotation.
- [ ] Reject downgrade, replay, unknown-device and stale-key traffic; test restart, lost messages, device replacement and membership churn.
- [ ] Encrypt sensitive local membership/delivery databases and define backup/key-loss behavior.
- [ ] Obtain an independent cryptographic review before production claims.

**Gate:** no “secure messenger” or production E2E claim until protocol implementation, negative tests and independent review are complete.

### MSG-01 — Durable group delivery and outbox integration (P0)
Current boundary (v24 source-reviewed): `MeshQueueStore` remains the single Outbox SQLite owner. The experimental `AndroidGroupDeliveryRuntime` uses dedicated v7 tables in that same database and is invoked by `MeshForegroundService.sendMessage()` when a group explicitly opts in; the source sender creates a signed immutable recipient snapshot, queues the v7 frame atomically and waits for signed per-member receipts. The receiver persists message/replay state before receipt dispatch. Incoming data remains fail-closed unless local opt-in, complete local membership and the authenticated sender's fresh signed capability are present. v6 remains the default; v7 is experimental and awaits full Android/JNI, multi-device and independent protocol/security acceptance. Do not equate any generic v6 ACK with a v7 per-member receipt.

- [x] Define the local signed immutable snapshot and per-member signed receipt data contracts.
- [x] Persist the message, recipient snapshot and recipient rows atomically through the single Outbox SQLite transaction owner (MSG-01a).
- [x] Test rollback, restart persistence, non-recipient rejection, duplicate/equivocating receipt IDs and the all-recipient completion predicate at the local ledger boundary.
- [ ] Review and finalize the experimental protocol-v7 frame/capability/downgrade/replay contract and prove v6 interoperability on independent devices.
- [x] Source-connect signed snapshot creation and the durable sender path behind per-group opt-in, fresh peer capability and a complete non-conflicted local roster; stale roster or queue failure does not silently downgrade an opted-in send.
- [x] Source-connect receiver persistence-before-receipt, signed per-member receipt dispatch and sender verification through the group runtime.
- [x] Expose persisted per-member receipt progress and undispatched-only cancellation in the dashboard; full UX state coverage and accessibility review remain open.
- [ ] Add adversarial cross-layer Android tests and physical multi-device offline/reconnect validation.

**Gate:** no group message may be silently dropped or removed based on an unverified/partial receipt.

### NET-01 — Overlay address allocation (P1)
Current boundary (v24): the active service reserves group-scoped persistent CGNAT leases, signs address claims against device identity, verifies ACTIVE-member key binding, and persists generation-monotonic claims before route installation. Local collision probes and fail-closed rejection are implemented; deterministic cross-partition authority/merge convergence remains open.

- [x] Accept only canonical dotted-decimal IPv4 text at the address parser boundary (reject signs, whitespace and leading-zero aliases); add regression tests.
- [x] Replace hash-only allocation at the active service boundary with a collision-aware candidate allocator, durable group-scoped leases and signed, bounded address claims; reject ambiguous/duplicate claims.
- [x] Define and test local lease generation, expiry, restart history and fail-closed collision behavior.
- [ ] Define a shared authority and deterministic conflict resolution/partition-merge convergence across simultaneously partitioned groups and validate it on multiple devices.
- [ ] Test synthetic collision, malicious claim, duplicate node identity, node churn and split/merge convergence.

**Gate:** no packet is delivered to an ambiguous address; conflict recovery is deterministic and authenticated.

### NET-02 — VPN packet reliability (P1)
- [x] Add a bounded 32-packet retry/ACK queue, duplicate-delivery suppression, a four-attempt ceiling and a 15-second age limit; persist it through the active group's Keystore-encrypted SQLite blob adapter so a short service/process restart can recover pending rows.
- [x] Make partial fragment-send behavior observable; retry dispatch work is capped to one packet per service tick to bound handler-thread work.
- [x] Add instrumentation source for MTU boundary, malformed packet, partial-send, missing-fragment retry, ACK-loss deduplication, expiry and queue-capacity cases.
- [x] Document the best-effort boundary: persistence is bounded to a short 15-second retry window and does not guarantee remote application acceptance; actual Android process-death and OEM lifecycle behavior still require device verification.
- [ ] Run Android instrumentation and stress tests with packet loss, route loss, service restart and relay churn.

**Gate:** bounded resource use and deterministic behavior under loss, reordering and peer churn.

### DATA-01 — At-rest data protection and file authorization (P1)
- [ ] Encrypt sensitive membership, receipt and private metadata stores using keys protected by Android Keystore.
- [ ] Define safe behavior for key invalidation, backup/restore, device migration and user-requested credential deletion.
- [x] Route requested offline-library responses and file-transfer manifests/chunks/ACKs as authenticated directed unicast; bind directed sender checkpoints and cancellation to the expected peer identity. This is routing isolation, not end-to-end confidentiality or a complete private-file ACL.
- [x] Add owner-signed recipient-specific grants, recipient-signed download approval, and fail-closed READ/DOWNLOAD authorization across manifest, chunks, list and export paths.
- [x] Encrypt private file content with a separate random AES-GCM content key per recipient; wrap each key through that recipient's authenticated Olm path and bind owner, recipient, group and content digest as authenticated metadata.
- [x] Persist owner-signed per-recipient revocations in the encrypted group store before dispatch; replay after reconnect and retire each recipient obligation only on its authenticated ACK (or a newer signed grant for that recipient).
- [x] Disclose the remote-erasure boundary: revocation blocks future authorized reads/transfers but cannot erase a copy already downloaded by a recipient.
- [ ] Test Android Keystore/SQLite migration, corruption, restore, late key delivery and recipient-side downloaded-copy handling on real devices.
- [ ] Test database migration, corruption, restore, unauthorized reads and quota pressure.

**Gate:** no private content is exposed solely because a peer knows a content ID or is connected to the same mesh.

### QA-01 — Reproducible builds and automated verification (P1/P2)
- [ ] Generate, review and commit a real npm lockfile using the supported Node/npm toolchain; switch CI cache/install to that lockfile only after review.
- [x] Keep GitHub Actions pinned to immutable action SHAs and least-privilege permissions (source-verified: every `uses:` reference is SHA-pinned and workflow permissions are `contents: read`).
- [ ] Run PR checks and post-merge checks on `main`; run the full Android emulator suite on main pushes and on explicit manual request.
- [ ] Add behavioral web tests and integration tests for the cross-layer Android flows, not only typecheck/build.
- [ ] Preserve useful failure diagnostics and report the exact test scope that ran.

**Gate:** a clean checkout can reproduce dependency installation and required CI runs after merge.

### HW-01 — Physical-device and performance validation (external gate)
- [ ] Two-device and three-device BLE/GATT, Wi-Fi Direct and Wi-Fi Aware interoperability.
- [ ] Relay loss/reconnect, packet loss/reordering, process death, background restrictions and OEM-specific behavior.
- [ ] VPN/DNS network transitions, file resume, voice lifecycle, permissions and battery behavior.
- [ ] Measure latency, throughput, CPU, memory and battery on a documented device/OS matrix.

**Gate:** attach dated device/model/OS evidence. Emulator CI never closes this gate.

### PAY-01 — Wallet and escrow (external gate)
- [x] Keep offline voucher balances explicitly non-monetary and non-spendable (`MESH-LOCAL-UNIT`; no issuance, spendable balance, authoritative ledger or final settlement is claimed).
- [ ] Build and test the Solana program, pin program ID/mint/cluster, verify authority and deployment artifacts.
- [ ] Integrate only after transaction authorization and replay/double-spend semantics are defined.
- [ ] Obtain independent smart-contract audit and legal/compliance review before any real funds or mainnet claims.

**Gate:** no real-money, production USDC or escrow settlement claim until every external gate passes.

### REL-01 — Release, licensing and repository governance
- [ ] Choose a repository license explicitly with the owner; do not invent a license on the owner's behalf.
- [ ] Add branch protection/rules requiring CI and review when supported by repository settings.
- [ ] Reconcile stale Issues/PR descriptions and roadmap status against merged source.
- [ ] Create production signing material outside Git, build a signed release artifact and verify its certificate.
- [ ] Complete privacy, permissions, support and store-disclosure requirements.

**Gate:** no production release from a debug-signed APK or an unlicensed repository state.

## Already implemented; do not duplicate without new evidence

- P-256 device signing identity and fail-closed behavior on lost identity key.
- Protocol-v6 signed origin verification.
- Crash-resumable, cursor-based group-membership synchronization merged in main.
- Legacy outbox/replay quarantine migration.
- APK source-bundle boundary.
- Bounded offline file transfer and content integrity checks.
- DNS upstream validated-network binding, Private DNS fail-closed behavior and bounded TCP fallback; packet/address conflict fail-closed checks.

## Execution status

- [x] Create one isolated execution branch from the reviewed `main` baseline.
- [x] Configure post-merge CI coverage and full Android instrumentation on main pushes (including KVM setup); exact-head PR validation is pending.
- [x] Connect the experimental group-delivery sender/receiver and signed per-member receipt runtime behind fail-closed opt-in gates.
- [ ] Validate that integration on complete Android/JNI builds and physical multi-device tests; complete the remaining P0/P1 code changes in dependency order.
- [ ] Refresh roadmap, security disclosures and public repository metadata.
- [x] PR #47 merged: CI workflow and product completion plan are now in main.
- [ ] Continue MSG-01 implementation on the selected existing branch; do not merge PR #29 wholesale.


## Branch audit — 2026-11-29

- `main` is the baseline; `docs/record-membership-sync-verification` contains a one-commit roadmap correction that is included in this branch to keep the roadmap consistent with merged PR #46.
- `work/offline-mesh-completion` / PR #29 is 130 commits ahead and 11 behind main, diverged, and still Draft. Its latest exact-head CI run #237 passed, but it does not close the remaining group-delivery, E2E, physical-device or financial acceptance gates. Do not merge the whole branch as a unit.
- `build/android17-api37-mwa221-main` and `build/android17-api37-mwa221` are diverged build/toolchain branches; compare and selectively port only after their build changes are checked against the current main toolchain.
- `security/fail-closed-device-identity` is diverged and its identity behavior is already represented in main; do not reapply without a new regression.
- `docs/refresh-meshnet-roadmap-2026-11-28` is behind main and contributes no unique commits.
- `assistant-memory` is a 23-ahead/148-behind branch containing a memory file. Its contents are not copied or exposed in this product PR; it is not a safe integration source.
- New branch CI run #297 is queued on commit `f5b2fbd9c8eac09721e29f78f2c57620faf7b153`; Node 22 typecheck/build passed on the preceding head. Android results are pending.

The ledger is intentionally not recreated. The next code slice must integrate the existing snapshot/receipt primitives into the protocol and outbox with crash-safe atomicity, after reviewing message construction, membership freshness and schema migration boundaries.


## Continuation status — 2026-11-29

- PR #47 was squash-merged as `0c93cfc0500fe751efc52c12d642c9c051f1c74b`.
- The selected existing continuation branch is `docs/record-membership-sync-verification`; its earlier one-commit roadmap correction is retained in branch history and the branch is synchronized with current main in the continuation merge.
- PR #29 remains a source of selectively reusable work only: it is 130 commits ahead, 12 behind, Draft and non-mergeable.
- No runtime group-delivery integration is claimed by this documentation update. The next implementation must start only after tracing the message creation path and verifying how the existing SQLite stores can share a crash-safe transaction or journal.
- GitLab `assistant-memory` could not be re-verified in this session because the GitLab connector path requires renewed user approval. The GitHub branch with the same name is not treated as a substitute.


## v23 source integration addendum — 2026-11-29

- The previous MSG-01 statement that the service was still on generic v6-only sending is superseded: `sendMessage()` routes explicitly opted-in groups through `AndroidGroupDeliveryRuntime`; the default remains v6. This is source integration, not a release acceptance.
- The previous SEC-01 baseline that described vodozemac as unselected/unintegrated is superseded by pinned vodozemac 0.11.2 source and JNI/coordinator wiring. No Rust/JNI or physical-device build result is claimed.
- VPN DNS now fails closed for Android Private DNS and unvalidated/captive-portal networks and allows one bounded TCP retry only for UDP timeout/truncation after revalidating the same network and resolver.
- The last reconciled product-acceptance percentage remains a historical 12/48 (25.0%). v24 adds source-level private-content encryption, durable per-recipient revocation and authenticated address leases, but does not increase product acceptance until Android/device/security evidence is supplied.


## v24 source completion note — 2026-11-29

The active DATA-01 source path now includes recipient-specific AES-GCM content envelopes, Olm-wrapped recipient keys, durable per-peer revocation replay and authenticated acknowledgements. NET-01 now includes durable group-scoped address leases and signed peer claims. Their pure-JVM and source-wiring checks pass; Android/SQLite/Keystore instrumentation and multi-device convergence remain open. See `meshnet-roadmap-audit-v24.md` and `meshnet-offline-validation-v24.md`.
