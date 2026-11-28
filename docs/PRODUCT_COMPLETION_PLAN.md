# MeshNet product completion plan

Status baseline: `main` at `0c93cfc0500fe751efc52c12d642c9c051f1c74b` (2026-11-29).
Execution branch: `docs/record-membership-sync-verification` (existing branch selected for continuation; synchronized to the current main baseline without rewriting its history).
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
Current boundary: protocol v6 authenticates device-origin frames with a per-install P-256 signing identity and encrypts group traffic with a shared AES-GCM key. This is not Signal Protocol and does not provide forward secrecy.

- [ ] Select and pin an actively maintained, independently reviewed session/group protocol and compatible Android implementation; document threat model and interoperability constraints.
- [ ] Implement authenticated device onboarding, fingerprint comparison, explicit approval, revocation and recovery.
- [ ] Implement per-device session keys, ratcheting/forward secrecy and authenticated group-key distribution/rotation.
- [ ] Reject downgrade, replay, unknown-device and stale-key traffic; test restart, lost messages, device replacement and membership churn.
- [ ] Encrypt sensitive local membership/delivery databases and define backup/key-loss behavior.
- [ ] Obtain an independent cryptographic review before production claims.

**Gate:** no “secure messenger” or production E2E claim until protocol implementation, negative tests and independent review are complete.

### MSG-01 — Durable group delivery and outbox integration (P0)
Current boundary: main already contains `MeshGroupDeliveryLedger` plus focused instrumentation tests for signed immutable recipient snapshots and per-member signed receipts. These are local primitives only: `MeshRouter` and `MeshQueueStore` do not consume the ledger, message creation does not atomically persist the snapshot with the outbox row, and the receipt transport/UI path is not integrated. Directed receipts validate against the expected destination; broadcast ACKs remain fail-closed.

- [ ] Bind a signed immutable recipient snapshot to each group message before enqueue.
- [ ] Persist the message, recipient snapshot and delivery state atomically (or through a crash-safe journal with deterministic recovery).
- [ ] Record authenticated per-member ACCEPTED/DELIVERED/READ receipts; reject members outside the snapshot and duplicate/conflicting transitions.
- [ ] Retire a group message only when the configured delivery policy is satisfied; preserve partial/offline delivery state and bounded retry/expiry.
- [ ] Integrate ledger state into router, foreground service, queue migration and dashboard UI.
- [ ] Test process death at every persistence boundary, duplicate/reordered receipts, membership changes, queue saturation and upgrade migration.

**Gate:** no group message may be silently dropped or removed based on an unverified/partial receipt.

### NET-01 — Overlay address allocation (P1)
Current boundary: IPv4 addresses are deterministically derived from a 22-bit host space; collisions are detected and fail closed, but there is no coordinated reallocation.

- [ ] Replace implicit hash-only allocation with a collision-aware, authenticated address claim/allocation protocol or a documented collision-resistant scheme appropriate to the supported network size.
- [ ] Define authority, lease, conflict resolution, restart and partition-merge behavior.
- [ ] Test synthetic collision, malicious claim, duplicate node identity, node churn and split/merge convergence.

**Gate:** no packet is delivered to an ambiguous address; conflict recovery is deterministic and authenticated.

### NET-02 — VPN packet reliability (P1)
- [ ] Add bounded packet/fragment queueing, backpressure, retry semantics and explicit expiration.
- [ ] Make partial fragment-send behavior observable and recoverable without unbounded memory.
- [ ] Test MTU boundaries, malformed/truncated IP/UDP/DNS packets, duplicate/conflicting fragments, TTL expiry, route loss and service restart.
- [ ] Document the best-effort boundary where delivery guarantees are not possible.

**Gate:** bounded resource use and deterministic behavior under loss, reordering and peer churn.

### DATA-01 — At-rest data protection and file authorization (P1)
- [ ] Encrypt sensitive membership, receipt and private metadata stores using keys protected by Android Keystore.
- [ ] Define safe behavior for key invalidation, backup/restore, device migration and user-requested credential deletion.
- [ ] Add private/unicast file authorization, group visibility disclosure, revoke/unpublish semantics and crash-safe transfer cleanup.
- [ ] Test database migration, corruption, restore, unauthorized reads and quota pressure.

**Gate:** no private content is exposed solely because a peer knows a content ID or is connected to the same mesh.

### QA-01 — Reproducible builds and automated verification (P1/P2)
- [ ] Generate, review and commit a real npm lockfile using the supported Node/npm toolchain; switch CI cache/install to that lockfile only after review.
- [ ] Keep GitHub Actions pinned to immutable action SHAs and least-privilege permissions.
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
- [ ] Keep offline voucher balances explicitly non-monetary and non-spendable.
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
- DNS upstream network binding and existing packet/address conflict fail-closed checks.

## Execution status

- [x] Create one isolated execution branch from the reviewed `main` baseline.
- [x] Configure post-merge CI coverage and full Android instrumentation on main pushes (including KVM setup); exact-head PR validation is pending.
- [ ] Implement and test group-delivery/outbox integration.
- [ ] Implement and test the remaining P0/P1 code changes in dependency order.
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
