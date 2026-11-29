# MeshNet roadmap source integration — v21 (consolidated source status)

**Date:** 2026-11-29. **Mode:** offline source integration; no remote Git operation was performed.


## v25 connection and module disposition addendum (2026-11-29)

The active Android wiring changes and the exact 40 source-only module dispositions are maintained in `meshnet-roadmap-integration-audit-v25.md` and `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`. The active runtime composition now includes network-generation-bound VPN DNS, explicit VPN/foreground-service lifecycle gates, packet MTU/fragment policy, fail-closed address conflict handling, authenticated route-safety policy, WebRTC lifecycle state, Devnet-only native SOL transfer policy and V6 compatibility policy. The status measure is 62/102 connected or release-gated main-source modules; the remaining 40 are not counted as complete and each has a specific safe-boundary or missing-dependency reason.

Per user instruction, final verification commands are held until source and archive assembly are complete. v24 validation results remain historical and are not relabelled as v25 test evidence.

## v21 current-state addendum (2026-11-29)

The v19/v20 sections below are historical; current E2EE source state is recorded in `docs/E2EE_RUNTIME_V21.md` and `meshnet-roadmap-audit-v21.md`. v21 adds a vodozemac 0.11.2 Olm/Megolm JNI source provider and connects it through `MeshE2eeCoordinator`: P-256 device-bound signatures authenticate provider identity/one-time prekeys; direct payloads use Olm; group keys are sent individually through Olm; Megolm epochs bind to the active roster including join-generation sequence; membership changes require rotation; and a protected FIFO outbox prevents a group key being overtaken by ciphertext that depends on it. Private ratchets/inbox/cursor state is committed through the Keystore AES-GCM vault. E2EE remains per-group opt-in and fails closed without legacy/plaintext downgrade.

A governance journal mismatch was found by the full JVM suite and fixed. Appeal commands now accept only `appeal filed` or a SHA-256 evidence reference; arbitrary free-form content remains rejected. The full pure JVM suite reports 124 passed, 0 failed. The local Python infrastructure suite reports 15 passed, 0 failed. 85 live-wiring assertions, 38 private-file assertions, SQL, source-bundle and nested roadmap ZIP parity checks pass.

**Not verified:** the Rust vodozemac JNI crate cannot be built here because Cargo/rustc are absent; Android/Gradle/Keystore instrumentation and physical-device interoperability remain pending. No production security audit is claimed.

## Connected runtime paths

- **MSG-01 experimental v7 group delivery:** `MeshForegroundService.sendMessage` uses v6 by default. Per-group opt-in advertises a signed v7 capability profile. v7 sends require the local device to be ACTIVE and key-matched, a complete/conflict-free membership projection, and a fresh signed profile for every recorded ACTIVE recipient. The sender creates an immutable recipient snapshot and durable SQLite group outbox record before dispatch. Receivers require local opt-in, an ACTIVE/key-bound sender and fresh capability lease; inbound replay/message state is committed before the signed per-member receipt is produced. v7-selected sends fail closed and do not silently downgrade to v6. The existing authenticated v6 ephemeral overlay carries bounded v7 chunks.
- **ISSUE-19 ACL:** group and direct message dispatch checks local ACTIVE membership, exact local key binding and the `GroupAclAndDirectAcl` SEND policy before Router dispatch.
- **ISSUE-20/21/26 policy signals:** proposal, vote, report, appeal, arbitration-signal, endorsement and reputation records are bounded, group-scoped, device-signed commands. They move over the authenticated ephemeral overlay and are stored in an encrypted append-only journal bound to the unlocked group. Duplicate IDs are idempotent; cross-group injection and conflicting ID reuse are rejected. Replication is best-effort; local tallies are advisory and cannot modify membership/authority or finalize disputes.
- **NET-01 routing:** route advertisements bind the origin to an ACTIVE roster key, reject replay/loop/expiry and retain the authenticated ingress as next hop. Persistent replay watermarks are bounded and committed before acceptance; route recomputation is triggered when a peer disconnects.
- **NET-04 VPN retry:** the packet router uses bounded group-scoped encrypted persistence and fails closed on corrupt/unavailable state. This is best-effort short-lived retry, not guaranteed delivery.
- **DATA-01 / ISSUE-22:** owner-signed private-file grants and recipient-signed approvals are checked in publication, manifest, chunk, completion, search, listing and export paths. The unauthenticated portal excludes private items. Local quota guards run before publish/download commits; local group namespaces are isolated.
- **ISSUE-18:** the app can export a signed public device identity proof encrypted with a passphrase; private Android Keystore material is never exported.
- **ISSUE-25:** a device-local daily cap is checked before signed offline voucher persistence/dispatch. The local spend journal and cap state are synchronized across service/activity store instances.

## Explicit security and product boundaries

- The historical v7 shared-key AES-GCM transport remains the default for groups that have not explicitly enabled E2EE. The opt-in E2EE path now uses per-device Olm direct sessions and per-member Megolm group-key delivery through the vodozemac provider. It remains experimental until native/JNI and Android builds, two-or-more-device interoperability, lifecycle/recovery tests and independent cryptographic review pass. Do not infer forward-secrecy or post-compromise guarantees beyond the provider's documented protocol properties without that review.
- Signed group policy events are best-effort replicated; there is no per-member semantic ACK or authoritative owner/manager consensus. Arbitration votes are signals, not binding decisions.
- Durable authoritative message edit/delete/expiry history is not connected to the active chat store. Local sender ACL is not a full remote moderation model.
- The IPv4 mesh is a private intranet/overlay. Public Internet gateway/NAT, provider offers, consent, byte-metered resale, abuse protection and carrier/legal approval are not implemented.
- Offline voucher units are non-monetary local records. The local daily cap does not prevent global double-spend; escrow/settlement is not production deployed, audited or Android-integrated.
- Video-call lifecycle policy is not media transport. Production video session negotiation, codecs, congestion control, relay and hardware acceptance remain open.
- Rust/vodozemac native compilation and JNI linkage, full Android/React builds, Android Keystore/SQLite instrumentation, physical multi-device tests, Docker production deployment, Solana deployment, independent security/financial audits and release approval have not been performed in this workspace.

## Verification commands

Run `infra/scripts/validate-offline.sh` for Python, Kotlin/JCA, E2EE shim compile, source and Compose checks. Run `JAVA_OPTS='-Xmx2g -Xms128m' tools/run_roadmap_jvm_tests.sh` for the large pure-JVM suite. The v21 execution passed 15 Python tests, 124 JVM tests, 85 live feature wiring assertions, 38 private-file checks, E2EE/SQL/source/workspace checks and Compose YAML validation. This is not a full Android/Rust/native build or physical-device test.


## v12 — group delivery evidence UI and bounded cancellation

- `SqliteAtomicGroupOutbox.deliveryProgress(groupId, limit)` exposes the sender-side immutable snapshot and per-recipient receipt state from the real Outbox SQLite database. It derives `QUEUED`, `SENDING`, `PARTIAL`, `DELIVERED_TO_SNAPSHOT`, `EXPIRED`, `CANCELLED` and `FAILED/QUARANTINED` strictly from persisted rows. Unknown receipts remain unconfirmed; online/offline status is not inferred.
- The service bridge publishes the progress list to the local dashboard. The dashboard renders per-recipient receipt levels and evidence counts. It does not show keys or payload content.
- Cancellation is accepted only for an OPEN row with `attempts = 0`. The dispatcher increments attempts before network I/O; once dispatch has been claimed, cancellation is denied to avoid a false promise that in-flight chunks can be recalled.
- The v7 data plane is experimental and opt-in, with durable sender/receiver state and per-member receipts. It is not a release-approved E2E messaging protocol; the shared group key remains in use.


## v13 — encrypted VPN retry persistence

- `AndroidGroupDeliveryRuntime.vpnRetryQueue` is a `GroupScopedEncryptedIpRetryStore` over `SqliteRoadmapBlobPersistence`, the current group's AES-GCM/Keystore-backed SQLite namespace.
- `MeshIpPacketRouter` loads bounded persisted rows at initialization, reconstructing monotonic deadlines from validated wall-clock age. Corrupt/unreadable state prevents router startup; production service will not silently fall back to memory-only retries.
- Initial send and each retry-attempt increment are persisted before sending any fragments. A received ACK is removed from the queue only after the reduced snapshot is committed. Failed persistence leaves the row pending and does not send.
- Queue limits are 32 packets, 1,500 bytes per packet, 15 seconds maximum age and 4 total attempts. The original packet fragment identity, chunk index/count and canonical URL-safe Base64 are revalidated on load.
- This queue is still best-effort IP overlay delivery; expiry/attempt exhaustion drops stale packets and is not end-to-end guaranteed delivery. Android Instrumentation/physical-device process-death tests are still required.


## v16 — DATA-01 private-file source wiring (partial)

- Added `AndroidPrivateFileAccessRuntime` to the active app source. It composes owner-signed `FileAccessGrant`, recipient-signed `RecipientApproval` and `FilePrivateFileGrantPersistence` over `AndroidGroupDeliveryRuntime.blobs`, the existing group-namespaced encrypted SQLite/Android Keystore store. The runtime fails closed when that encrypted store cannot be initialized.
- Bridged the compact URL-safe node ID and the 64-hex policy identifier with `PrivateFileIdentityBinding`. The map is deterministic; it is accepted only after `MeshDeviceIdentity.verifyPublicKeyBinding` proves the encoded P-256 public key derives the actual node ID. Public-key fingerprint is separately hashed.
- Wired private publish/grant/revoke methods and `~L1G` grant receipt. The old public `~L1Q` path refuses private local content; `~L1Q2` carries recipient-signed request approval and owner verification binds it to the authenticated outer origin.
- Wired `MeshFileTransfer` authorization checks at manifest, every incoming chunk, completion/recovery, completed-file listing and read/export boundaries. Grant history prevents a removed private catalogue row from being treated as an unclassified public file. Private items are excluded from the unauthenticated portal and service JSON hides remote private rows after expiry/revocation.
- Removing a local private file writes a newer owner-signed revoked grant generation for recipients whose previous public key still matches, then persists the catalogue tombstone and removes the blob.
- **Remaining:** the UI currently shows truncated node IDs, not user-verified identity labels or a confirmed installed-grant state; only READ/DOWNLOAD are enforced; semantic revoke acknowledgements and durable peer-side approval history are not implemented; other group members still share the outer group key; file content is not per-recipient encrypted at rest or end-to-end; downloaded copies cannot be remotely erased. Android build, SQLite/Keystore instrumentation and physical-device tests remain unrun.
- Added a WebView/native recipient picker populated only from the locally ACTIVE, public-key-bound roster. Private publishing uses a separate document-picker request; owner bridge actions grant and revoke one selected member. Picker cancellation clears its pending recipient. The UI explains the application-level privacy limit and does not claim end-to-end encryption.
- The full local roadmap JVM harness passed **106 tests, 0 failures**. The private-file source guard passed. Android Gradle/Instrumentation, native app compilation, npm build/typecheck and physical-device tests remain unrun.


## v17 — live messaging ACL and offline-wallet budget connection

- `GroupAclAndDirectAcl` is now invoked by the active `MeshForegroundService` before both group broadcast and direct-message dispatch. The service derives the sender and ACTIVE member set from the current signed local membership projection and fails closed if the local device is absent, conflicted, or bound to a different public key. This is sender-side authorization only; it does not create owner-authoritative membership, remote moderation roles, or message edit/delete semantics.
- `BudgetCapsAlertsAndRecovery` is now invoked by `MeshOfflineWalletStore.recordOutgoing`. The user's daily cap and alert threshold are persisted in the existing local wallet preferences. The signed voucher, daily spend day and accumulated spend are committed in one SharedPreferences transaction before radio dispatch, so queued/unacknowledged vouchers still consume the daily allowance. A backwards local clock locks new spending rather than resetting the cap.
- `MainActivity` exposes budget configuration and status via the native bridge; `PhoneWorkspace` lets the user save/enable or disable the cap and displays used/remaining local units and the alert/clock-rollback state. These controls affect the wallet's real voucher-persistence path; they are not mock UI.
- Added `WalletBudgetPolicyTest.kt` and `tools/verify_live_feature_wiring.py`; the latter asserts live service, wallet persistence, bridge and UI connections.
- v17 local tests: **109 pure-JVM tests passed, 0 failed**; 20 live wiring assertions passed; 38 private-file static integration checks passed; roadmap structure and SQL checks passed.
- **Boundaries:** budget settings are local-device controls, not a balance/consensus ledger and not resistant to a compromised or modified device. The v7 group data plane remains gated off. Android/React builds, Android persistence instrumentation, and physical-device tests remain unverified due missing build tools/dependencies.


## v17 — active application-path connections (offline source integration)

- **ISSUE-19 messaging ACL:** `MeshForegroundService.sendMessage` and `sendDirectMessage` now require the local device to be ACTIVE in the signed local group-membership projection, verify that the roster public key matches the current `MeshDeviceIdentity`, and evaluate `GroupAclAndDirectAcl` before dispatch to `MeshRouter`. This is a local sender-side gate; it does not establish owner-authoritative remote membership or implement the full edit/delete/moderation protocol.
- **ISSUE-25 offline wallet budget:** `MeshOfflineWalletStore.recordOutgoing` verifies the signed voucher and checks `BudgetCapsAlertsAndRecovery.maySpend` before atomically persisting the queued voucher with its day/spend counter. The live `MeshForegroundService.sendOfflinePayment` path invokes this commit before creating a radio envelope. Daily cap state is exposed in `MainActivity.runtimeStatusJson` and controlled through the `setOfflineWalletBudget` native bridge and Wallet dashboard controls. Clock rollback fails closed.
- **Cross-instance synchronization:** MainActivity and MeshForegroundService open separate store objects over the same preferences; a companion-level process lock now serializes budget read/configure/commit operations across both instances.
- **Verification:** 109 pure-JVM policy/protocol tests passed; the live-wiring guard checks 20 source assertions; SQL, source-bundle, private-file-integration and workspace checks are run in the v17 validation. These are local source/harness checks, not Android or browser compilation.
- **Not enabled by this change:** v7 group packet/receipt transport, per-device forward-secret E2E, global wallet accounting/settlement, governance, arbitration, anonymous internet relay or any external service that lacks production identity, consent, abuse-control and legal review.


## v18 — authenticated routing, authorized storage and identity export

- **ISSUE-17 authenticated multi-hop route control:** `MeshRouter` now exposes newly received ephemeral control payloads only after the outer device-origin frame signature verifies. The service accepts `~RTE1|` only when the inner route signature binds to the current ACTIVE membership public key and matches the outer sender. It rejects expired/overlong leases, loops, malformed paths and replayed/reordered per-origin/per-destination sequence numbers. Verified paths are stored with the physical ingress peer as the only trusted next hop, re-signed by relays, and removed when that ingress disconnects. Advertisements are bounded to eight nodes and expire after five minutes. Both locally issued sequence counters and received replay watermarks persist in group-scoped Android SharedPreferences. Received watermarks are keyed by a SHA-256 digest of group/origin/destination, committed synchronously before route acceptance, and capped at 4,096 records; read/commit failure rejects the advertisement.
- **ISSUE-18 encrypted public device identity export:** the Network screen opens a native passphrase prompt and document picker. The service signs a canonical record binding the device ID, public P-256 key, fingerprint and 24-hour validity window with the existing Android Keystore identity. The record is protected by PBKDF2-HMAC-SHA256 (310,000 iterations) and AES-256-GCM with random salt/nonce and authenticated format metadata. Only public identity material is exported; the non-exportable Keystore private key is never copied. This is a portable identity proof, not a private-key recovery backup or automatic device re-enrollment.
- **ISSUE-22 authorized offline-library search:** the Android service checks the local device's ACTIVE group membership, evaluates `AuthorizedSearch`, and filters private results through current READ and DOWNLOAD grants before returning them to the PhoneWorkspace search UI.
- **ISSUE-22 storage quota enforcement:** the real `MeshOfflineLibrary.publish` and `completeDownload` write paths invoke the service-provided `QuotaExpiryAndBackup` guard after file size/capacity checks and before committing bytes. The current policy enforces the local device-wide storage bound; renewable owner-issued quota leases and encrypted backup lifecycle are not yet implemented.
- **ISSUE-19 and ISSUE-25 retained:** sender-side group/direct ACL checks still run before Router dispatch; the local daily wallet cap still commits the signed voucher and spend counter before radio enqueue, guarded by a process-wide lock.
- **Verification additions:** `tools/verify_live_feature_wiring.py` now checks 66 source-level integration assertions. Fourteen targeted JVM tests cover route codec/control and encrypted public identity export (including wrong-password and tamper failure). Android compilation/Keystore tests and physical multi-device routing are still unavailable in this offline environment.

### v18 connection limits — deliberately not enabled

- v7 group packet/receipt delivery remains gated off; live app messages continue on v6 until protocol vectors, key negotiation and per-member receipt semantics are approved and tested.
- Message edit/delete history is not connected because the app currently has no durable, authoritatively versioned chat-history store; expiry is not represented as remote deletion.
- Governance, reputation, arbitration and manager replacement remain policy modules only. They require a signed owner/authority model, persistent proposal/report/vote state, anti-Sybil evidence and independent governance rules; exposing local buttons would not constitute trustworthy group-wide governance.
- Internet relay/gateway service is not activated. The local offline IP/VPN path is distinct from forwarding user internet traffic; offers, consent, metering, abuse controls, carrier/legal review and real gateway egress are prerequisites.
- Global settlement, double-spend reconciliation and escrow are not activated. Local `MESH-LOCAL-UNIT` records and device-level spend caps do not create a globally authoritative balance or money movement system.
- Video call lifecycle policy is not proof of video media transport. Existing live voice functionality is separate; no unsupported video feature is advertised.


## v19 integration update (2026-11-29)

- Experimental group delivery is now connected to the service send/receive path. The sender requires local per-group opt-in, a complete conflict-free local membership projection, and a fresh signed v7 capability lease for every snapshotted ACTIVE peer. Receivers require local opt-in, ACTIVE sender membership, key binding and a ready sender lease. No silent v6 downgrade occurs for v7-selected sends.
- This is not a release-approved cryptographic protocol: the inner payload still uses the shared group AES-GCM key. It is not per-device E2E, has no ratchet/forward secrecy, and has not been independently reviewed.
- Governance proposals, votes, reports, appeals, arbitration signals and endorsements now use signed bounded policy commands carried on the authenticated ephemeral overlay and stored in a group-scoped encrypted append-only journal. This is best-effort replication with manual rebroadcast, not guaranteed delivery or global consensus. Local tallies are advisory and cannot mutate authority or membership. Journal writes are group-bound and signature-checked.
- Credential forgetting now clears the experimental per-group delivery opt-in preference namespace together with group credentials and local data.
- The source verifier checks live service/native bridge/dashboard wiring. Android Gradle build, React dependency-backed typecheck, Rust/Anchor build and physical-device tests remain unverified in this offline environment.

---

## v20 infrastructure and v21 E2EE superseding note (2026-11-29)

v20 adds server-side versioned message mutations, server-coordinated immutable group votes, one-time enrollment, PostgreSQL control-plane persistence, one-to-one WebRTC/TURN, restricted metered CONNECT egress and a Devnet finalized escrow event indexer. v21 adds the Olm/Megolm source integration described above and updates offline evidence to 15 Python and 124 JVM passing tests. These are source and local simulation results, not evidence of Docker deployment, Android/native compilation/device acceptance, decentralized governance, full IP/UDP gateway, production settlement or independent cryptographic review. See the v21 audit/validation and E2EE runtime guide.


## v26 source connection addendum (2026-11-29)

The active path now connects the authenticated signed group policy journal to `GroupPolicyFeatureProjection`. The projection re-checks each record's signature and current ACTIVE roster public key, then provides typed report/appeal digest projections, validated endorsements, per-subject reputation scores, and non-binding arbitration vote tallies. It calls the existing `ReportsAppealsAndEvidence`, `EndorsementRecordPolicy`, `AbuseResistantScoring.scoreDetailed`, and `EligibilityAndQuotaPolicy` modules. The independent evidence verifier defaults to deny; a signed allegation is not treated as verified evidence. No owner-device registry, moderator roster, binding role change or binding arbitration decision is enabled.

The private IPv4 path now counts one logical packet after outbound durable-queue acceptance or inbound TUN delivery. `AndroidGroupDeliveryRuntime` owns an `EncryptedOverlayTrafficLedger` using the existing group-encrypted SQLite/Keystore blob persistence. The native status bridge and `PhoneWorkspace` display bounded recent per-peer/day counters. Retries and transport overhead are excluded; counters are diagnostic only and cannot be used for billing or public relay settlement.

`EligibilityAndQuotaPolicy`, `AbuseResistantScoring`, `EndorsementRecord`, `ReportsAppealsAndEvidence`, and `ByteAccurateMetering` were moved from source-only to partial advisory/runtime wiring. Two new main-source adapters (`GroupPolicyFeatureProjection` and `EncryptedOverlayTrafficLedger`) were added. Registers now contain 240 records, retain 151/151 original roadmap slots, and classify 69/104 Kotlin main sources as wired/experimental/release-gated; 35 remain source-only.

No v26 tests, source validators, compiles or builds were run, as requested. This addendum records source composition only; Android runtime, storage behavior, external authority, billing and device acceptance remain unverified.


## v26 continued control-plane/UI wiring (2026-11-29)

The active native app now calls the existing signed `MeshControlPlaneClient` through a dedicated `MeshForegroundService` executor, independent of the E2EE ratchet/maintenance executor. `MainActivity` exposes the operations to `PhoneWorkspace`. Members can create/list proposals and cast one immutable vote against the control plane's frozen ACTIVE-member snapshot. The proposal list includes only the requesting device's own vote (`my_vote`) and does not expose the identities/choices of other voters. `APPROVED` is a stored voting outcome, not an automatic owner-role change, arbitration ruling or payment action.

The group owner can configure/disable the optional gateway quota and explicitly request a one-use short-lived HTTP CONNECT bearer session. The token exists only in the in-memory service status, is removed after expiry, and is invalidated from the UI state whenever quota/enablement changes. The actual gateway remains restricted to HTTP CONNECT TCP ports 80/443; it is not integrated into `MeshVpnService`, does not carry arbitrary IP/UDP and requires a separately deployed/enabled operator profile.

The Wallet UI now exposes read-only lookup of a finalized escrow event by order PDA using the existing signed settlement-status endpoint. This reports an event already ingested by the optional Solana indexer; it does not create transactions, transfer funds, reconcile a global balance or validate all counterparties. The Android message edit/delete UI still does not call the durable server mutation endpoints, and the global settlement reconciliation object is not wired to a global debit/credit ledger.

The initial v26 service/client/API/UI additions did not alter the scaffold main-source inventory. Subsequent call-path review correctly promoted the already-connected signed E2EE message-mutation policy and owner manager lifecycle policy in the status register; the current measure is 72/104 connected/runtime-adapter/experimental/release-gated and 32/104 source-only. **No v26 tests, source validators, compiles or builds were run**, per explicit user instruction. All runtime/deployment and external authority boundaries remain unverified.


## v26 current-state addendum — app-level module connections

This pass additionally wires the existing signed HTTPS control-plane client into the Android group dashboard for frozen-snapshot proposal creation/listing and immutable votes; owner-authorized restricted HTTP CONNECT gateway quota changes and short-lived single-use session credentials; and read-only finalized escrow-event lookup by order PDA. The gateway API serializes quota changes against credential issuance, preserves committed and outstanding reservation floors, expires unclaimed sessions on policy changes, and allows already claimed streams to drain only within their prior cap/expiry.

The E2EE author-message edit/delete policy is also correctly classified as live app integration: PhoneWorkspace author controls call the native bridge and service, `MeshE2eeCoordinator` checks the remote author and revision, signs the mutation, re-encrypts edits with the active Megolm session and persists updated owned-message history in the encrypted state vault. This is opt-in E2EE only; pending offline creates cannot be mutated before server acceptance.

The source register now records 72/104 connected/runtime-adapter/experimental/release-gated main sources and 32/104 source-only; 240 unique work products and 151/151 original roadmap slots are unchanged. This corrects the earlier intermediate v26 count after both the message-mutation and owner-manager paths were reconciled. No v26 tests, validators, compilers or builds were run.


## v26 owner manager lifecycle connection

The owner manager registry and lifecycle actions in the Group screen now count as a live app path: `PhoneWorkspace` → `MainActivity.listGroupManagerRecords/transitionGroupManager` → `MeshForegroundService` → `MeshControlPlaneClient` → owner-signed manager authorization and server transaction. The policy rejects stale generations and the server requires the target's ACTIVE membership; replacement is permitted only after the current manager is suspended and the candidate is an ACTIVE member/arbitrator. Proposal approval is not automatically executed as a role mutation.
