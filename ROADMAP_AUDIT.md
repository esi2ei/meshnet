> **Post-merge reconciliation v27 (2026-11-30):** PR #51 was merged into `main` as `d423e462f782fdc7d02348a1321a9c3d0f5da412`. Its exact-head checks passed: web/typecheck and offline infrastructure validation; native E2EE Rust tests 6/6; focused Android API 36 instrumentation 236/236. The complete Android instrumentation suite was not run. The active backlog is now `ROADMAP_BACKLOG.md` and contains only unfinished acceptance/deployment work. Do not interpret source integration counts as product completion. Physical-device interoperability, production service deployment, external legal/security/financial authority, independent audits and release gates remain open.

> **Current-state addendum v27 (2026-11-30):** branch `feat/connect-remaining-roadmap-modules-v27` adds a real Android offline-wallet integration for local signed-voucher reconciliation and an encrypted local device-approval cache after the active control plane commits group membership. Each approval request is signed by the current owner and verified before the fingerprint/state is stored; the signature bytes are not retained as a durable audit artifact. The authenticated group member API now returns ACTIVE member public keys to group members only. The module register separates **77/104** active wired/adapter/experimental/release-gated modules, **15/104** source modules superseded by stronger active adapters, and **12/104** genuinely unconnected modules that need external authority or infrastructure. Both root and nested roadmap registers contain **241** unique work-product rows; all **151/151** original slots remain. Added tests are source-only until exact-head CI runs. The v27 audit is `meshnet-roadmap-integration-audit-v27.md`; module dispositions are in `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`. No v27 tests, validators, compilers or builds have yet been run.

> **Current-state addendum v26 (2026-11-29):** the v26 continuation connects typed read-only governance/reputation projections and encrypted private-overlay diagnostics, signed control-plane proposals/votes, owner-managed restricted HTTP CONNECT quota/session credentials, read-only finalized escrow lookup, and opt-in signed E2EE message edit/delete with server revision control. Current active paths and limitations are in `meshnet-roadmap-integration-audit-v26.md`; module dispositions are in `ROADMAP_MODULE_INTEGRATION_DECISIONS-v26.md`. No v26 tests, validators, compilers or builds were run by user instruction.

> **Current-state addendum v24 (2026-11-29):** `meshnet-roadmap-audit-v24.md` and `meshnet-offline-validation-v24.md` are the current source-focused reports. v24 closes important source-level gaps in DATA-01 and NET-01: recipient-specific AES-GCM private content envelopes use independent keys wrapped through authenticated Olm transport; private transfer validates owner/recipient/group/content binding and plaintext SHA-256; owner-signed per-recipient revocations persist before dispatch, replay after reconnect and retire only on that peer's authenticated ACK or a newer signed grant; group-scoped IPv4 leases and signed bounded address claims are persisted before route installation. Focused JVM regressions passed 20/20 for v24 and 8/8 for v23 bridge/DNS; infrastructure Python tests passed 15/15. Source-level wiring remains incomplete: 37/102 (36.3%) tracked main-source entries are wired/adapter-connected and 65 remain isolated. Android/Gradle/JNI/Rust builds, Android instrumentation, real devices, partition convergence, full web/Anchor builds and independent audit remain open. Product acceptance remains historical 12/48 (25.0%); this is not a v24 acceptance re-score.

> **Historical current-state addendum v23 (2026-11-29):** `meshnet-roadmap-audit-v23.md` and `meshnet-offline-validation-v23.md` are the latest offline source and validation reports. v23 improves the global bridge inbox ordering (route dispatch before replay marker; no E2EE ACK if the durable marker write fails) and the VPN DNS resolver path (validated non-VPN network, Private DNS fail-closed, one same-network/same-resolver TCP fallback only for timeout/truncation, full transaction/question checks). The opt-in v7 sender/receiver path and pinned vodozemac Olm/Megolm coordinator were already connected in v22 source; stale v21/preflight statements below are historical. Eight focused pure-JVM tests passed; the full aggregate JVM suite timed out, so no complete-suite pass is claimed. Android/Gradle/JNI builds, Android instrumentation, physical devices, multi-region interop and independent audit remain open. The product acceptance count (12/48) is a previously reconciled baseline, not a v23 re-score.

> **Current-state addendum v22 (2026-11-29):** `meshnet-roadmap-audit-v22.md`, `meshnet-offline-validation-v22.md` and `docs/GLOBAL_MESH_BRIDGE_V22.md` record the latest offline source review. v22 adds an opt-in E2EE application-layer bridge that carries durable MESSAGE/ACK frames and signed route leases over the existing HTTPS control-plane event stream, with a bounded persistent queue, replay cache, virtual `GLOBAL/<deviceId>` next hops, UI status/opt-in and regression tests. This is not a general IP/UDP tunnel, direct cross-ocean radio or satellite integration. Offline source checks are evidence of source wiring only; Android/JNI and physical cross-region validation remain open.

> **Current-state addendum v21 (2026-11-29):** This file remains the product/workstream acceptance register. Current source changes and local evidence are in [`meshnet-roadmap-audit-v21.md`](meshnet-roadmap-audit-v21.md), [`meshnet-offline-validation-v21.md`](meshnet-offline-validation-v21.md), [`docs/E2EE_RUNTIME_V21.md`](docs/E2EE_RUNTIME_V21.md), [`infra/README.md`](infra/README.md), and [`docs/INFRASTRUCTURE_DEPLOYMENT_V20.md`](docs/INFRASTRUCTURE_DEPLOYMENT_V20.md). v21 integrates source-level Olm/Megolm E2EE, signed identity/one-time prekeys, roster-bound group epochs and a durable encrypted outbox, and fixes a governance validation defect. Python/JVM/source checks pass. Native Rust, Android, Docker, web dependency installation, production network/chain and physical-device gates remain open. Product acceptance is not closed by source-only simulation.

# MeshNet — consolidated roadmap audit and completion register (v26 source current; earlier history retained)

**Audit date:** 2026-11-29  
**Source baseline:** `meshnet-roadmap-infrastructure-v23.zip` plus v24 private-file encryption/revocation and authenticated address-lease source corrections  
**Execution mode:** offline/local source inspection and local tests only  
**Remote status:** not checked; this ZIP has no Git metadata and no GitHub/GitLab operation was performed.

## Executive assessment

### v21 historical source correction (2026-11-29)

The later v19/v20 history below is retained for traceability; current implementation state is superseded by the v22 addendum and `meshnet-roadmap-audit-v22.md`. The E2EE source path now uses pinned vodozemac Olm/Megolm operations through a JNI adapter, with Android coordinator source for signed provider identity and OTK publication, per-device Olm direct sessions, per-member Megolm key distribution, roster-fingerprint epoch rotation, fail-closed readiness and a strict FIFO encrypted outbox. Keystore AES-GCM state and atomic inbox/cursor updates are wired in source. The Kotlin P-256 protocol was executed with JCA; the coordinator was compiled against test shims; the Python service suite and the 124-test pure JVM suite pass. None of this establishes a real Android/JNI build, native vodozemac build, two-phone interoperability or independent cryptographic audit.

The appeal journal payload contract was corrected: appeal events accept the explicit `appeal filed` marker or a SHA-256 evidence reference, not arbitrary private text. The expanded workspace contains 231 registered work products and 232 non-empty files; all 151 original roadmap roles are populated, and the nested ZIP is byte-identical to the expanded workspace.

## v19 historical source correction (2026-11-29)

The v18 audit below is retained as historical evidence, but its statements that live v7 delivery is disabled and governance is only design-level are superseded by the v19 source integration. In v19, an experimental v7 send/receive path is connected behind explicit per-group opt-in, complete local membership, fresh signed capability leases, immutable recipient snapshots and durable sender/receiver state. Signed group policy events are transported best-effort and stored in a group-scoped encrypted append-only journal. These integrations do not close product acceptance: shared group-key encryption is not per-device E2E, governance signals are not authoritative consensus, and Android/device/build acceptance remains open. See `meshnet-roadmap-audit-v19.md` for the current consolidated assessment.


The roadmap has been re-reviewed as one dependency-ordered program. The original `meshnet-roadmap-scaffold.zip` was compared with this package: it contained exactly **151 zero-byte roadmap work slots**; all 151 exact relative paths now exist and are non-empty. `roadmap-scaffold/ORIGINAL_151_SLOT_BASELINE.csv` records these paths and the workspace verifier enforces them. The original **151 implementation roles are populated** and organized: source roles contain Kotlin/Rust/TypeScript work products, test roles contain executable tests, design roles contain specifications, and external roles contain evidence forms. They are not display placeholders. The v21 expanded workspace has **231 registered work products and 232 non-empty files**, no zero-byte files, and a complete unique per-file status record. It contains 101 Kotlin main sources and 58 Kotlin test sources in the roadmap workspace. The nested `roadmap-scaffold.zip` is refreshed from the expanded directory and is verified byte-for-byte.

The product is **not roadmap-complete or release-ready**. v18 added authenticated route-control, authorized library search/quota enforcement and device identity export; v19 connected the experimental v7 sender/receiver path behind per-group opt-in. v21 adds the source-integrated Olm/Megolm path described above. The standard/default chat transport remains v6 unless a group explicitly opts into the experimental v7/E2EE flow. Source integration and local simulations do not close release acceptance: native JNI and Android builds, hardware interoperability, independent security review and external operation remain open. Older statements below that describe v7 as disabled or shared-key-only are historical checkpoints, not the v22 current state.

## Progress — two different checklists

### Product acceptance checklist

**12 of 48 acceptance items complete (25.0%)**. This ratio comes from `docs/PRODUCT_COMPLETION_PLAN.md`; it is not averaged with the engineering checklist and is not a weighted release-readiness score.

| Workstream | Complete | Open | Total | Progress |
|---|---:|---:|---:|---:|
| SEC-01 — cryptographic trust/private messaging | 0 | 6 | 6 | 0% |
| MSG-01 — durable group delivery/outbox | 3 | 5 | 8 | 37.5% |
| NET-01 — overlay address allocation | 1 | 3 | 4 | 25% |
| NET-02 — VPN packet reliability | 4 | 1 | 5 | 80% |
| DATA-01 — at-rest protection/file authorization | 2 | 5 | 7 | 28.6% |
| QA-01 — reproducible builds/automated verification | 1 | 4 | 5 | 20% |
| HW-01 — physical-device/performance validation | 0 | 4 | 4 | 0% |
| PAY-01 — wallet/escrow safety | 1 | 3 | 4 | 25% |
| REL-01 — release/governance/licensing | 0 | 5 | 5 | 0% |
| **Total** | **12** | **36** | **48** | **25.0%** |

The plan contains seven additional execution/administrative checkboxes outside the 48 product acceptance items. They are not included in this percentage.

### Detailed engineering checklist

The refreshed `docs/DEVELOPMENT_ROADMAP.md` contains **38 of 84 subtasks complete (45.2%)**. The v17 and v18 source integrations do not increase this count because Android/device and acceptance gates remain open. The breakdown is:

| Detail area | Complete | Total | Open |
|---|---:|---:|---:|
| NET-01 address lifecycle | 3 | 5 | 2 |
| NET-02 DNS correctness | 3 | 5 | 2 |
| NET-03 VPN lifecycle | 0 | 5 | 5 |
| NET-04 packet plane | 7 | 11 | 4 |
| SEC-01 device/session security | 13 | 19 | 6 |
| DATA-01 offline library | 7 | 9 | 2 |
| UX-01 usability/disclosure | 1 | 5 | 4 |
| PAY-01 wallet/escrow | 2 | 6 | 4 |
| REL-01 release engineering | 2 | 6 | 4 |
| IOS-01 deferred | 0 | 1 | 1 |
| Physical-device evidence | 0 | 12 | 12 |
| **Total** | **38** | **84** | **46** |

### GitHub issue traceability snapshot

Issues #17–#28 remain **0 fully accepted, 8 partial and 4 not implemented** in the source snapshot. Policy/state-machine source in the role workspace does not close an issue without production wiring, adversarial integration evidence and the issue's own acceptance criteria. No remote issue or pull-request state was checked in this offline audit.

## Current implementation by workstream

### P1 — NET-02 DNS / VPN upstream (v23)

**Present in source:** raw DNS forwarding requires a validated non-VPN Internet network and fails closed if Android Private DNS is active. The response validator binds transaction ID, opcode/response flags and exact question name/type/class, rejecting malformed/compressed question names. A single TCP retry is permitted only for UDP timeout or a valid truncated response and revalidates the same Network and DNS server first. `MeshDnsWireTest` and bridge inbox gate tests passed as a focused 8-test pure-JVM run; seven additional static DNS policy checks pass.

**Still open:** run Android instrumentation and actual Android Private DNS, captive-portal, multi-network, Wi-Fi/cellular handover and OEM behavior tests. Static source and pure-JVM tests are not OS behavior evidence.


### P0 — MSG-01 group delivery

**Present in v23 source:** `MeshForegroundService.sendMessage()` routes an explicitly opted-in group through `AndroidGroupDeliveryRuntime.sendGroupMessage()`; this composes the signed immutable recipient snapshot, v7 frame factory and existing Outbox SQLite database. The receiver checks the authenticated outer sender, snapshot, group and exact recipient key, commits message/replay state before issuing a signed per-member receipt, and the sender verifies receipts against its immutable snapshot. The dashboard exposes persisted per-member progress and only undispatched queue cancellation. Default sends remain v6; v7 data is fail-closed unless local opt-in, complete local membership and fresh signed peer capabilities are present.

**Still open:** final protocol/spec review, Android/JNI compilation, SQLite/Keystore Instrumentation, adversarial cross-layer tests, real offline/reconnect and process-death tests on multiple devices, and independent cryptographic review. Generic v6 ACKs still cannot retire a v7 group broadcast. The source path is experimental, not released.

### P0 — SEC-01 device/session security

**Present in v21 source:** P-256 Android Keystore device identity; signed-origin verification; signed Curve25519/Ed25519 provider bundle and one-time prekeys with separate signature domains; vodozemac Olm direct sessions; Megolm group sessions whose keys are individually delivered through Olm; exact active-roster fingerprint binding and key rotation on membership generation changes; fail-closed readiness; strict FIFO encrypted outbox; Android Keystore AES-256-GCM vault and atomic inbox/cursor updates. The server authenticates OTK publication/consumption against the enrolled P-256 identity. The opt-in persists while members publish keys; there is no legacy/plaintext downgrade.

**Still open for acceptance:** actual Rust/vodozemac compilation and JNI ABI verification; real Android Keystore/AtomicFile instrumentation; two-or-more-phone Olm/Megolm interoperability; native build, restart and key-loss recovery on hardware; protocol interoperability vectors; owner approval/revocation/recovery UX completeness; full metadata database encryption review; independent cryptographic audit. The source integration is not device-verified and should not be treated as production-secure until these gates pass.

### P1 — NET-01 through NET-04

- **NET-01:** canonical IPv4 parsing and collision fail-closed behavior exist. Authenticated collision-aware allocation, leases, deterministic conflict recovery and partition convergence remain open.
- **NET-02:** DNS upstream sockets now require a validated non-VPN Internet network, fail closed while Android Private DNS is active, and permit one bounded TCP retry only after UDP timeout or a valid truncated response after rechecking the same network and resolver. Private DNS/captive-portal/network-transition Android device tests remain open.
- **NET-03:** lifecycle policy and test sources exist, but user consent/revoke, foreground-service/OEM restrictions, process death/recreation, underlying-network handover and battery behavior have not been verified on Android devices.
- **NET-04:** bounded group-scoped Keystore-encrypted SQLite VPN retry queue is source-integrated. Limits are 32 packets, 1,500 bytes per packet, 64 KiB aggregate encoded queue, four total attempts and 15 seconds. Initial dispatch/retry claims are persisted before network I/O; ACK removal is committed before the in-memory row is dropped. Corrupt/unreadable state fails closed. This is short-lived best-effort retransmission, not guaranteed application delivery.

### P1 — DATA-01 offline library/private data

**Present:** content-addressed SHA-256 files, bounded resumable transfer, digest verification before promotion, group-scoped catalogue/blob/tombstone namespaces, versioned persistent revocation tombstones, bounded replay and authenticated directed requests/chunks/ACKs. Catalogue mutation rollback exists for failed AtomicFile commits.

**Present in v16 source integration:** a domain-separated owner-signed private-file grant contract; exact file/group/owner/recipient/device-fingerprint/permission binding; recipient-device-signed approval; bounded, versioned, group-scoped grant persistence over the active encrypted blob runtime; service/UI grant and revoke paths; READ/DOWNLOAD checks at manifest, chunk, completion/recovery and read/export boundaries; public portal filtering and permission-aware catalogue projection.

**Still open:** recipient-level semantic revocation acknowledgements; recipient-side handling/removal of downloaded copies; per-recipient E2E content encryption; encryption of every active membership/receipt/private metadata database; Android Keystore/SQLite instrumentation; key invalidation, restore/corruption/quota and offline-peer convergence on hardware. A revocation does not remotely erase a copy already downloaded.

### UX-01

**Present:** Network, Chat & media, Library, Wallet and Activity workspace sections; per-member persisted group-delivery status and member capability diagnostics are visible; the UI explicitly reports that v7 data plane is OFF and does not infer a missing receipt means a peer is offline.

**Still open:** audit every visible control and permission state; first-run/onboarding/recovery usability; accessibility; capability terminology and store/privacy disclosures; current-release screenshots/help. A full UX acceptance pass has not been completed.

### PAY-01

**Present:** offline voucher records explicitly use non-monetary `MESH-LOCAL-UNIT`; the sender now enforces a persisted device-local daily cap and alert threshold before dispatching signed vouchers. Native SOL transfer prototype is Devnet/MWA oriented.

**Still open:** authoritative balance/issuance, global double-spend reconciliation, final settlement and device tamper resistance; authorization restore/deauthorization and RPC confirmation tests; hard no-mainnet guard and cluster/mint confirmation; build/test/verification of exact escrow program ID/admin authority; double-spend/reconciliation semantics; independent smart-contract audit, dispute/upgrade policy and legal review. No real-money or settlement claim is permitted.

### QA-01 and REL-01

**Present:** immutable action SHA pinning/read-only workflow permissions are source checked; a local offline Kotlin harness and Python SQLite decision-model verifier are included; source/structure/ZIP validators are included.

**Still open:** authentic Gradle wrapper JAR/scripts and Gradle distribution; Android SDK Platform 37/Build Tools; Gradle dependency cache; genuine npm lockfile/cache/dependencies; Cargo.lock and Rust/Anchor toolchain/cache; full CI integration, behavioral web and cross-layer Android tests; production signing material, AAB verification, licensing/branch protection, store privacy/support declarations and release-candidate checks.

### HW-01 and iOS

All 12 physical-device evidence checks remain unrun. They require two/three phones, exact OEM/OS details, BLE/Wi-Fi Direct/Wi-Fi Aware/relay/VPN/DNS/file/voice exercises and performance/battery measurements. iOS remains deferred by the roadmap.

## Organization of the 151 roadmap roles

- `roadmap-scaffold/P0/CORE`: shared Android identity, namespace, persistence and encrypted blob adapters.
- `roadmap-scaffold/P0/SEC-01`: trust onboarding, session/security modules, storage and security tests.
- `roadmap-scaffold/P0/MSG-01`: protocol, capability, sender, receiver, router/service/UI and regression tests.
- `roadmap-scaffold/P1/NET-01..04`: address, DNS, VPN lifecycle, durable retry and packet tests.
- `roadmap-scaffold/P1/DATA-01`, `UX-01`, `PAY-01`, `QA-01`, `REL-01`: private data, interface policy, wallet/escrow, tests/build evidence and release work products.
- `roadmap-scaffold/FEATURES/ISSUE-17..28`: issue-specific policy/state/test roles.
- `roadmap-scaffold/EXTERNAL` and `DEFERRED`: dated evidence templates, owner decisions and iOS deferral records.

Current v17 inventory: 225 registered work products plus `STATUS_REGISTER.csv` (226 files total); 153 Kotlin (97 implementation/support + 56 test sources), 66 Markdown, 3 work-product CSVs plus the status register (4 CSV files total), 2 Rust and 1 TypeScript. Zero-byte files: 0. `ROADMAP_IMPLEMENTATION_STATUS.csv` now contains one row per registered work product. The workspace verifier checks uniqueness, non-empty fields, complete path coverage and byte-for-byte synchronization of `roadmap-scaffold.zip`.

## v14 code and organization corrections

- Removed a duplicate declaration of `EncryptedRoadmapBlobPersistence` in the SEC-01 storage workspace.
- Fixed `MeshIpPacketRouter` constructor parameter ordering so existing trailing-lambda test call sites bind to `deliverPacket`; the production Service uses named arguments.
- Extracted pure DNS response validation and VPN packet-drop rate limiting into `MeshVpnDiagnostics.kt`, separating testable policy from Android `VpnService` lifecycle/socket code.
- Added the extracted helper to the required source verifier and JVM harness.
- Corrected the local compile shim for `android.util.Base64` and added the JUnit `Assert.fail` shim method.
- Rebuilt the full status register: one unique, fully populated row for every roadmap workspace file; added the previously unregistered SEC-01 threat-model document; corrected NET-03 entries; expanded the verifier to reject blank fields, duplicate paths and unregistered files.
- Updated the product plan, detailed engineering checklist, backlog, VPN release test plan, workspace index and status records to distinguish durable bounded retry from the older memory-only implementation.

## Validation actually performed in this offline pass

- `./tools/run_roadmap_jvm_tests.sh`: **95 passed, 0 failed**. These are pure-JVM methods from the roadmap workspace. Android SQLite/Instrumentation classes are excluded; app-router Instrumentation source is compile-only in the harness.
- `python3 tools/verify_roadmap_sql.py`: PASS for source-derived progress aggregation, group isolation, receipt counters, expiry retention and pre-dispatch cancellation predicates. This is a Python SQLite decision-model check, not Android SQLite Instrumentation.
- `python3 tools/verify_source_bundle.py`: PASS for required source paths, critical source invariants and XML/JSON validity.
- `python3 tools/verify_roadmap_workspace.py`: validates all non-empty source work products, unique/populated register rows, Kotlin package isolation, Gradle source-set filters, canonical Rust include and byte-for-byte inner ZIP equality.
- `./tools/run_offline_source_checks.sh`: the aggregate wrapper completed all source/workspace/SQL checks, then exceeded the container command time limit while its final Kotlin harness stage was running. The same final Kotlin harness was run independently and passed 95/0; shell syntax and Python bytecode checks were also run separately and passed. This distinction is recorded in `OFFLINE_VALIDATION_V14_RESULTS.txt`.

### What could not run

`mobile/scripts/verify-offline-bundle.sh` reports **8 missing items and 2 notices**: Gradle executable/wrapper distribution, Gradle Wrapper JAR, Android SDK Platform 37, Android Build Tools 37.x, `package-lock.json`, `node_modules`/npm cache plus lockfile, Gradle dependency cache and `solana/Cargo.lock`; notices are missing Cargo/Rust/Anchor toolchain and Cargo registry cache. Java 21, Node 22.16.0 and npm 10.9.2 are present. A network-free `npm run lint` fails with missing React, lucide-react, Vite/Tailwind and Node type dependencies. Full Android Gradle/Instrumentation, complete Vite build/typecheck, Cargo/Anchor build/test and physical-device validation are therefore **not run**.

Independent cryptographic and smart-contract audits, legal review, production signing, store approval and owner governance decisions are also not performed. These cannot be honestly completed by adding source files.

## Final release blockers and required order

1. Provision authentic offline build toolchains/locks/caches and obtain a clean Android/web/Rust build baseline (QA-01).
2. Select/review the cryptographic session protocol, onboarding/revocation and key lifecycle (SEC-01).
3. Approve an interoperable v7 contract and connect sender snapshot creation, receiver persist-before-receipt, signed receipt transport, sender verification and terminal-state policy (MSG-01).
4. Execute Android SQLite/Keystore/VPN tests and two/three-device mesh, DNS, file, voice and relay tests (NET/HW/DATA).
5. Close private-file ACL/revocation ACK and user disclosures; complete UX acceptance (DATA/UX).
6. Keep financial functions non-monetary/Devnet until exact escrow build, authority verification, independent audit and legal review pass (PAY).
7. Complete licensing, governance, production signing, AAB verification and store requirements (REL).
8. Revisit iOS only after Android architecture and release scope are approved.

**Conclusion:** the roadmap is now comprehensively inventoried, its work locations are populated and organized, local validation defects found in this pass are fixed, and the remaining work is dependency-ordered in one place. The product roadmap is not complete because critical runtime integration, cryptographic review, toolchain builds and physical/external acceptance gates remain open. All work in this archive was local/offline; no push, merge or remote repository change was performed.


## v15 offline source continuation — DATA-01 private-file policy slice

- Added `FileAccessGrant` with a domain-separated owner-signed canonical payload binding content digest, group, owner, recipient, recipient device fingerprint, explicit permissions, issue/expiry, monotonic version and revocation state. The policy checks the signature before persistence and again at authorization time; all request fields must match exactly.
- Added recipient-device-signed `RecipientApproval`, deliberately verified against the recipient identity. It is separate from the owner's authorization grant and cannot authorize access on its own.
- Added bounded, versioned, group-scoped `FilePrivateFileGrantPersistence` over `AtomicBlobPersistence`, with a distinct backing key per group, defensive copies, strict monotonic version replacement, capacity bounds and corrupt/future-format fail-closed behavior.
- Hardened `FileRevocationPersistence` to reject inserts beyond its configured row cap before a write; bounded `DurableRevocationQueue` batch configuration, immutable record snapshots, bounded signature input and acknowledgement validation.
- Added `PrivateFileGrantIntegrationContract.md` that enumerates every live production enforcement point. Source work is intentionally marked not production-wired; the current group-published catalogue and unauthenticated overlay HTTP portal remain public-to-group.
- Local pure-JVM harness: **103 passed, 0 failed**. Product acceptance remains **12/48** and detailed engineering checklist remains **38/84**, because this source slice has not passed Android integration/device gates.


## v16 DATA-01 live source integration (2026-11-29)

- Added an active Android adapter that composes owner grant policy and bounded grant persistence over the current group's encrypted SQLite blob runtime. Compact MeshNet node IDs are deterministically mapped to stable SHA-256 identifiers; public-key/node-ID binding is cryptographically checked before the mapping is trusted.
- Connected service entry points for private publication, owner grant, per-recipient revoke and signed per-request recipient approval. The owner checks the approval against the authenticated outer sender and current stored grant. The prior incorrect owner-as-recipient authorization check was removed.
- Private catalogue rows are installed only after grant verification. Legacy public `~L1Q` cannot serve private items. A missing catalogue row with historical private-grant records fails closed instead of being treated as an unknown public transfer.
- Connected READ/DOWNLOAD authorization to file manifest, each chunk, completion/recovery and completed-file read/export. The unauthenticated HTTP portal excludes private items; service catalogue JSON hides remote entries without current READ/DOWNLOAD grants.
- Removing a locally owned private file creates higher-version owner-signed revocation generations for known recipients before the local blob is deleted. This is not a recipient-level semantic acknowledgement and cannot remotely erase copies already downloaded.
- Added a MainActivity/WebView private-file UI flow. Recipient selection is populated only from the locally ACTIVE roster after P-256 public-key/node-ID verification. Users can select a peer and document for private publication, grant access, or revoke access for a selected peer. The UI discloses that this is application-level READ/DOWNLOAD authorization, not E2E confidentiality, and that downloaded copies cannot be remotely erased. Friendly identity confirmation and authoritative installed-grant state remain open.
- Added deterministic identity-mapping tests (3 methods) and an expanded source-level DATA-01 wiring verifier covering the UI bridge. The complete local pure-JVM roadmap harness passed **106 tests, 0 failures**; this does not compile or execute Android/React platform code. FORWARD/DELETE remain unenforced. Directed frames still use shared group encryption: no per-recipient E2E confidentiality or content-at-rest encryption is claimed.
- Product acceptance remains **12/48 (25.0%)** and engineering checklist remains **38/84 (45.2%)**; source integration does not close Android/device or UX acceptance gates.


## v17 — live app-path wiring (2026-11-29)

- **ISSUE-19:** `MeshForegroundService.sendMessage` and `sendDirectMessage` now require the local device to be ACTIVE in the signed local membership projection, check that the roster key matches the active `MeshDeviceIdentity`, and evaluate `GroupAclAndDirectAcl` before dispatch to the live router. This is local sender-side enforcement; it is not remote owner-authoritative membership, a full moderator system or message edit/delete protocol acceptance.
- **ISSUE-25:** The real offline-wallet send path now verifies the signed outgoing voucher, checks the configured daily cap, fails closed when the local day moves backwards, and atomically persists the voucher journal and daily spending counter before radio enqueue. The Android native bridge exposes settings/status to the Wallet dashboard. Since activity and service hold separate storage objects over the same preferences file, the budget read/configure/commit sequence also uses one process-wide lock to prevent lost updates.
- The new guard reports **28 static source-wiring assertions** across five files. The v17 local pure-JVM roadmap suite completed with **109 passed, 0 failed**; the harness does not compile the Android application classes modified in this milestone.
- Product acceptance remains **12/48 (25.0%)** and the detailed engineering checklist remains **38/84 (45.2%)**. No acceptance gate is closed by static source wiring alone.

### v17 not enabled / not verified

- v7 group packet/receipt transport remains disabled; protocol v6 continues to carry live application messages.
- Per-device E2E/forward secrecy, authoritative membership management, message moderation/edit/delete, global wallet balance/double-spend consensus and final settlement remain incomplete. The local wallet cap is not tamper-proof against a modified/rooted client and is not money.
- Full Android Gradle/Instrumentation, dependency-backed Vite build, Rust/Anchor build and physical multi-device radio tests were not run in this offline environment.


## v18 — authenticated feature connections (2026-11-29)

- **ISSUE-17 authenticated multi-hop routing:** added a canonical signed route advertisement carried over the already-authenticated ephemeral Router path. The app binds the route origin to the ACTIVE roster public key, rejects loops/replays/expired leases, records the physical ingress as the trusted next hop, re-advertises with the local identity, and removes paths when that ingress disconnects. This is a bounded routing control plane; receiver replay watermarks now persist in group-scoped Android SharedPreferences (synchronous commit, fail-closed, 4,096-record bound), and physical multi-hop interoperability remains untested.
- **ISSUE-18 public identity export:** integrated a native Android prompt and file picker that exports a canonical signed public identity proof. PBKDF2-HMAC-SHA256 and AES-256-GCM protect the output. The private Android Keystore key remains non-exportable; the generated file is not a private-key backup or an identity recovery mechanism.
- **ISSUE-22 authorized search and quota:** the native offline-library search now invokes `AuthorizedSearch`, verifies local ACTIVE membership, and checks current READ/DOWNLOAD grants before exposing private rows. The actual publish/download commit paths call `QuotaExpiryAndBackup.canStore` through the service quota guard.
- **Earlier runtime connections retained:** ISSUE-19 sender-side ACL before group/direct message dispatch; ISSUE-25 daily offline spend-cap guard before voucher persistence and radio send; DATA-01 owner-signed private-file grants and recipient approvals across publication, transfer, catalogue and portal boundaries.
- **Validation:** 66 static live-wiring assertions passed; fourteen targeted JVM route/export/route-registry test methods passed. Workspace/SQL/private-file/source-bundle checks are recorded in the accompanying v18 validation report. The attempted full roadmap test suite exceeded the available execution window; therefore the previous v17 result of 109 passed is not represented as a fresh v18 full-suite run. The fourteen v18 targeted methods were compiled and executed separately (11 route/control-plane/identity-export and 3 route-registry methods).
- **Progress:** original 151/151 scaffold paths remain populated; 228 work products are registered; product acceptance remains 12/48 (25.0%) and detailed engineering checklist remains 38/84 (45.2%). These percentages do not increase because source connection does not close Android, device, governance, security-audit or release acceptance gates.

### v18 intentionally not enabled

v7 group data/receipt plane, per-device forward-secret end-to-end sessions, message edit/delete with durable authoritative history, full video transport, group-wide governance/reputation/arbitration, internet gateway relaying, global financial settlement/double-spend consensus, hardware acceptance, independent cryptographic audit, reproducible Android build and production signing remain open. See `ROADMAP_SOURCE_INTEGRATION.md` for the precise prerequisite boundaries; no display-only UI is presented as completed functionality.


## v18 follow-up validation note

- Added explicit regression coverage that a newly-created route control plane cannot replay a route accepted by a prior instance when sharing the durable watermark store, and that failed watermark commits reject routes.
- The service persists watermarks by a SHA-256 digest of group ID, origin, and destination; it bounds records to 4,096 and commits before accepting advertisements.


## v27 remaining-module follow-up (2026-11-30)

The earlier v27 status that listed twelve modules as entirely source-only has been superseded. Ten now have partial signed control-plane adapters and Android service/WebView flows: device recovery, global device revocation/ACK, root identity registry/Sybil cap, signed relay offers and withdrawal, multi-gateway capacity reservation, bilateral settlement consent, receiver usage attestation, chain-finality-gated online settlement ledger, encrypted dispute evidence/party appeals, and persisted arbitration quorum/timeout/replacement rounds.

The offline local-unit wallet remains separate and non-monetary; its Pending/Confirmed/Reversed module is not treated as a global financial ledger. ClusterMintConfirmation is intentionally not applied because the active wallet path performs native SOL Devnet transfers and has no SPL-token instruction path.

All partial statuses are recorded in both implementation registers. This is not a production completion claim: recovery does not restore group memberships or transfer a lost root key, revocation polling is not guaranteed background delivery, multi-gateway allocation has no multi-gateway data plane, receiver receipts are not independently payable, settlement requires an externally configured finalized escrow event, encrypted evidence key distribution is client-side, and arbitration is not a binding ruling. Exact-head CI is pending; physical-device, production, legal, and independent security/financial acceptance remain open.

