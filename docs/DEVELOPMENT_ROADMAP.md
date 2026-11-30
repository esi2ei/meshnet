> **Current-state notice (2026-11-30):** This file preserves detailed product requirements and historical execution notes. The active unfinished-work queue is `ROADMAP_BACKLOG.md`; current source/module dispositions remain in `ROADMAP_AUDIT.md` and `meshnet-roadmap-integration-audit-v27.md`. The current `main` head is `5e367eef2ecfb4bb8d404a60c8ef599eb3973686` (PR #64 receiver replay persistence, PR #66 capacity test, PR #71 TUN ACK integrity). PR #71 is the latest runtime integration: receiver ACK/completion now requires successful TUN write/flush. Exact-head PR #71 CI #621 passed **457 Android API 36 tests (0 failed, 0 skipped)**; Node 22, offline validation, APK/signature/checksum and native E2EE #296 passed. Post-merge main CI #622 and native #297 were still running at this snapshot. Historical percentages and older "not run" statements below are dated snapshots, not current claims. Physical-device, OEM/radio, independent security-review and release gates remain open.

# MeshNet development roadmap

## Latest verified mainline delta — PR #60, #61, #63, #64, #65, #66, #68 and #71 (2026-11-30)

PR #60 (`6555b75f213d5664967b3720fe354d83b1734119`) added Android WebView/settings recovery, safer foreground startup and store initialization, group-switch rollback, durable v6 replay-marker ordering, and E2EE vault generation fencing.

PR #61 (`4f7372462461afb1d93482747b7f684d4d7d4786`) corrected v7 delivery evidence retention. The active service runtime uses `v7_group_*` tables with a 2,000-message cap, 512 recipients per immutable snapshot and 100,000 total recipient rows. Its automatic 90-day pruning now applies only to fully delivered `COMPLETE` and pre-dispatch `CANCELLED` rows. `EXPIRED` (including partial delivery) and `QUARANTINED` rows and their signed evidence remain. The separate legacy `MeshGroupDeliveryLedger` / `delivery_*` tables still exist with 6,000/250,000/250,000 limits but are not instantiated by the current foreground service. Export/restore, capacity-warning UX and explicit evidence deletion are still unimplemented; v7 stays opt-in/experimental.

**Exact validation:** PR #61 candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` passed MeshNet CI #581, including Android API 36 instrumentation (**448/448, 0 failed, 0 skipped**), Node 22 typecheck/production build, and offline infrastructure/roadmap validation. Native E2EE #260 passed. Main native E2EE #261 also passed on the merge commit. The emulator initially logged ADB/console startup retries but recovered and completed the entire suite. This is not physical-device evidence.

PR #63 was a documentation-only tracker/roadmap reconciliation and merged as `9f571cd6abb7826bd3f6ab63fe7a03fe6cb9267c`.

PR #65 was a documentation-only follow-up after the VPN replay change. It refreshed the audit, backlog and issue-triage snapshot; exact-head MeshNet CI #604 and native E2EE #279 passed. PR #66 adds only an Android instrumentation regression for the receiver replay-ledger capacity boundary; exact-head CI #605 passed 455 API 36 tests (0 failed, 0 skipped), and native E2EE #280 passed. PR #68 completed the six-document NET-03/persistence reconciliation; its exact-head MeshNet CI #611 and native E2EE #286 passed. PR #71 then fixed the false-ACK path on TUN write failure; exact-head CI #621 passed 457 API 36 tests (0 failed, 0 skipped) and native E2EE #296 passed.

**PR #64 — receiver-side VPN packet replay persistence:** The active router now persists recent `(sourceNodeId, packetId)` completion records in a separate group-scoped authenticated-encrypted blob via the existing `SqliteRoadmapBlobPersistence`/`MeshQueueStore` owner. The ledger is capped at 512 records with a 60-second TTL; it is restored after receiver restart and duplicate fragments are re-ACKed without redelivery. ACK is sent only after the replay marker is committed. Corrupt/unreadable blobs and SQLite presence-query failures fail closed; at capacity the receiver refuses to deliver or ACK a new packet without evicting live IDs; this is receiver-side fail-closed refusal, not TUN-read backpressure. The sender retry queue and wire protocol were unchanged.

Exact-head PR #64 CI #601 passed **454 API 36 instrumentation tests (0 failed, 0 skipped)**, Node 22 typecheck/production build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks. Native E2EE #277 passed. Post-merge main CI #603 and native E2EE #278 both passed. PR #65 docs-only CI #604 and native E2EE #279 passed; PR #66 test-only CI #605 and native E2EE #280 passed. Post-merge main CI #608 and native E2EE #283 were still running when this snapshot was prepared.

This remains at-least-once delivery, not exactly-once: a process crash after a TUN write but before the durable completion marker commits can still result in redelivery. Full-ledger capacity/performance, real BLE/Wi-Fi/VPN process-death tests and physical-device/OEM behavior remain open.

## PR #71 — ACK only after successful TUN delivery (2026-11-30)

PR #71 was merged into `main` as `5e367eef2ecfb4bb8d404a60c8ef599eb3973686`. The receiver callback now returns an explicit Boolean TUN-acceptance result across `MeshIpPacketRouter`, `MeshForegroundService` and `MeshVpnService`. The VPN writer reports success only after `write()` and `flush()` complete. A missing listener/output stream, failed write/flush or callback exception returns false; in that case the receiver does not persist the completed-packet replay marker and does not ACK, allowing the sender's existing bounded retry to continue. Local loopback and generated DNS responses also propagate write failure. Output-stream close is serialized against writes.

**Exact validation:** PR #71 exact-head MeshNet CI #621 passed **457 Android API 36 instrumentation tests (0 failed, 0 skipped)**. Node 22 typecheck/production build, offline infrastructure/roadmap validation, debug APK build/signature/checksum and native ABI checks passed; native E2EE #296 passed. The earlier candidate #620 had two failures in existing DNS behavior tests; this was corrected by preserving the previous "query consumed" return semantics for malformed/unanswerable DNS queries while still propagating actual TUN write failure. The final exact-head suite passed all 457 tests.

A successful file-descriptor write establishes acceptance by the local TUN interface only; it does not prove that the destination application consumed the packet. A crash after a successful TUN write but before the durable completion-marker commit can still cause redelivery. Delivery remains at-least-once, not exactly-once. TUN read-level backpressure, per-destination fairness and physical-device/OEM validation remain open under NET-03 / issue #32.

## Historical audited progress snapshot — v23 (2026-11-29)

- Last formally reconciled progress baseline: detailed engineering **38/84 (45.2%)** and product acceptance **12/48 (25.0%)**. These percentages have not been re-scored in v23; they are not claims of complete source coverage or release readiness.
- New focused pure-JVM regression tests: **8 passed, 0 failed** for global-bridge inbox ordering/retry and DNS wire validation. Existing Python source validators passed: 17 bridge checks, 85 live-feature wiring assertions, 38 private-file assertions, 21 E2EE assertions, plus roadmap/SQL/source-bundle checks.
- The experimental Android v7 sender/receiver path is source-connected behind explicit per-group opt-in, fresh signed peer capability and a complete local membership projection. v6 remains the default; v7 is not release-approved.
- VPN DNS now requires a validated non-VPN network, refuses raw DNS while Android Private DNS is active, and permits one same-network/same-resolver TCP fallback only for timeout or truncation.
- At the 2026-11-29 v23 snapshot, full Android Gradle/JNI compilation, Rust native build and Android SQLite/Keystore instrumentation had not been run in that environment. PR #64 exact-head CI #601 later established Android API 36 emulator, APK and native Rust/Android ABI evidence for the VPN replay change; this does not establish physical-device/multi-region behavior or release readiness.


This document is the working source of truth for the completion branch. It distinguishes code present in main, CI-verified behavior, work in progress, and gates requiring physical devices or independent reviewers.

## Branch and delivery policy

- Recorded stable baseline: main after PR #47 at `0c93cfc0500fe751efc52c12d642c9c051f1c74b` (2026-11-29; includes the PR #46 crash-resumable paged membership synchronization). This is historical archive metadata, not a live remote check.
- Trial artifact only: release/trial-apk (PR #15). Do not put feature work on this branch.
- PR #46 on `work/membership-sync-pagination` is merged as `54765162ad7970de843c1c608268ac3cd5098dc2` after exact-head CI run #294 passed. The full Android product completion scope remains broader; continue the dependency-ordered roadmap without treating this merge as proof that unrelated product areas are finished.
- Keep future changes reviewable in dependency-ordered PRs with exact-head checks; never merge automatically or bypass required repository controls.
- Never mark a physical-device, cryptographic-audit, smart-contract-audit, or store-release gate complete based only on emulator CI.

## Status vocabulary

- **Implemented**: source code is present.
- **CI-verified**: the corresponding build/test passed in GitHub Actions.
- **Device validation required**: must be exercised on physical Android hardware.
- **External gate**: requires an independent audit, owner-provided credentials, legal/store decision, or deployment evidence.
- **Not implemented**: do not advertise as available.

## Latest offline source audit (2026-11-29)

`ROADMAP_AUDIT.md` is the archive-level reconciliation of source, tests, build files and this roadmap. It supersedes older point-in-time notes wherever they conflict. MSG-01a (single Outbox transaction for frame + immutable snapshot + recipient rows) and paged crash-resumable membership synchronization are present. The service now sends/accepts signed capability previews and supports an experimental v7 application path when per-group opt-in, complete local membership and fresh signed peer profiles are present. v6 remains the default; v7 payloads still use a shared group key and are not release-approved E2E. The audit is offline; GitHub PR/branch state is not revalidated.

## Baseline already in main

| Area | Source status | Verified boundary |
|---|---|---|
| Android app and embedded offline dashboard | Implemented | CI builds debug APK and web bundle |
| BLE/GATT, Wi-Fi Direct, Wi-Fi Aware transports | Implemented | Emulator tests do not validate real radios or OEM behavior |
| Protocol v6 signed device-origin identity | Implemented | P-256 Android Keystore identity and signed plaintext digest; group encryption still uses a shared AES-GCM key |
| Directed messages and destination-bound receipts | Implemented | Does not establish every-member group delivery or offline-member delivery |
| Offline content library | Implemented | Explicit publication, content addressing and SHA-256 verification; current sharing is group-visible |
| Private IPv4 overlay / VPN / DNS / HTTP portal | Implemented | Android user consent required; local 100.64.0.0/10 only; not public Internet access |
| Solana wallet | Prototype | Devnet wallet authorization and native SOL transfer; no production USDC or escrow settlement |
| Escrow program | Source prototype | Not built, tested, deployed or audited; no real funds |
| iOS client | Not implemented | Deliberately deferred |

## Active completion work

### NET-01 — Address lifecycle and neighbor convergence

- [x] Expire remote overlay address records after a bounded TTL.
- [x] Refresh node announcements periodically while the VPN is active.
- [x] Add deterministic-clock test for expiry and relearning.
- [ ] Verify three-node convergence, duplicate addresses and peer churn on real phones.
- [ ] Add evidence for route recovery after relay loss/reconnect.

### NET-02 — DNS upstream correctness

- [x] Bind upstream UDP DNS socket to the selected non-VPN Android Network.
- [x] Connect the socket to a validated non-VPN Android Network and its configured DNS server.
- [x] Fail closed while Android Private DNS is active; unvalidated/captive-portal networks are not used.
- [x] Validate transaction ID, response/opcode flags and exact question name/type/class.
- [x] Add one bounded TCP fallback for UDP timeout or a valid truncated response; revalidate the same Network and resolver before retry.
- [x] Add pure-JVM regression tests for exact DNS question, malformed/compressed question, response flags and truncation policy.
- [ ] Validate Private DNS/captive-portal behavior and network transitions on physical OEM devices; static source and JVM tests are not OS behavior evidence.

### NET-03 — VPN lifecycle and failure handling

- [ ] Verify user consent, start/stop, revoke, service death and process recreation on Android 8–16.
- [ ] Verify behavior when the underlying network changes while the TUN remains active.
- [ ] Ensure notification and foreground-service eligibility on supported Android versions.
- [ ] Test simultaneous radio loss and VPN service disconnection.
- [ ] Measure battery usage and background restrictions across OEM builds.

### NET-04 — Packet plane reliability and limits

- [x] Add instrumentation regression source for 1-byte, MTU-1, MTU, oversized, malformed-header, invalid-checksum and truncated DNS/UDP packet boundaries.
- [x] Execute the packet-boundary and VPN instrumentation suite on Android API 36 emulator; PR #64 exact-head CI #601 completed **454 tests, 0 failed, 0 skipped**. This is emulator evidence; additional API/OEM and physical-device coverage remains open.
- [x] Add bounded packet retry/ACK, duplicate suppression, expiry and queue back-pressure; retry work is capped per service tick.
- [x] Persist pending outbound packets through the active group's Android Keystore AES-GCM SQLite blob namespace, committing initial send/retry claims before network I/O and ACK removal before dropping in-memory state.
- [x] Persist receiver-side completed `(sourceNodeId, packetId)` IDs in a separate group-scoped encrypted blob (512 records / 60 seconds); restore after restart and suppress duplicate delivery while allowing ACK recovery.
- [x] Validate the durable queue with a versioned codec, per-packet/aggregate bounds, fragment binding, canonical unpadded Base64, duplicate-ID rejection and fail-closed corruption/write handling.
- [x] Add receiver replay-ledger codec/expiry/corruption tests, both-sides restart coverage, ACK-withheld-on-write-failure coverage, and SQLite presence/read failure tests; exact-head API 36 instrumentation passed on PR #64.
- [x] Add pure-JVM regression coverage for durable queue round-trip, TTL cleanup, corruption, fragment identity, capacity, time bounds and failed writes; 106 pure-JVM test methods passed in the v16 offline harness; this is not Android Instrumentation.
- [x] Document the actual boundary: outbound retries survive process/service recreation for at most 15 seconds while the encrypted queue and group key remain available; receiver duplicate suppression survives restart for 60 seconds after its marker commits. The transport remains at-least-once: a crash between TUN delivery and completion-marker commit can still cause redelivery; no exactly-once guarantee is claimed.
- [ ] Add destination-aware route expiry/measurement and loop prevention tests.
- [x] Add instrumentation cases for duplicate fragments, conflicting duplicate rejection, incomplete assembly expiry, empty/oversized fragments and ACK/retry behavior.
- [ ] Add sender-flood/assembly-exhaustion abuse tests and execute the fragment suite on Android.
- [x] Add an Android API 36 regression that fills all 512 receiver-ledger slots and proves packet 513 is not delivered or ACKed and no live marker is evicted; PR #66 exact-head CI #605 passed 455/455, 0 failed, 0 skipped.
- [x] Require explicit Boolean TUN acceptance before receiver completion-marker commit/ACK; PR #71 exact-head CI #621 passed 457 API 36 tests (0 failed, 0 skipped).
- [ ] Measure receive-ledger capacity, throughput, latency, memory and CPU with multiple physical devices. Preserve live replay markers; do not evict them to make capacity.

### SEC-01 — Device trust and session security

- [x] Stable per-install P-256 signing identity stored in Android Keystore.
- [x] Signed origin digest and public key carried in protocol v6; receiver verifies origin after decryption.
- [x] Domain-separated detached P-256 signatures available for application records; local group JOIN/LEAVE event records are signature-verified and persisted in a bounded append-only SQLite log.
- [x] Local immutable group recipient snapshots signed by the sender, derived only from verified membership events, with fixed recipient keys and a roster digest.
- [x] Local append-only per-member receipt evidence with signed ACCEPTED/DELIVERED/READ states, snapshot binding, recipient/key validation, idempotent retries, monotonic state and bounded transactional SQLite persistence.
- [x] Derive a stable domain-separated group ID from the derived group encryption key (without exposing the passphrase); append signed local JOIN on service startup and signed LEAVE on graceful stop; republish JOIN and exchange signed membership events in bounded chunks over v6 ephemeral frames when peers connect.
- [x] Replace best-effort latest-64 event sync with paged, crash-resumable reconciliation: stable per-install store identity, durable per-peer remote rowid cursor, rowid-bound page events, bounded chunk assembly, idempotent event persistence, and foreground-service retry after packet loss/restart. Merged in PR #46; exact-head run #294 passed Node 22, Android debug APK assembly/signature verification and focused API 36 instrumentation. Full Android instrumentation was skipped; physical-device convergence remains required.
- [x] Scope durable membership-sync cursors by `(groupId, peerId, remoteStoreId)`. Version-2 cursors did not record a group and are quarantined during the v3 database upgrade rather than incorrectly reused; each group safely restarts from cursor zero.
- [x] Source-connect the experimental v7 sender/receiver path through `AndroidGroupDeliveryRuntime`: explicit per-group opt-in, signed capability readiness, current complete membership projection, durable snapshot/recipient state, and signed per-member receipt progress. Default sends remain v6; v7 remains fail-closed until all recorded ACTIVE members are ready.
- [ ] Finalize protocol review and prove compatibility/interoperability on real devices; retain the design document's draft status until review is signed off. Membership and delivery stores are locally observed, not a globally authoritative roster; Android build and hardware acceptance remain open.
- [x] Trace the current MSG-01 send/receipt path and persistence boundaries before runtime changes; findings and the safe MSG-01a–e sequence are recorded in [GROUP_DELIVERY_PROTOCOL.md §9–10](GROUP_DELIVERY_PROTOCOL.md#10-v23-runtime-integration-status--2026-11-29). The outbox and delivery-ledger tables share `meshnet-outbox.db`; the append-only membership journal remains in `meshnet-group-membership.db`.
- [x] MSG-01a persistence contract: `enqueueGroupMessage` commits the original v6 frame, immutable signed snapshot and recipient rows in one Outbox SQLite transaction. `MeshGroupDeliveryLedger` delegates to the same helper. Instrumentation source covers rollback and restart recovery; runtime router/service integration is not implied.
- [x] Harden the generic directed-ACK storage boundary: `recordDestination`, `receiptMatches` and `acknowledge(messageId, receiptOrigin)` reject group snapshots/broadcast frames even when stale directed-target metadata exists; the authenticated ACK origin is rechecked against the durable destination inside SQLite. Regression source covers injected stale rows, wrong-origin ACKs and exact-destination unicast behavior. Focused Kotlin type-shape compilation passed with temporary API stubs; Android instrumentation remains unexecuted.
- [x] Bind signed receipt chronology to the immutable message snapshot: snapshot timestamps beyond the five-minute future-skew window are rejected, and a member receipt timestamp earlier than its snapshot cannot advance delivery. Focused Kotlin type-shape compilation covers the ledger and regression test source; Android instrumentation remains unexecuted.
- [x] Add signed, expiring, key-bound v6-only capability preview over the authenticated ephemeral overlay, with active-roster validation, per-key lease fingerprint and monotonic issue-time replay protection. This is diagnostic plumbing only and does not advertise v7 readiness.
- [x] Wire experimental MSG-01c/01d sender/receiver paths into the service: opted-in sends use `AndroidGroupDeliveryRuntime`; received v7 `GROUP_PACKET` and `RECEIPT` chunks are allowed only after local opt-in, fresh signed sender capability and complete membership checks. Default v6 sends and generic v6 ACK behavior remain unchanged; v7 acceptance and cross-device validation are still open.
- [ ] Design and implement explicit onboarding, fingerprint verification, device approval and revocation.
- [x] Source-integrate pinned vodozemac 0.11.2 through Rust/JNI and the Android E2EE coordinator, including Olm direct sessions and Megolm group key distribution. Native build, two-phone interoperability, recovery semantics and independent cryptographic audit remain pending. `docs/SECURITY_THREAT_MODEL.md` is a source-derived working draft, not an approved threat model.
- [x] Source-integrate per-device Olm sessions/ratchets, Megolm group-key distribution and roster-bound epoch rotation through pinned vodozemac 0.11.2. Native build, device recovery/rotation tests and independent cryptographic review remain open.
- [ ] Add downgrade/replay/recovery/interoperability tests and an independent cryptographic review.

### DATA-01 — Offline library and content sharing

- [x] Explicit publish; content-addressed SHA-256 IDs and metadata.
- [x] Bounded resumable transfer and integrity verification before promotion.
- [x] Add explicit group-visibility warning and best-effort, origin-bound catalogue revocation for currently connected peers; offline peers may retain advertisements until the 7-day TTL, and downloaded copies cannot be remotely erased.
- [x] Persist publication-generation-bound offline-library revocation tombstones; replay them in bounded batches on reconnect over the authenticated ephemeral control channel, with v1 fallback, stale-generation protection and an eight-day retention window (longer than the seven-day remote-advertisement TTL). Per-peer delivery is not acknowledged by this layer.
- [x] Namespace local/remote catalogues, downloaded blobs and revocation tombstones by a hashed active group ID; add a regression test proving group A content and tombstones are not visible in group B.
- [ ] Complete the v16 partial source wiring of owner-signed grants and recipient approvals with confirmed human-readable recipient identity, authoritative installed-grant state, semantic per-peer revoke ACK/retry, recipient-side downloaded-copy disclosure and multi-device offline/online tests. The native/WebView UI now offers private publish and per-recipient grant/revoke controls; READ/DOWNLOAD hooks exist in source, while Android and external acceptance remain open.
- [x] Route requested library responses and file-transfer frames to the authenticated requesting peer; validate directed ACK/cancel origin. This does not establish E2E confidentiality or a full private-file ACL.
- [x] Clear only the previous group's membership events and sync cursors on group change; explicit credential forgetting clears all membership history and legacy cursor quarantine and rotates the local membership-store ID.
- [ ] Test crash recovery, interruption, quota pressure, malicious catalogue records and relay changes on hardware.

### UX-01 — Product usability and disclosure

- [x] Workspace organized into Network, Chat & media, Library, Wallet and Activity sections.
- [ ] Audit every visible control for a working action, permission handling, loading/error/empty states and accessibility.
- [ ] Ensure "offline intranet", "Internet access", "wallet balance", "voucher", "Devnet" and "escrow" labels cannot imply capabilities that are not implemented.
- [ ] Test onboarding and recovery with a first-time user on a physical phone.
- [ ] Update screenshots, in-app help and privacy/permission disclosures for the actual release scope.

### PAY-01 — Wallet and escrow

- [x] Local offline signed voucher/receipt prototype, explicitly not real money.
- [x] Native SOL transfer prototype through an MWA-compatible wallet on Devnet.
- [ ] Verify wallet authorization restore/deauthorization, transaction serialization and RPC confirmation on Devnet.
- [ ] Add no-mainnet-by-default guard and explicit cluster/mint/network confirmation for any future token transfer.
- [ ] Build/test escrow program, verify exact program ID and admin key ownership, pin canonical token mint and audit the exact deployed binary.
- [ ] Complete external smart-contract audit, dispute/upgrade-authority policy and legal review.
- **Release restriction:** no real funds, mainnet USDC, production escrow or "settled payment" claims until all external gates pass.

### REL-01 — Android release engineering

- [x] Debug build succeeds in CI and APK signature is verified.
- [x] API 36 emulator instrumentation suite passes for the trial build.
- [ ] Create and back up a production release keystore outside the repository.
- [ ] Build a signed release AAB, verify certificate and versioning, and keep all credentials out of Git.
- [ ] Complete store listing, privacy policy, support contact, data safety and permission rationale.
- [ ] Run release-candidate checks on the supported physical Android device matrix.
- **Release restriction:** the delivered APK is debug-signed; it is not a Play Store / production build.

### IOS-01 — iOS

- [ ] Deferred. Do not start a port until Android network/security architecture and release scope are approved.

## Required physical-device evidence

Record evidence in a release report with date, device model, OEM build, Android API level, radio capability, test topology, steps, result, logs and defects.

- [ ] Two-phone BLE/GATT bidirectional chat and reconnect.
- [ ] Three-phone BLE relay with end nodes out of direct range.
- [ ] Wi-Fi Direct discovery, connect, transfer and recovery.
- [ ] Wi-Fi Aware discovery and transfer on devices that support it.
- [ ] BLE + Wi-Fi coexistence and transport fallback.
- [ ] Offline IPv4 traffic between nodes over one relay.
- [ ] .mesh DNS resolution and local HTTP portal download.
- [ ] External UDP DNS with uplink, no-uplink SERVFAIL, and network handover.
- [ ] VPN permission revocation, process death, service restart and OEM battery restrictions.
- [ ] Library upload/download interruption, resume, digest verification and quota.
- [ ] File and voice interactions with permissions, backgrounding and audio focus.
- [ ] Battery, memory, CPU, packet loss, latency and throughput measurements.

## Exit criteria

A completion PR can be considered code-complete only when:

1. All Android and web CI jobs for its head commit are green.
2. New packet, VPN, DNS and library edge cases have automated regression coverage.
3. Documentation accurately describes implemented features and known limitations.
4. No secrets, signing material, test wallet seed phrases or credentials are committed.
5. Every remaining physical-device or external-audit gate is explicitly listed and has an owner/evidence requirement.

Production readiness is a separate decision and requires the physical-device evidence, security review, escrow audit (if escrow remains in scope), owner-managed signing material, store/legal disclosures and final release approval.


## GitHub issue traceability (issues #17–#28)

This matrix is intentionally conservative. “Partial” means that some code exists but the issue's acceptance criteria are not satisfied. An issue must not be closed merely because a related prototype or document exists. The paths below are evidence entry points, not proof that the full requirement is complete.

| Issue | Area | Current evidence | Status | Remaining acceptance work |
|---|---|---|---|---|
| [#17](https://github.com/esi2ei/meshnet/issues/17) | Offline discovery and multi-hop routing | `MeshBleTransport.kt`, `MeshWifiDirectTransport.kt`, `MeshWifiAwareTransport.kt`, `MeshRouter.kt`, `MeshRouteRegistry.kt`, `MeshIpPacketRouter.kt` | Partial | Automatic cross-transport discovery/convergence, authenticated route control plane, loop/resource-abuse tests, physical multi-phone relay and Android background/OEM evidence |
| [#18](https://github.com/esi2ei/meshnet/issues/18) | Device identity and end-to-end security | `MeshDeviceIdentity.kt`, `MeshCrypto.kt`, `MeshSecretStore.kt`, `SECURITY_AND_ESCROW.md` | Partial; security gate open | Per-device private-session encryption, audited ratchet/forward secrecy, secure group key distribution/rotation, onboarding/fingerprint verification, device export/recovery/revocation, downgrade/replay tests and independent audit |
| [#19](https://github.com/esi2ei/meshnet/issues/19) | Messaging, groups and multimedia | `MeshRouter.kt`, `MeshQueueStore.kt`, `MeshGroupMembershipStore.kt`, `MeshMembershipSyncProtocol.kt`, `MeshGroupDeliveryLedger.kt`, `MeshFileTransfer.kt`, `MeshLiveVoiceCall.kt`, `PhoneWorkspace.tsx`; signed JOIN/LEAVE log, paged crash-resumable v6 membership sync, `enqueueGroupMessage` atomic frame+snapshot+recipient persistence, signed immutable snapshots and local per-member receipt ledger | Partial. Membership pagination and MSG-01a atomic persistence exist in source; the sender/service still uses generic v6 `outbox.enqueue(frame)` and v6 ACKs. No protocol-v7 receipt transport or Router/service/UI integration; physical convergence remains unverified; local roster is not consensus and sensitive membership/delivery stores are not encrypted at rest. Broadcast ACK remains fail-closed | Specify v7 capability negotiation, frame binding, downgrade/replay policy and v6 interoperability; call `enqueueGroupMessage` from the real sender only with a complete, non-conflicted roster; persist receiver message before signed per-member receipt; route and verify receipts; expose pending/partial/delivered/offline/expired/cancelled UI states; retain message until every snapshot recipient reaches an allowed terminal state; add adversarial cross-layer tests and physical 3+ device validation; also enforce ACLs, private E2EE, edit/delete/expiry, video calls and store-forward privacy/retention |
| [#20](https://github.com/esi2ei/meshnet/issues/20) | Public-channel governance | No complete governance implementation identified | Not implemented | Deterministic eligibility/quota/voting/quorum/tie/inactivity rules, manager suspension/replacement, Sybil resistance, audit trail and offline governance tests |
| [#21](https://github.com/esi2ei/meshnet/issues/21) | Reputation and trust | Device-origin signatures are not a reputation system | Not implemented | Verifiable endorsements, abuse-resistant scoring/decay, reports/evidence/right of response/appeal, Sybil and collusion protections, privacy analysis and adversarial tests |
| [#22](https://github.com/esi2ei/meshnet/issues/22) | Distributed file storage and search | `MeshOfflineLibrary.kt`, `MeshFileTransfer.kt`, `MeshOfflineLibraryTest.kt`; restored missing catalogue serializer after auto-build diagnostics | Partial; group-visible only; current-head build not verified | Private encrypted content and metadata, authorized discovery, bounded multi-hop search, owner quotas/revocation/expiry, encrypted peer backups, crash/recovery and abuse tests |
| [#23](https://github.com/esi2ei/meshnet/issues/23) | Data metering, offers and Internet sharing | Current VPN is a private `100.64.0.0/10` intranet; no gateway/NAT or metered marketplace | Not implemented | Byte-accurate payload accounting, free/fixed/negotiated offers, equal public rate, explicit acceptance, relay splits/consent, cheapest acceptable route, isolated permissioned Internet gateway and legal/carrier review |
| [#24](https://github.com/esi2ei/meshnet/issues/24) | Signed contracts and fair settlement | `MeshServiceContract.kt`, `MeshTransferReceipt`, and `MeshTransferReceiptStore.kt` provide dual P-256 signatures, bounded terms, payload-byte pricing, capped cost, and a durable bounded journal that verifies full chains from genesis and treats exact retries idempotently | Partial; journal primitive exists but is not connected to offers, actual receiver byte accounting, wallet ledger or settlement | Integrate journal at the receiver's accepted-payload boundary; compute digest from actual accepted bytes; coordinate dual-signature exchange; reconcile with wallet idempotently; add crash/retry/no-double-billing integration tests and independent cryptographic review |
| [#25](https://github.com/esi2ei/meshnet/issues/25) | Offline wallet and real-money controls | `MeshOfflineWalletStore.kt`, `MeshWalletAuthorizationStore.kt`, Devnet SOL prototype | Partial; no real-money settlement | Offline credit limits/double-spend reconciliation, pending/confirmed/reversed fiat ledger, provider integration, contract-linked receipts, budgets/caps/alerts/auto-stop and encrypted backup/recovery. Never label vouchers or Devnet SOL as settled fiat |
| [#26](https://github.com/esi2ei/meshnet/issues/26) | Peer arbitration and disputes | No complete arbitration workflow identified | Not implemented | Eligibility, verifiable random selection, quorum, timeout/replacement, evidence privacy, conflicts/collusion controls, appeal and deterministic settlement tests |
| [#27](https://github.com/esi2ei/meshnet/issues/27) | Android operation, local web companion and UX | Android runtime and bundled WebView dashboard; `MainActivity.kt`, `PhoneWorkspace.tsx`, `MeshForegroundService.kt` | Partial | Authenticated local companion boundary review, explicit battery/data/storage/spending controls, accurate queue/relay/delivery/billing states, identity/data export-recovery and physical-device background/OEM validation |
| [#28](https://github.com/esi2ei/meshnet/issues/28) | Traceability, integration tests and staged delivery | This matrix, [RELEASE_TEST_PLAN.md](RELEASE_TEST_PLAN.md), `ARCHITECTURE.md`, `MeshTransferReceiptStore.kt`, `MeshTransferReceiptStoreTest.kt`, existing instrumentation tests | Partial | Link every acceptance criterion to implementation and regression evidence; execute builds/tests only when authorized; add transfer/offer/wallet cross-feature integration and adversarial tests; preserve dependency-ordered delivery; report CI/device/audit evidence separately |

### Historical verification boundary — earlier membership/delivery-ledger batch (not the current CI policy)

- The user explicitly requested that CI not be run. No workflow was manually dispatched. Membership, sync and delivery-ledger commits use `[skip ci]`; no local build or instrumentation test has been executed for this batch. GitHub nevertheless automatically queued PR workflow run #138 after branch synchronization; Node 22/24 typecheck and web production-build jobs completed, while the Android job was still in progress at last inspection. This was unintended, and the connected GitHub actions do not expose cancellation.
- No local build or test was manually executed for the current membership and delivery-ledger additions. The older automatic run #138 and the previously successful run #153 predate these additions and do not validate them.
- The earlier documentation correction was committed with the GitHub Actions skip marker to avoid another automatic run at that time. This is a historical statement; it does not describe the current verification policy.
- GitHub issues remain open until their own acceptance criteria have implementation and evidence. This batch does not convert deferred physical-device or independent-audit requirements into completed work.
- The current VPN is a private overlay/intranet only. Internet gateway/NAT, public Internet resale, metered sharing and automatic cheapest-provider selection are not implemented.

## Incremental audit fixes — 2026-11-28

- **Route poisoning mitigation (partial):** route learning now records only the cryptographically verified frame origin through the actual ingress peer. The mutable hops list is no longer trusted as a route proof. This prevents a fabricated hop list from teaching a route to an unrelated victim. Per-hop signed path attestations, authenticated peer sessions, and stronger loop/TTL guarantees remain open. Forwarding is also limited to one relay per node per frame; mutable hop counts no longer influence duplicate-forwarding decisions.
- **Outbox data preservation:** the outbox no longer deletes the oldest rows to satisfy its 6,000-entry cap. A full queue rejects the new enqueue with false (backpressure) and preserves existing unacknowledged frames. The current main implementation also had no age-based outbox deletion, while the receiver rejects protocol-v6 frames older than 30 days; this could strand expired outbound rows. PR #44 adds transactional byte-preserving quarantine before dispatch/capacity checks and is still awaiting exact-head CI. User-visible export/recovery for quarantined messages and per-member group delivery receipts remain open.
- **IPv4 correctness:** incoming overlay packets now require a valid IPv4 header checksum. Regression-test packet builders generate checksums and a corrupted-header test is included.
- **Address collision recovery (partial):** remote address-conflict records expire after the same 180-second claim TTL, allowing fresh announcements to be learned. A collision with this device's own stable address remains fail-closed; dynamic address leases/reassignment and deterministic collision-free allocation remain open.
- **CI cost controls:** the duplicate Node 24 matrix job was removed (Node 22 remains); the tested web dist artifact is shared with Android packaging; concurrency cancels superseded runs; successful PR runs retain the web artifact for one day, while Android diagnostics are uploaded on failure or manual dispatch. Pull-request CI runs Node 22 typecheck/web build, Android debug APK assembly/signature verification and focused Android API 36 emulator instrumentation. The full Android suite remains manual-only. **Deterministic-install remediation:** PR #43 generates a candidate npm lockfile on the supported Node 22 runner, publishes it for review and validates `npm ci`; the generated file still needs to be inspected and committed before reproducible installs and lockfile-keyed caching can be claimed.

**Verification boundary:** these changes have been committed to the existing PR branch. Source-level review and regression-test source updates are present, but no claim of passing build or instrumentation is made until the single consolidated PR workflow run reports results. Physical-device checks and external security audits remain separate gates.

## Verification update — 2026-11-28

This section records the live repository state after the PR audit; it supersedes the historical verification notes above where they describe the current CI policy.

### Existing pull requests

- **PR #38 — APK source-bundle boundary:** merged into main as `ca3c26c62df50ad613051dc315ed46531b95560c`. Exact-head run #247 passed Node typecheck/build, Android debug APK assembly, APK signature/checksum verification and focused API 36 instrumentation. The APK artifact was inspected; raw repository-source markers and source-map assets were absent.
- **PR #41 — fail closed on device identity-key loss:** active validation on its exact main-based head. It persists the node fingerprint and refuses silent identity replacement; it does not implement key recovery, migration or revocation.
- **PR #42 — API 37 / MWA 2.2.1 toolchain migration:** active validation. It upgrades AGP/Gradle/compileSdk and adopts AGP built-in Kotlin; the latest exact-head run must pass before merge.
- **PR #29 — default-deny receipts and completion work:** remains Draft; do not merge wholesale while the critical security and group-delivery acceptance criteria are unresolved.
- **PR #2 — old Dependabot MWA update:** stale and superseded by PR #42; do not merge independently.

### Test-status policy

- **GitHub CI:** run the checks configured in the workflow on the exact PR head. Focused API 36 emulator instrumentation is part of every PR workflow. The complete Android instrumentation suite is a manual workflow option and was Not Run in runs #231, #232, #233 and #234.
- **Physical-device/lab tests:** BLE/GATT, Wi-Fi Direct/Aware, multi-hop relay, OEM background restrictions, VPN/DNS handover, interrupted file-resume integrity, audio lifecycle and physical performance baselines remain **Pending / Not Run**. The exact test IDs, device prerequisites, manual steps and pass criteria are in [RELEASE_TEST_PLAN.md](RELEASE_TEST_PLAN.md). Record device model, OEM build, Android API, topology, logs and measured outcome before changing status.
- Do not describe emulator tests as physical-device evidence, and do not mark manual-only or hardware tests as passed without results.

### CI, artifact and repository controls

- The PR workflow is triggered by pull_request and workflow_dispatch; it currently has no push-to-main trigger. A separate post-merge run is therefore not automatically created. For PR #34, the tested head and merge commit have identical Git tree SHA 8e6c7767337ac6f76994f92223fad60a9a58f15c; run #232 validates that exact merged source tree.
- Successful runs #231–#234 retained only the web dashboard artifact with one-day retention (observed sizes: 335,831; 284,277; 283,172; and 284,277 bytes respectively). APK and Android test-report artifacts are not retained on successful PR runs. These sizes are observations, not a measured saving; no comparable before/after baseline was available.
- The current main branch is reported unprotected and no repository rulesets were returned. The connected GitHub integration cannot administer repository branch protection. The repository owner must configure a main ruleset requiring the relevant CI checks and preventing force-push/deletion.
- Dependabot is configured weekly for GitHub Actions, npm, Gradle and Cargo. No package-lock.json, pnpm lock or Yarn lock exists in main; CI uses npm install. Generating and reviewing a lockfile, switching to npm ci, and caching from the lockfile are still required for deterministic installs.
- Dependabot, Code Scanning and Secret Scanning alert collections were not readable through the connected integration. No statement that these alert queues are clear is made.

### Release and security boundary

The repository SECURITY.md explicitly describes MeshNet as a prototype not to be relied on for confidential, safety-critical or financial traffic. Shared group AES-GCM does not provide authenticated per-device identity, forward secrecy or secure group-key rotation; the wallet flow is Devnet-only and no real payment or escrow settlement is implemented. Debug APK/emulator results are not production security certification. Production signing material, signed release AAB, physical-device matrix, independent cryptographic review, and legal/store decisions remain open.


## User-confirmed Android product completion plan — 2026-11-28

The user has confirmed that **all capabilities in the MeshNet requirements are the final product scope** and explicitly authorized architectural and source-code rewrites. MeshNet is not yet released, so there is no shipped-version compatibility constraint. Android is the sole current client target; web/desktop/iOS clients are deferred. The current React/Vite dashboard inside Android WebView may be retained only if it satisfies the final security, lifecycle, accessibility, offline and maintainability requirements; evaluate a native Kotlin/Jetpack Compose UI rather than assuming either migration or retention.

### Delivery principles

- Build a coherent Android product, not a collection of merged prototype PRs. Preserve requirements, not necessarily legacy implementation.
- Track each feature independently as **Implemented**, **CI-verified**, **Physical-device validated**, **Externally audited**, or **Not implemented**. Never collapse these states.
- Work in dependency order; each code slice must include tests, documentation and a traceable acceptance criterion. Keep Draft PRs until exact-head checks pass and review findings are resolved.
- Never bypass branch protection, force-push, suppress checks or claim hardware/audit/payment/store gates have passed without evidence.

### Updated dependency-ordered roadmap

1. **Foundation and architecture:** verify the live baseline/toolchain, reproducible dependency installation, build/release boundaries, threat model, data classification, permission model and module boundaries. Audit every UI control and remove prototype/source/debug surfaces from production packaging. Decide native UI versus WebView using explicit criteria.
2. **Identity and cryptography:** secure Android Keystore identity lifecycle; enrollment, fingerprint verification, backup/recovery and revocation; per-device authenticated sessions; audited E2EE ratchet and forward secrecy; secure group key distribution/rotation; downgrade/replay protection. No production confidential-traffic claim before independent review.
3. **Transport and mesh control plane:** BLE/GATT, Wi-Fi Direct, Wi-Fi Aware and local Wi-Fi discovery/connectivity; foreground-service/lifecycle/reconnect behavior; authenticated peer/route announcements; TTL, deduplication, loop/resource-abuse controls; route convergence and multi-hop recovery.
4. **Messaging and groups:** reliable directed delivery; immutable recipient snapshots; per-recipient authenticated receipts and terminal states; atomic outbox integration; bounded encrypted store-and-forward; crash-resumable membership reconciliation; public channels, private groups and private one-to-one ACL semantics.
5. **Files, library and search:** encrypted private content and metadata; explicit public/private ACLs; resumable chunk transfer and integrity verification; quotas, revocation, expiry, owner-controlled backup/export; bounded TTL multi-hop search without private metadata leakage.
6. **Realtime media:** voice/video calls, live media transport, audio focus, permissions, foreground/background transitions, interruption/recovery and resource/battery controls.
7. **IP/VPN and optional Internet:** reliable private overlay, DNS, TUN lifecycle, packet backpressure/retry and route recovery first; only then user-consented Internet gateway/NAT, metering and route selection with clear carrier/legal boundaries.
8. **Economy and contracts:** signed service offers/contracts, exact billable-byte accounting, relay split consent, durable receipts, wallet ledger, offline credit/double-spend controls, idempotent reconciliation and payment-provider integration. Devnet/vouchers are not fiat settlement. Escrow requires deployed-code verification and independent smart-contract audit.
9. **Trust and governance:** abuse-resistant reputation/eligibility, public-channel quotas and elections, manager suspension/replacement, peer arbitration, quorum, evidence privacy, appeal and collusion/Sybil resistance.
10. **Release readiness:** accessibility/onboarding/recovery, privacy and permission disclosures, physical-device/OEM matrix, performance/battery/thermal measurements, production signing keystore and signed AAB, independent audits, store/legal review and explicit release approval.

### Historical verified blockers and work in flight (2026-11-28; superseded by later updates)

- Main baseline: 1958fdc6f53055cd6b904f30aafaab7598ff4130.
- PR #45 (Android API 37 / AGP 9.1.1 / Gradle 9.3.1 / MWA 2.2.1) is open, non-draft and currently reported mergeable. Its exact head is 17ae04b32e24b75413b32560c9c74328cd67be1f, based on current main. The Node 22 typecheck/production build passed; Android APK/instrumentation job was still **in progress** at the time of this update. The generated dashboard assets path correction is included; do not merge until Android exact-head CI succeeds and head/base/mergeability are revalidated.
- PR #29 remains Draft, mergeable=false and based on stale main 0fe421.... Do not merge wholesale: group-broadcast recipient snapshots/receipts are not integrated into router/outbox lifecycle; current group encryption is shared-key AES-GCM rather than per-device ratcheted E2EE; membership sync is not crash-resumable; private-file ACL/recovery and independent security/device acceptance remain incomplete.
- APK source visibility was caused by an intentional in-app source browser using a repository-wide Vite raw-file glob, not WebView debugging. PR #38 removed the source viewer and source maps and was merged previously. This prevents bundling the repository browser, but cannot prevent reverse engineering of compiled APK contents or access to the public GitHub repository.
- Physical-device BLE/Wi-Fi/multi-hop/OEM/background/VPN/file/audio tests, full Android instrumentation where manual-only, independent crypto and contract audits, production signing/AAB, real-money settlement and legal/store approvals remain separate gates until evidenced.
- Main branch was reported unprotected in the current audit. Do not treat that as permission for unsafe direct changes; require review and passing exact-head checks for merges.

### Exit criteria

A feature is complete only when its acceptance criteria are mapped to source and regression tests; required CI passes on the exact candidate commit; relevant physical-device tests are recorded with model/OEM/API/topology/logs/measurements; security and financial claims have independent evidence; documentation and UI accurately disclose limitations. Production release is a separate approval after signing, audits, legal/store and privacy requirements are met.


## Execution update — PR #45 merged (2026-11-28)

PR #45 was squash-merged after exact-head checks passed on `17ae04b32e24b75413b32560c9c74328cd67be1f`: Android debug APK + focused instrumentation and Node 22 typecheck/production build both succeeded. The generated dashboard asset directory fix preserves `assets/web/index.html`; the outdated P1 review thread was resolved. Merge commit / current main baseline at this update: `9ab755d8d35d2e284b5ca7b008032cfb254978df`.

This merge validates the Android toolchain/API 37 + MWA 2.2.1 upgrade and focused emulator test path only. It does not establish physical-device radio interoperability, full instrumentation coverage, production signing, cryptographic audit or release readiness.

### Next implementation priority at that time (historical; completed by PR #46)

The following was the pre-PR-46 priority and is retained only as history: implement crash-resumable paged membership synchronization. This work is now present in source and its PR #46 focused CI passed; physical-device convergence, partition/reconnect behavior and stale-roster UX remain open. Preserve explicit non-consensus semantics: no replica may claim a globally authoritative roster.


## Execution update — PR #46 merged and verified (2026-11-28)

- PR #46 was squash-merged as `54765162ad7970de843c1c608268ac3cd5098dc2`; main now contains the paged crash-resumable membership synchronization implementation.
- Exact-head GitHub Actions run #294 on `e6b8d888873c60036039e0e856ea86f6e9911e04` passed Node 22 dependency installation from a generated lockfile, TypeScript typecheck, Vite production build, Android debug APK assembly, APK signature/checksum verification and focused API 36 instrumentation.
- Full Android instrumentation was skipped by the workflow. Physical multi-device packet-loss, process-death, reconnect and partition-convergence validation remains Pending / Not Run.
- Membership sync is still an observed local replica protocol over authenticated v6 ephemeral frames, not global membership consensus or final protocol-v7 group delivery. Per-device ratchets/forward secrecy, owner-authorized enrollment/revocation, encrypted-at-rest membership/delivery databases and router/outbox/UI receipt integration remain open.
- Main was reported unprotected at merge time. Configure and verify a main ruleset requiring exact CI checks and preventing force-push/deletion; do not interpret lack of protection as permission for direct or unsafe changes.


## Execution update — continuation after PR #47 (2026-11-29)

- Current main baseline: `0c93cfc0500fe751efc52c12d642c9c051f1c74b` (PR #47 merged). The workflow now runs the full Android instrumentation suite on pushes to main; PR checks still run the focused API 36 instrumentation path.
- PR #29 / `work/offline-mesh-completion` remains Draft and non-mergeable; it is 130 commits ahead and 12 behind main. Its 32-file diff is not approved for wholesale integration. Reuse only individually reviewed changes that are absent from main and pass current tests.
- The existing `MeshGroupDeliveryLedger`, signed recipient snapshots, receipt validation and focused tests are already present in main. Do not recreate them.
- MSG-01a subsequently implemented the transaction boundary that binds the original frame, immutable recipient snapshot and recipient rows in one Outbox transaction. Remaining work is protocol-v7 frame binding and production sender/receiver/router/service/UI receipt integration.
- The preflight led to MSG-01a. The remaining implementation must preserve its transaction owner and cover duplicate/conflicting receipts, recipients outside the snapshot, late membership changes, queue saturation, crash/restart and forward schema evolution.
- The exact-head PR #47 run `46187307143` succeeded before merge. This does not prove the post-merge full Android suite passed; the merge commit's push workflow must be checked separately.
- Physical-device BLE/Wi-Fi/VPN tests, independent cryptographic review, production signing, wallet/escrow audit and release/legal gates remain open.


## MSG-01a — unified SQLite persistence (2026-11-29)

- Implemented on `docs/record-membership-sync-verification`: the existing `MeshQueueStore` is the sole SQLite transaction owner for outbox frames, immutable group snapshots, recipient rows and receipt evidence.
- `enqueueGroupMessage` commits the encoded frame, signed snapshot and all recipient rows in one SQLite transaction; recipient-write failure rolls the entire operation back.
- `MeshGroupDeliveryLedger` now delegates to that same helper/database. The initial schema creates delivery tables directly; the project has no previously shipped app release or legacy delivery-database contract, so no old-install database copy migration is included. Future schema evolution uses normal forward SQLite upgrades.
- Instrumentation coverage added for atomic commit, injected rollback, clean first-run schema and restart recovery. Existing v6 message/ACK behavior is unchanged; protocol/router/UI integration remains a later MSG-01 slice.
- Android exact-head CI is pending; this item is implemented but not marked verified until that run succeeds.


### Offline consolidation follow-up — local source pass

- `MeshQueueStore.clearAll()` now clears the group-delivery receipt events, recipient rows and immutable snapshots in the same transaction as the outbox/replay state. It also clears quarantined outbox and replay evidence when the user explicitly forgets the group credentials.
- Added `forgettingCredentialsClearsOutboxSnapshotRecipientsAndReceiptEvidence` as an Android instrumentation regression test.
- Added `tools/verify_source_bundle.py` for network-free structural, JSON and XML validation.
- This does **not** complete MSG-01 router integration. Generic v6 ACK frames are not signed per-member v7 receipt records; treating them as such would create false delivery claims. Protocol-v7 receipt transport, router/service/UI integration, and physical-device validation remain open.
- Build prerequisites (Gradle wrapper binary/scripts/distribution, npm lockfile/dependencies, Android SDK/build tools, Gradle caches, Cargo lock/cache/toolchain) remain absent from this offline environment and are not fabricated.


## Local offline continuation — 2026-11-29

- Added instrumentation regression cases for the 1500-byte IPv4 MTU boundary, invalid IPv4 length/version/IHL, partial fragment transport failure, and empty/oversized fragments. These tests are source additions only until Android instrumentation is run on a configured SDK/emulator.
- Confirmed the source validator passes for required source/configuration files, JSON and XML. The validator explicitly does not compile Kotlin or execute Android tests.
- This checkout has Java 21 and Node 22, but no Gradle executable/wrapper JAR/scripts, Android SDK, npm lockfile/dependency tree, Cargo lockfile or Rust/Anchor toolchain. Therefore no Android/web/Solana build or instrumentation success is claimed from this offline environment.
- Remaining physical-device, independent crypto/contract audit, production signing, legal/store, and release gates cannot be closed by source edits or emulation alone.

### v13 implementation note — NET-03

A bounded group-scoped encrypted SQLite retry queue was added for outbound VPN IP packets. PR #64 adds a persistent receiver-side replay ledger in the same encrypted roadmap-blob namespace, with ACK-after-commit, restart restoration, and fail-closed handling for corrupt/unreadable state. Exact-head API 36 CI #601 passed 454/454 instrumentation tests and native E2EE #277 passed. PR #66 adds the 512-entry capacity regression; exact-head API 36 CI #605 passed 455/455 tests and native E2EE #280 passed. Physical BLE/Wi-Fi/VPN process-death tests, multi-peer capacity/performance measurements and the at-least-once crash window remain acceptance gates. This note does not close NET-03 or change the project's overall completion ratios.
