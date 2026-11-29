## v24 source reconciliation — 2026-11-29

Do not reimplement these source-level items without a new regression: DATA-01 now has recipient-specific AES-GCM private content envelopes with Olm-wrapped keys; READ/DOWNLOAD checks at transfer boundaries; a durable per-recipient signed revocation queue with encrypted group persistence, authenticated ACKs, reconnect replay and supersession by newer recipient grants. NET-01 now has group-scoped persistent IPv4 leases, collision-aware local candidate selection and signed device-bound address claims; the router installs a route only after claim verification and persistence. The remote-erasure limit remains: revocation cannot delete copies already downloaded by a peer.

Still open in code/acceptance: connect the 65 tracked main-source modules marked `SOURCE_ADDED_NOT_PRODUCTION_WIRED` where they belong or formally defer them; complete deterministic cross-partition address conflict convergence; run real Android/SQLite/Keystore/JNI builds and tests; validate multi-device/cross-region behavior; and complete web/native/financial/release gates. Current counts and evidence are in `meshnet-roadmap-audit-v24.md` and `meshnet-offline-validation-v24.md`.

# MeshNet unfinished-work backlog

This is the ordered execution register for the incomplete roadmap work in this archive. It does not claim that these tasks have been implemented. Each task has an explicit dependency, expected work product and acceptance evidence. The populated, editable work products for the detailed files live under `roadmap-scaffold/`; an independently verifiable copy of that directory is included as `roadmap-scaffold.zip`.

## v23 source integration hardening (2026-11-29)

This checkpoint supersedes stale source-status statements below where they conflict; older sections remain as historical work sequencing.

- **Group delivery:** the Android sender now invokes `AndroidGroupDeliveryRuntime.sendGroupMessage()` when a group explicitly opts into experimental v7. The receiver accepts v7 data only when local opt-in, a complete current membership projection and the authenticated sender's fresh signed capability are all present. Default behavior remains v6; v7 is experimental and still awaits Android/JNI, multi-device and protocol/security acceptance. Do not recreate the existing single `MeshQueueStore` / `AndroidGroupDeliveryRuntime` persistence path.
- **Session security:** vodozemac 0.11.2 source, JNI bridge, Olm direct sessions, Megolm group distribution, P-256-signed provider/OTK material, roster-bound epochs, encrypted FIFO and Keystore AES-GCM vault are already present. They are not yet proven by a native Android build, hardware interop or independent cryptographic review.
- **Global bridge:** receive-side frame processing now dispatches into the router before committing the durable replay marker. If the marker write fails, the E2EE inbox event is not ACKed; router-level durable dedup makes retry safe. A JVM regression suite covers ordering, duplicate, reject and storage-failure behavior.
- **VPN DNS:** upstream forwarding now requires a validated non-VPN Internet network and fails closed when Android Private DNS is active. A single TCP retry is permitted only for UDP timeout or a valid truncated response, using the same Network and DNS server after revalidation. DNS transaction, question, type and class are checked. The eight focused pure-JVM DNS/bridge tests passed; device behavior remains unverified.
- **Still open:** address collision convergence; per-recipient private content encryption and semantic revoke receipts; Android/Gradle and Rust/JNI builds; process-death/OEM/Private-DNS/captive-portal tests on hardware; multi-region relay tests; production capacity/abuse controls; independent security review and signed release.

## v22 implementation update (2026-11-29)

The experimental global overlay is now connected in Android source. Each device must explicitly opt in while group E2EE and the HTTPS control plane are configured and ready. The bridge accepts only durable Mesh MESSAGE/ACK frames and signed route advertisements, wraps them through Olm (direct) or Megolm (group), validates the decrypted sender/group/ACTIVE membership, maintains a bounded SQLite spool and persistent dedup cache, and maps remote devices to virtual `GLOBAL/<deviceId>` next hops. This gives same-group devices a possible cross-region application relay when they have Internet uplinks; it is not an arbitrary IP/UDP VPN, a cross-ocean radio link or satellite modem support. See `docs/GLOBAL_MESH_BRIDGE_V22.md`.

**Still open:** run Android instrumentation and native Rust/JNI builds; test two or more physical devices, service/process restarts, relay loops, queue pressure, disabled/non-bridge peers, Internet interruption and actual regional/intercontinental paths; perform independent security review and production capacity/abuse testing. Do not mark the global bridge released from source checks alone. The older v21 checkpoint notes below are historical and do not supersede this v22 state.

## v21 implementation update (2026-11-29)

The vodozemac 0.11.2 Olm/Megolm provider is no longer only a candidate: its JNI source, Android coordinator, P-256-signed identity/OTK protocol, per-device Olm direct sessions, per-member Megolm distribution, roster-bound epoch rotation, fail-closed all-member readiness, encrypted FIFO outbox and Keystore AES-GCM state vault are present in the v21 source. The full JVM policy suite is 124/124 and the Python service suite is 15/15. The remaining SEC-01 gates are native Rust/JNI compilation, actual Android/Keystore instrumentation, two-phone interoperability, owner recovery/revocation UX and independent cryptographic audit. Do not mark SEC-01 accepted until those gates pass.

The governance appeal journal now has a bounded non-sensitive state marker (`appeal filed`) and a SHA-256 evidence-reference form; free-form/private evidence is rejected. See `meshnet-roadmap-audit-v21.md` and `meshnet-offline-validation-v21.md`.

## Stage 0 — make verification reproducible (QA-01)

**Why first:** the archive cannot currently build offline, so code changes after this point need a reliable toolchain and test baseline.

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| QA-01A | On a trusted provisioned host, supply authentic Gradle 9.3.1 wrapper scripts/JAR and distribution; do not fabricate binaries. | Trusted toolchain host | `verify-offline-bundle.sh` sees wrapper and distribution; `gradle --offline --version` succeeds. |
| QA-01B | Generate, review and commit a genuine npm lockfile from the exact package manifest; collect npm cache or node_modules only from that lockfile. | Node 22/npm and registry metadata | `npm ci --offline` (or documented cache restore) and `npm run lint` + `npm run build` pass. |
| QA-01C | Provision Android SDK Platform 37, Build Tools 37.x and exact Gradle module cache. | QA-01A | `:app:assembleDebug` and unit tests succeed in `--offline` mode. |
| QA-01D | Provision Rust/Anchor/Cargo and create a reviewed `solana/Cargo.lock`; collect the matching registry/git cache. | Exact Anchor/Cargo manifests | `cargo build --locked --offline` / Anchor tests pass. |
| QA-01E | Add behavioral web tests and Android cross-layer tests; retain reports and exact scope on failure. | QA-01A–C | CI output reports the exact executed tests; regression tests fail on injected errors. |
| QA-01F | Confirm existing immutable action pins and `contents: read` permissions on every workflow edit. | Every CI change | Source audit plus CI run shows only SHA-pinned actions and least privilege. |

**Current status:** SHA-pinned actions and read-only workflow permissions are present. Dependency locks/caches and actual offline builds remain open.

## Stage 1 — P0 security foundation (SEC-01)

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| SEC-01A | Review/finalize the source-derived working draft in `docs/SECURITY_THREAT_MODEL.md` and select/pin a maintained, independently reviewed session/group protocol; evaluate Android integration and interoperability before implementation. `vodozemac` 0.11.2 is now pinned and connected in source through the Olm/Megolm coordinator; the actual native build, device interoperability and independent review are still pending. | QA-01 baseline; protocol review | Approved threat model and protocol decision, versioned wire spec, licence/dependency review and interoperability vectors. |
| SEC-01B | Implement owner/admin or explicit trust onboarding: invitations, public-key fingerprint verification, approval, recovery and revocation. | SEC-01A | Positive and negative tests for unknown/revoked device, key substitution, recovery and restart. |
| SEC-01C | Complete runtime validation of the source-integrated per-device Olm sessions, per-member Megolm key distribution and roster-bound key rotation; verify forward-secrecy properties and recovery on Android hardware. | SEC-01A/B | Two-device cryptographic vectors, replay/downgrade/restart tests and independent review. |
| SEC-01D | Encrypt membership and delivery metadata at rest using Android Keystore-backed keys; define invalidation, backup/restore and migration semantics. | SEC-01A; DATA-01 storage design | Corruption, key loss, backup exclusion/restore and device-migration tests. |
| SEC-01E | Conduct independent cryptographic review of the exact implementation and documented threat model. | SEC-01A–D | Dated report, findings triaged, blockers closed; no source-only substitute. |

**Design artifact added:** `docs/SECURITY_THREAT_MODEL.md` catalogs source-observed assets, trust boundaries, attacker profiles, current controls and open risks. It is a working draft only and requires owner/security review before it becomes an approved threat model.

**Current status at v23:** the pinned vodozemac 0.11.2 provider is source-integrated through the JNI facade and Android coordinator: Olm direct sessions, Megolm group distribution, P-256-signed provider identity/OTKs, active-roster/epoch binding, fail-closed readiness, encrypted FIFO and Keystore AES-256-GCM state persistence exist. These controls are not yet build/device/audit-verified. Owner recovery/revocation UX, reliable native Android builds, two-device interoperability and independent cryptographic review remain open. Membership sync cursors remain group/peer/remote-store scoped; this is not global roster consensus.

## Stage 2 — P0 group delivery runtime (MSG-01)

**Design artifact added:** `docs/PROTOCOL_V7_DESIGN.md` documents the current v6 baseline and a proposed v7 capability/frame/receipt/state-machine contract. It is explicitly a draft and does not close MSG-01B; approval, security review, implementation and interoperability tests are still required.

**Already complete in source:** MSG-01a local persistence transaction: `MeshQueueStore.enqueueGroupMessage` writes encoded frame + immutable signed snapshot + recipient rows into one `meshnet-outbox.db` transaction. The production Android service now invokes the existing `AndroidGroupDeliveryRuntime.sendGroupMessage()` for explicitly opted-in experimental v7 sends; the receiver is gated by fresh signed capability, ACTIVE sender and complete local membership. Default sends remain v6. Do not recreate the ledger or add a second database. Exact Android/JNI, device interoperability and protocol/security acceptance remain open.
**Additional source hardening completed in this archive:** generic directed-ACK recording, validation and retirement now independently reject group snapshots/broadcast frames, even if a stale `directed_targets` row exists. The authenticated ACK origin is passed from Router to SQLite and must match the queued frame destination (or the direct-send intent marker when no frame was queued); directed unicast still requires the exact durable destination. Snapshot timestamps beyond the five-minute future-skew window and signed member receipts predating their message snapshot are rejected. Regression-test source was added; the changed queue, ledger, router and focused test sources passed Kotlin type-shape compilation against temporary Android/SQLite/JUnit/JSON stubs; Android execution remains open. This does not close MSG-01b–g or permit v6 ACKs to retire broadcasts.

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| MSG-01B | Review and finalize the proposed v7 frame binding, capability negotiation, downgrade refusal, replay/idempotency and explicit v6 interoperability in `docs/PROTOCOL_V7_DESIGN.md`; then implement the capability lease and isolated codec. | SEC-01A; QA-01 | Approved versioned spec, deterministic codec/signature/AAD vectors, old/new peer tests and downgrade/replay negatives. |
| MSG-01C | Bind a current complete/non-conflicted local membership projection to an immutable message snapshot and call `enqueueGroupMessage` from the real sender. Fail closed on stale roster or queue saturation without losing drafts. | MSG-01B; membership sync state | Sender integration test proves frame/snapshot/recipient atomicity and stale-roster rejection. |
| MSG-01D | On receiver, validate sender/frame/snapshot, persist message before issuing signed per-member receipt; send receipts through router/service and verify them at sender. | MSG-01B/C; SEC-01B/C | Forgery, non-recipient, key substitution, equivocation, duplicates, process-death and partial delivery tests. |
| MSG-01E | Expose pending/partial/delivered-to-recorded-snapshot/offline/expired/cancelled UI states. Never treat one generic v6 ACK as group completion. | MSG-01C/D | UI/bridge tests and explicit state transition matrix. |
| MSG-01F | Keep broadcast queued until every recorded recipient reaches an allowed terminal policy; document explicit cancellation/expiry separate from success. | MSG-01C/D/E | All-recipient terminal-state tests; offline member reconnect and queue pressure tests. |
| MSG-01G | Validate 2–3+ physical devices including partitions, offline recipients, reconnect, relay and process recreation. | MSG-01B–F; HW-01 | Dated device matrix and redacted logs. |

## Stage 3 — P1 network and VPN (NET-01–NET-04)

**v14 implementation note:** the bounded retry queue is now persisted in the active group's Keystore-encrypted SQLite blob namespace. Initial send/retry claims and ACK removal are committed before corresponding network/memory transitions; the versioned codec and 95 pure-JVM tests pass locally. This closes the source-level persistence subtask only. VPN permission, foreground-service/OEM behavior, real Android process death/reboot, clock changes, relay loss and physical-device stress remain open.


| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| NET-01A | Replace hash-only IPv4 assignment with collision-aware authenticated claims/leases; specify authority, restart, conflicts and partition merge. | SEC-01 trust model | Synthetic collision/malicious-claim/duplicate-ID/churn/split-merge tests. |
| NET-01B | Add deterministic conflict recovery and peer convergence; keep packet delivery fail-closed for ambiguous addresses. | NET-01A | Deterministic-clock and multi-peer convergence results. |
| NET-02A | Implement bounded TCP DNS fallback only for UDP timeout/truncation; fail closed for Private DNS, captive portal and invalid/unvalidated network, and re-check the same Network/resolver before fallback. | Android network policy | Source wiring checks and pure-JVM parser/policy tests pass; Android network transition/captive portal/device evidence remains open. |
| NET-02B | Validate DNS selection and handover on real devices and multiple active networks. | NET-02A; HW-01 | Logs and device matrix for Wi-Fi/cellular/captive portal/private DNS. |
| NET-03A | Test VPN consent/start/stop/revoke, foreground-service rules, process death/recreation and underlying-network handover across supported Android APIs. | QA-01; HW-01 | Instrumentation plus 2+ OEM physical-device evidence. |
| NET-03B | Define service recovery and notification policy for simultaneous radio loss and VPN disconnection. | NET-03A | Lifecycle transition tests, no leaked TUN or service resources. |
| NET-04A | Extend packet tests for reordering, conflicting fragment duplicates, incomplete assembly expiry, route loops and sender abuse. | Existing bounded retry/ACK source | Android instrumentation pass with deterministic fault injection. |
| NET-04B | Validate retry queue pressure, service reset loss semantics, relay churn and sustained packet loss. | NET-04A; NET-03A; HW-01 | Device stress logs and measured loss/recovery. |
| NET-04C | Measure latency, throughput, CPU, memory and battery with three physical devices. | NET-01/03/04; HW-01 | Dated measurement report with methods and raw summaries. |


**v22 global overlay implementation note:** source integration adds `MeshGlobalBridge`, a 256-entry/2 MiB per-group durable queue, a bounded 8,192-entry replay cache, signed route advertisement transport over E2EE events, explicit per-device opt-in and `GLOBAL/<deviceId>` routing. This is an application relay over the configured HTTPS control plane, not a general IP/UDP tunnel or independent undersea/radio network.

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| NET-05A | Build and run Android instrumentation for bridge envelopes, queue migration/restart, route expiry, deduplication and E2EE inbox processing. | QA-01; SEC-01 | API 37 instrumentation report; migration from database v13 and restart tests. |
| NET-05B | Validate 2+ physical devices in same ACTIVE group over different ISP/cellular/Wi-Fi paths; test local-to-global-to-local delivery, direct routing, receipt, partitions and replay. | NET-05A; HW-01 | Reproducible multi-device matrix and redacted logs from actual independent uplinks. |
| NET-05C | Measure control-plane event throughput, per-group storage/retention, retry behavior, abuse/rate-limit handling and operational capacity. | NET-05B; production stack | Load/retention report, server-side quotas and abuse controls. |
| NET-05D | Decide whether and how to add a supported satellite/uplink capability; do not assume Android app access to modem-specific APIs. | NET-05B; platform/vendor review | Documented hardware/API support and tested fallback path, or explicit deferral. |

**Current status at v23:** canonical IPv4 parsing, bounded group-scoped encrypted SQLite retry/ACK/dedup and source-level boundary/fragment tests are present. The VPN DNS path now requires a validated non-VPN uplink, refuses raw port-53 forwarding while Private DNS is active, and allows one TCP retry only for timeout/truncation on the same still-current Network and resolver. NET-01 address collision allocation/convergence, Android Instrumentation, sender-flood/assembly-exhaustion, process lifecycle/OEM and physical performance evidence remain open.

## Stage 4 — P1 private data and library (DATA-01)

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| DATA-01A | Define private-file owner/recipient authorization and enforce access at discovery, request, manifest, chunk and export boundaries. | SEC-01 identity/session model | Unauthorized peer tests; no access solely from a content ID or group membership. |
| DATA-01B | Encrypt private metadata, membership and receipt stores with Keystore-backed keys; define backup, invalidation, restore and migration. | SEC-01A/D | Key invalidation, corruption, restore and device-transfer tests. |
| DATA-01C | Add durable revocation/unpublish queue with per-peer acknowledgements and retry on reconnect; specify user-visible recipient deletion semantics. | DATA-01A/B | Offline peer reconnect test; no false claim that downloaded copies are remotely erased. |
| DATA-01D | Test interrupted transfer, crash recovery, quota pressure, malicious catalogue records and relay changes on physical devices. | DATA-01A–C; HW-01 | Test evidence, hashes, quota records and device matrix. |

**Current status:** authenticated directed requests/chunks/ACKs exist. Offline-library removal now persists generation-bound revocation tombstones, replays them in bounded ephemeral batches on reconnect, preserves v1 fallback and prevents stale revocation from deleting a republished generation. A follow-up source correction now requires an explicit group ID in `MeshOfflineLibrary`, stores catalogue/blob/revocation state beneath a SHA-256-derived group namespace, restores the active namespace only from the saved encrypted credential, detaches the previous namespace on credential change and clears all namespaces on explicit credential forgetting. Stale advertisements are rejected as `false` while malformed/future claims remain errors. Publication, remote-advertisement and pending/download catalogue mutations now snapshot/rollback in-memory state on failed AtomicFile commits and remove newly unindexed blobs; fault-injection test source covers publication, pending-state and download-promotion failures. Group switching also clears previous-group membership history/cursors and explicit credential forgetting clears all history/quarantine and rotates the store ID. v16 connects owner-signed grants, recipient-signed download approvals and encrypted group-scoped grant persistence to active service/catalogue/transfer/portal source paths. READ/DOWNLOAD are enforced in source; the native/WebView UI now offers recipient selection, private publish and per-recipient grant/revoke actions. Human-readable identity confirmation, semantic revoke ACK/retry, FORWARD/DELETE enforcement, E2E per-recipient content encryption, Android/device tests and downloaded-copy policy remain open.

## Stage 5 — UX, companion, and feature traceability

| ID | Work | Depends on | Exit evidence |
|---|---|---|---|
| UX-01A | Audit every visible control for real action, permission denial, busy/loading, error, empty and recovery states. | Relevant feature APIs | Control-by-control audit with test case and screenshot. |
| UX-01B | Audit accessibility, text scaling, keyboard, focus, contrast and touch targets. | UX-01A | Accessibility report and remediation evidence. |
| UX-01C | Correct all terms for offline intranet vs Internet, queued vs delivered, local-unit voucher vs money, Devnet vs mainnet, prototype vs escrow. | Product capability inventory | Copy audit and automated assertions for unsafe claims. |
| UX-01D | Review local companion binding/authentication and data/spending/resource controls. | SEC-01 and PAY-01 threat model | Security review and negative tests. |
| UX-01E | First-run onboarding, identity recovery, export/recovery and in-app help/screenshots. | SEC-01B; DATA-01 | First-time user test and release evidence. |
| TRACE-01 | Map every issue #17–#28 acceptance requirement to code, test, CI, device or external evidence. | Stages 1–5 | Updated acceptance matrix; no issue closed on source presence alone. |

## Stage 6 — remaining product issues #20–#26

These are separate feature tracks and should not be conflated with core transport completion:

- **#20 Governance:** deterministic eligibility/quota/voting/quorum/tie-break; manager suspension/replacement; Sybil resistance; auditable decisions; abuse tests.
- **#21 Reputation:** verifiable endorsements; abuse-resistant score/decay; reports/evidence/right of response/appeals; privacy, Sybil and collusion protections.
- **#22 Distributed storage/search:** private encrypted content/metadata; authorized search; multi-hop bounds; quotas/expiry/backup; crash recovery and abuse tests.
- **#23 Internet sharing:** explicit provider offers and consent; byte-accurate application-payload metering; relay splits and gateway isolation; legal/carrier review. Current VPN is not an Internet gateway/NAT.
- **#24 Fair settlement:** measure bytes/digest at receiver acceptance; dual-signature receipt exchange; idempotent wallet reconciliation; no double billing under crash/retry; independent review.
- **#25 Offline wallet:** non-monetary vouchers remain explicitly non-spendable; add budgets/caps/alerts, pending/confirmed/reversed records, double-spend reconciliation and recovery only with a defined trusted ledger.
- **#26 Arbitration:** eligibility/selection, quorum/timeouts/replacement, evidence privacy, conflict/collusion controls, appeal and deterministic dispute outcomes.

Each track needs a separate product specification, privacy/threat model, implementation, adversarial tests and explicit release gate. Keep financial functions Devnet/test-only until audits and legal approvals pass.

## Stage 7 — external evidence and release (HW-01 / REL-01 / PAY-01 / SEC-01)

- Two-device BLE/GATT and Wi-Fi Direct/Aware interoperability.
- Three-device relay, offline recipient, route loss, packet loss/reorder, process death and reconnection.
- VPN/DNS handover, permissions, foreground service and OEM background behavior.
- File resume/integrity/quota, voice/audio focus, battery/CPU/memory/throughput measurements.
- Independent cryptographic review and independent smart-contract audit.
- Owner-selected license; owner-managed signing material outside the repository; signed AAB/certificate; privacy/store/support/legal disclosures; branch protection/review policy.

These cannot be closed by empty placeholders, static source inspection or emulator CI alone.

## Deferred

- **IOS-01:** intentionally deferred until Android networking, security and release scope are accepted. Do not create an iOS code branch from this scaffold.


### DATA-01 remaining work after offline-library hardening

- **Implemented:** group-ID-derived storage namespaces; versioned owner/generation-bound revocation tombstones; bounded reconnect replay; v1 fallback; stale-generation suppression.
- **Still open:** per-peer durable revocation ACKs and delivery receipts; encryption at rest/key wrapping; secure deletion policy when forgetting a group; private-file ACLs and recipient policy for already-downloaded copies; Android multi-device offline/online convergence tests.


**Follow-up correction (2026-11-29):** the earlier v3 audit described group namespace isolation as implemented, but the constructor still used an unscoped root and the helper was unused. The current source now wires the group ID through the constructor and service lifecycle, and tests the isolation/credential-forget behavior. Do not treat the v3 claim as evidence for the corrected implementation; use the current source and tests.


**Persistence failure hardening (2026-11-29):** publication/catalogue mutations that use the transactional helper now restore the prior in-memory snapshot when the AtomicFile write fails and remove unindexed blobs. Full on-device AtomicFile failure injection and process-death recovery remain to be run when the Android test environment is provisioned.


## 2026-11-29 — roadmap work-product population

The 151 registered roadmap files are no longer empty. Kotlin work products are grouped by workstream and package-isolated under `com.meshnet.app.roadmap`; implementation modules are included in Android `main`, while `*Test.kt` and `tests/` sources are included only in `androidTest`. Shared helpers were added for atomic file persistence, AES-GCM authenticated blobs, AndroidKeyStore key acquisition, durable replay/capability/downgrade state, signed device revocation and address leases. Issue 17–28 code slots now contain bounded policy/state modules and regression tests; legal, signing, hardware and audit artifacts are populated as evidence forms and remain `NOT RUN`/`NOT STARTED`.

The v7 code remains isolated and is not wired into the live v6 Router/Service. Its binary frame prototype differs from the JSON outer-envelope proposal; no interoperability is claimed. Product acceptance percentages have therefore not been increased merely because source modules exist.


## 2026-11-29 — receiver transaction and receipt retry


The v7 workspace now has `FileGroupInboundStore`, which encrypts the received payload and atomically persists the message, signed snapshot and replay key. Router processing verifies membership and body hash, then commits before receipt emission. Duplicate frames still trigger receipt recovery, covering a crash after message commit but before receipt dispatch. Receipt IDs are deterministic; `FileReceiptDispatchOutbox` retains exact signed bytes and a sent marker so retries are idempotent. `FileReceiptStateStore` atomically records receipt replay/equivocation and monotonic per-member progress. These are bounded file-backed prototypes; the production adapter must use the existing shared SQLite Outbox database and proper retention policy.


## v10 — signed capability preview and fail-closed data gate (2026-11-29)

**Implemented in source:** `V7CapabilityAnnouncement` signs group/member/public-key/version/features/issue/expiry/nonce fields. The active `MeshForegroundService` configures runtime transport callbacks against `MeshRouter.sendEphemeral` / `sendEphemeralTo`, advertises only v6 plus a preview-disabled feature marker, and accepts peer leases only when the outer origin matches an ACTIVE local roster key and the inner signature verifies. `FileCapabilityLeaseStore` now persists an issue-time watermark, upgrades its own format from v1 to v2, rejects stale replay and prunes expired leases.

**Fail-closed boundary:** service data ingestion explicitly passes `allowDataTransfers=false`; v7 group packet and receipt chunks are not activated. The capability preview is not a mutual v7 negotiation and never claims `V7_READY`. The live chat composer remains v6. Android build, instrumentation, cross-language interoperability, per-device E2E and hardware validation remain open.

**Validation in this offline environment:** 145 roadmap Kotlin source/test files compiled against temporary Android/SQLite/JUnit API shims; 73 pure-JVM test methods passed using a local reflection runner. The workspace/source validators passed after the nested archive was refreshed. This is not an Android Gradle or Android Instrumentation result.


## v11 — current-group capability inventory

- **Implemented for diagnostics:** ACTIVE-roster capability status is projected from locally observed, signed, short-lived capability leases and surfaced in the Android dashboard.
- **Not implemented by this display:** mutual v7 negotiation, message authorization, v7 transport enablement, message delivery or receipt confirmation. The UI and service keep the v7 data plane OFF.
- **Validation:** four targeted JVM tests cover unknown, v6-only, expired, and future v7-ready projections, including the invariant that even a v7-ready diagnostic does not enable the data plane. Full Android/Web/Solana builds remain blocked by missing offline toolchains/caches.


## v12 — durable delivery evidence and safe pre-dispatch cancellation (2026-11-29)

- Added a group-scoped SQLite progress projection over the immutable v7 sender snapshot and per-member receipt rows. It reports queued, sending, partial, complete-to-snapshot, expired, cancelled or quarantined states from committed evidence only. Missing receipts are never labelled as offline.
- Added explicit cancellation only while a message is still OPEN and has zero dispatch attempts. This makes cancellation race-safe with the dispatcher: a successful dispatch claim increments `attempts` before network I/O; after that, cancellation is rejected rather than promising to retract in-flight chunks.
- Added Android service JSON and a local WebView bridge for read-only per-recipient evidence, plus a dashboard panel. The UI only offers cancellation for an undispatched queued record.
- Added Android SQLite regression source for queue/progress/cancel, cancellation-versus-dispatch race, and completed receipt aggregation; added pure-JVM projection tests for truthful status wording and impossible counters. Android Instrumentation remains NOT RUN in this environment.
- This closes a source/UI portion of MSG-01E and the pre-dispatch portion of MSG-01F only. It does not activate the v7 data plane, establish peer liveness, or permit cancellation after dispatch has begun. Product acceptance counts are unchanged.


## v13 — encrypted durable VPN packet retry queue (2026-11-29)

- Added `EncryptedRoadmapBlobPersistence` marker; the production `SqliteRoadmapBlobPersistence` implements it and encrypts the blob with the current group's Android Keystore AES-GCM key and namespace-bound AAD.
- Added `GroupScopedEncryptedIpRetryStore` with a strict versioned binary codec, canonical Base64 fragment validation bound to packet ID/index/count, 32-packet cap, 1,500-byte packet cap, 15-second age bound, four attempts and bounded retry deadlines. Corrupt/unreadable/future-clock queue state fails closed; expired rows are pruned and the cleaned queue committed.
- The active Android group runtime now owns the queue. `MeshIpPacketRouter` restores rows when the VPN overlay starts, commits a new packet and retry-attempt update before network I/O, and commits ACK removal before dropping the in-memory row. If persistence fails, it does not start a new send or retry.
- Production VPN startup now refuses a memory-only retry queue when the current group's encrypted runtime is unavailable. VPN stop reports preserved encrypted pending rows and their short expiry window; a credential reset clears the group-scoped blob through the existing namespace cleanup.
- Added pure JVM codec tests plus an Android Instrumentation source that simulates sender process recreation, duplicate-safe receiver behavior and durable ACK removal. Physical Android process-death/BLE/Wi-Fi validation remains open.
- This is a partial NET-03 reliability milestone, not a guarantee of VPN packet delivery. Product acceptance ratios do not increase until Android instrumentation and physical network tests pass.


## DATA-01 v16 partial live source integration

Owner-signed grants, recipient-signed download approvals and encrypted group-scoped grant persistence are now wired in source to active service methods, private catalogue handling, READ/DOWNLOAD transfer enforcement, and HTTP portal filtering. Removing a local private file generates signed revocation generations for known recipients. The Android bridge and WebView UI now support verified ACTIVE-recipient selection, private publish, per-recipient grant and revoke controls. Remaining: friendly identity confirmation and authoritative grant state, semantic revocation acknowledgements, approval audit history, deciding FORWARD/DELETE semantics, per-recipient E2E content privacy if required, Android Gradle/SQLite/Keystore tests, multi-device tests and downloaded-copy disclosures. Do not mark the product acceptance item complete until those gates pass. See `roadmap-scaffold/P1/DATA-01/integration/PrivateFileGrantLiveWiringAudit.md`.
