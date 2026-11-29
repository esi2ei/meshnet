# MeshNet — consolidated roadmap audit and completion register (v18)

**Audit date:** 2026-11-29  
**Source baseline:** `meshnet-roadmap-implementation-v17.zip`  
**Execution mode:** offline/local source inspection and local tests only  
**Remote status:** not checked; this ZIP has no Git metadata and no GitHub/GitLab operation was performed.

## Executive assessment

The roadmap has been re-reviewed as one dependency-ordered program. The original `meshnet-roadmap-scaffold.zip` was compared with this package: it contained exactly **151 zero-byte roadmap work slots**; all 151 exact relative paths now exist and are non-empty. `roadmap-scaffold/ORIGINAL_151_SLOT_BASELINE.csv` records these paths and the workspace verifier enforces them. The original **151 implementation roles are populated** and organized: source roles contain Kotlin/Rust/TypeScript work products, test roles contain executable tests, design roles contain specifications, and external roles contain evidence forms. They are not display placeholders. The expanded workspace has **228 registered work products plus its register (229 files total)**, no zero-byte files, and a complete unique per-file status record. It contains 156 Kotlin files (99 implementation/support and 57 test sources). The nested `roadmap-scaffold.zip` is refreshed from the expanded directory and is verified byte-for-byte.

The product is **not roadmap-complete or release-ready**. v18 adds signed multi-hop route-control handling, authorized offline-library search and write-path quota enforcement, plus encrypted public device identity export. It retains v17 sender-side ACL checks and the daily offline-wallet cap. These are source/runtime connections, not release acceptance. The production Android application-data path continues to use protocol v6. The v7 group data/receipt plane remains gated off. P-256 device-origin signing and shared group-key AES-GCM are present, but that is not per-device end-to-end encryption, forward secrecy or a ratchet. The durable group Outbox snapshot primitive and sender-side UI evidence exist, but the live sender does not yet create a v7 snapshot and the production Router/Service do not yet send or verify v7 per-member receipts.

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

### P0 — MSG-01 group delivery

**Present:** transactional MSG-01a persistence writes the original frame, immutable signed recipient snapshot and recipient rows in one `meshnet-outbox.db` transaction; rollback and restart test sources exist. The v6 chat entry points now enforce a local sender-side `GroupAclAndDirectAcl` check against the locally observed ACTIVE membership projection before Router dispatch. Storage-level ACK hardening rechecks authenticated origin and rejects broadcast/group snapshots. Snapshot/receipt chronology checks exist. Capability previews are signed, time-bounded and bound to the active roster, but advertise v6 only. Receiver/replay/receipt adapters, v7 binary codec/chunk prototype, SQLite delivery-progress projection, bounded pre-dispatch cancellation and dashboard visibility are present in the roadmap workspace.

**Still open:** production sender integration must bind a fresh/non-conflicted membership projection to an immutable snapshot and call `enqueueGroupMessage`; receiver validation must commit message/replay state before signing a receipt; per-member receipt transport must be connected to Router/Service and verified by the sender; retry/terminal-state policies need cross-layer and physical-device tests. Generic v6 ACKs must never retire a group broadcast. `allowDataTransfers=false` remains intentional.

### P0 — SEC-01 device/session security

**Present:** P-256 Android Keystore device identity, signed-origin v6 verification, domain-separated signatures, signed membership records, local recipient snapshots, signed receipt ledger, group-scoped membership cursors, AES-GCM blob primitives and a Keystore-backed provider adapter.

**Still open:** select and approve a maintained audited session/group protocol; device onboarding/fingerprint verification/owner approval/revocation/recovery; per-device session keys and ratchets/forward secrecy; secure group-key distribution and rotation; encrypted membership/delivery metadata databases and backup/key-loss semantics; independent cryptographic audit. Shared group-key AES-GCM is not per-device E2E.

### P1 — NET-01 through NET-04

- **NET-01:** canonical IPv4 parsing and collision fail-closed behavior exist. Authenticated collision-aware allocation, leases, deterministic conflict recovery and partition convergence remain open.
- **NET-02:** DNS upstream sockets bind to a selected non-VPN Android Network and validate response transaction identity. Private DNS/captive-portal/network-transition device tests and the TCP fallback decision remain open.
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
