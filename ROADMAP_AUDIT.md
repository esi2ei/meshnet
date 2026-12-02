# MeshNet — current roadmap audit

**Audited:** 2026-12-02  
**Repository:** `esi2ei/meshnet`  
**Runtime baseline:** `main` at `488cc55b72c9b95526e74d73385b905dfa74a65c` (2026-12-02; includes merged PR #78 task-oriented Android dashboard redesign and PR #80 Wi-Fi LAN/local-only hotspot transport)  
**Documentation baseline:** `main` at `488cc55b72c9b95526e74d73385b905dfa74a65c` (2026-12-02; PR #80 reconciles roadmap evidence for the current UI/LAN baseline)  
**Previous relevant merges:** PR #51 (`d423e462f782fdc7d02348a1321a9c3d0f5da412`), test-only PR #57 (`db5c472decd73fe0dfe6e842010a58a296ae3972`), PR #60 (`6555b75f213d5664967b3720fe354d83b1734119`), PR #61 (`4f7372462461afb1d93482747b7f684d4d7d4786`), test-only PR #62 (`9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`), docs PR #63 (`9f571cd6abb7826bd3f6ab63fe7a03fe6cb9267c`), PR #64 runtime (`401c21c88b3c55e9623855fffcf90d153bcfc182`), docs PR #65 (`5dca40f09fff65b047fb6ed576fe753b96f993e9`), test-only PR #66 (`919a368891e774a5b4d093909bd332d9e846eadb`), docs PR #68 (`82d166ed3ce6c1782e20412b2bd59917869d85ae`) and runtime PR #71 (`5e367eef2ecfb4bb8d404a60c8ef599eb3973686`) and PR #74 (`8517f0bbd49ed9e236f2756de838a522dd109adb`).

## Current mainline and active review reconciliation — 2026-12-02

The audit was refreshed against the live repository after PRs #78 and #80 merged. This section supersedes the 2026-12-01 issue/branch snapshot below.

- **Current main:** `488cc55b72c9b95526e74d73385b905dfa74a65c`. PR #78 (task-oriented React/WebView dashboard and accessibility follow-ups) and PR #80 (Android NSD/TCP Wi-Fi LAN, signed bidirectional admission and user-started local-only hotspot) are merged. No merge was performed as part of this audit; the merge commits were already present in the live main branch.
- **Current PR:** #81, Draft, head `6a73df1d43e7f3a7723d57a77861ca29eae99412`, based on the current main. The repository-required branch `work/offline-mesh-completion` was created from that main SHA. PR #81 fixes the LAN address policy's rejection of RFC 4193 IPv6 unique-local addresses (`fc00::/7`), adds positive/negative address regression cases, and clarifies that IPv6 local TCP transport does not create an IPv6 VPN overlay. The PR remains open pending exact-head CI and review; no merge is claimed.
- **Focused local validation:** a Kotlin/JVM harness passed 10 address-policy cases (private IPv4, link-local IPv4, both ULA prefixes, public IPv4, global IPv6, IPv4/IPv6 loopback, IPv6 any-local and multicast), plus ACTIVE/key-bound membership and eight-connection-capacity assertions. This is a focused host-JVM check, not Android instrumentation.
- **Main exact-head CI:** MeshNet CI run #786 completed successfully on `488cc55`. Node 22 dependency install/typecheck/production build, offline infrastructure/security/roadmap validation, Android debug APK assembly and signature/checksum verification all passed. Android API 36 instrumentation completed **483/483 tests (0 failed, 0 skipped)**. The APK artifact-upload step was skipped in that run, so it did not produce a downloadable combined-main APK artifact. Native E2EE run #456 passed on the same main SHA.
- **PR #81 validation:** MeshNet CI #46958791765 and Native E2EE #46958791742 were in progress at the time of this update. No result for the changed Kotlin policy/test is claimed until those exact-head workflows finish.
- **Open acceptance:** physical two/three-device LAN/hotspot and IPv6 ULA socket interoperability, AP/client isolation, mDNS/multicast filtering, reconnect and OEM lifecycle tests remain outstanding. PR #78 also still needs phone/tablet visual inspection, TalkBack/font scaling and moderated first-use task testing. Cross-cutting issues #31/#32 and requirements #17–#28 remain open; no implementation slice closes their wider security, data-recovery or device acceptance gates.
- **Repository governance:** the Branches API still reports `main.protected=false`; branch-protection configuration is not accessible to the connected integration. A repository administrator must verify/configure required checks and force-push/deletion restrictions.

## Historical GitHub issue and branch organization audit — 2026-12-01

The live tracker, PR state, branch inventory and workflow runs were re-checked after PR #75 reconciled the documentation on top of the PR #74 runtime merge.

- **Open issues:** 14 substantive issues — #17–#28, #31 and #32. PR #71 fixes the false-ACK path on failed TUN writes and PR #74 adds bounded producer-side TUN backpressure; neither closes the wider network/data/device acceptance register #32.
- **Open pull requests:** 0. PR #75 (roadmap/triage reconciliation) is merged as `2a3451c702f2d2e36c46e9bd92ca9980eb9424b1`; PR #74 (bounded TUN read backpressure and group-bound admission) is merged as `8517f0bbd49ed9e236f2756de838a522dd109adb`; PR #71 (receiver TUN write/ACK integrity) is merged as `5e367eef2ecfb4bb8d404a60c8ef599eb3973686`; PR #68 (NET-03 documentation) is merged as `82d166ed3ce6c1782e20412b2bd59917869d85ae`. PR #73 (stale-head predecessor to #74), #69 (stale docs draft) and #70 (duplicate TUN ACK fix) are closed as superseded.
- **Issue categorization:** `enhancement` on #17–#28; `documentation` additionally on #28; `bug` on cross-cutting risk/audit registers #31 and #32. Priority and closure gates are maintained in [docs/ISSUE_TRIAGE.md](docs/ISSUE_TRIAGE.md), while [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) remains the sole unfinished engineering queue.
- **Branches:** `main` is at `2a3451c7` (documentation-only PR #75 on runtime baseline `8517f0bb`). Remaining non-main refs include `docs/meshnet-roadmap-sync-pr64-20261130` (closed PR #69), `docs/reconcile-mainline-roadmap-20261130` (legacy docs), `fix/android-crash-settings-ux-20261130`, `fix/android-startup-settings-20261130`, `fix/vpn-ack-after-tun-write-20261130` (closed duplicate PR #70) and `fix/vpn-tun-queue-backpressure-20261130` (closed PR #73, superseded by merged #74). The PR #74 final snapshot branch was removed after merge. The legacy refs were not merged or deleted without current per-file review.
- **CI snapshot:** PR #74 exact-head MeshNet CI #638 passed **467 Android API 36 instrumentation tests (0 failed, 0 skipped)**; native E2EE #313 passed Rust Olm/Megolm tests, Android native-library builds and ABI verification. Node 22 typecheck/production build, offline infrastructure/security/roadmap validation, APK build, signature/checksum and APK artifact upload all passed. Post-merge main CI #639 and native E2EE #314 completed successfully on runtime baseline `8517f0bb`. PR #75 documentation-head MeshNet CI run `46504288909` and native E2EE run `46504288718` also completed successfully; its Android job passed 467 API 36 instrumentation tests (0 failed, 0 skipped). Earlier PR #71 exact-head CI #621 passed 457 API 36 tests (0 failed, 0 skipped) and native E2EE #296 passed.
- **Prior VPN evidence:** PR #64 exact-head CI #601 passed 454 API 36 tests; PR #66 exact-head CI #605 passed 455 API 36 tests including the receiver replay-ledger capacity boundary. Post-merge main CI #603 and native #278 passed; #608/#283 were also verified successful earlier.
- **Branch governance:** the Branches API reports `protected=false` for `main`. The connected integration cannot read branch-protection details (403), so required checks/rulesets must be confirmed and configured by a repository administrator. No protection policy is claimed to be active.

## Merged test-only PR #62

PR #62 changed only `roadmap-scaffold/P0/MSG-01/tests/SqliteGroupOutboxTest.kt` (+14 lines); it added coverage that a never-dispatched CANCELLED record and recipient snapshot are pruned after 91 days. It was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`. Exact-head CI #588 and native E2EE #266 passed; the API 36 instrumentation task completed with a 449-test suite and no failures/skips reported in progress output. The receipt-event zero assertion is an invariant, not proof of deleting an existing event: cancellation requires zero dispatch attempts and the receipt store accepts only OPEN/COMPLETE status. Existing COMPLETE-retention coverage exercises actual persisted receipt-event deletion. No production source, schema, or runtime behavior changed.

## PR #64 — persistent VPN receiver deduplication (2026-11-30)

PR #64 was squash-merged into `main` as `401c21c88b3c55e9623855fffcf90d153bcfc182`; its exact tested head was `ef5520ee8bd44dbecfba6e5430433292d8dbbabf`. The change persists a bounded (512-entry, 60-second), group-scoped receiver completion ledger through the existing Android Keystore-encrypted SQLite blob adapter. The receiver restores it after process restart and re-ACKs duplicate fragments without delivering the packet to TUN again. If the durable write or presence/read path is unavailable or corrupt, the router withholds ACKs and fails closed; the outbound retry blob and wire format are unchanged.

Exact-head PR CI #601 passed the Node 22 web typecheck/build, offline infrastructure/roadmap validator, Android debug APK build and signature/checksum verification, and all 454 API 36 emulator instrumentation tests (0 failed, 0 skipped). Native E2EE #277 passed Rust Olm/Megolm tests, Android native-library builds and ABI verification. The change improves replay suppression only after the completion record is committed. A crash between TUN delivery and that commit can still cause redelivery; transport semantics remain at-least-once, not exactly-once. Physical-device VPN/TUN, radio, process-kill/restart and storage-failure acceptance remain open under #32 / NET-03.

## PR #66 — receiver replay-ledger capacity regression (2026-11-30)

PR #66 was squash-merged as `919a368891e774a5b4d093909bd332d9e846eadb`. It changes only `mobile/app/src/androidTest/java/com/meshnet/app/MeshIpPacketRouterTest.kt`: the instrumentation test `receiverReplayLedgerAtCapacityFailsClosedWithoutEvictingLiveRecords` fills all 512 completed-packet slots, verifies the next packet is neither delivered nor ACKed, and verifies that the existing live markers are not evicted. Exact-head MeshNet CI #605 passed 455 API 36 tests (0 failed, 0 skipped); native E2EE #280 passed. This is emulator regression evidence, not physical-device capacity or multi-peer fairness evidence.

## PR #71 — ACK only after successful TUN delivery (2026-11-30)

PR #71 was squash-merged as `5e367eef2ecfb4bb8d404a60c8ef599eb3973686`; exact tested head `057cb288ab09db616bdb0d7f852b8eef52f80cf9`. The production delivery callback now returns an explicit Boolean result across `MeshIpPacketRouter`, `MeshForegroundService` and `MeshVpnService`. `MeshVpnService.writePacket()` returns true only after the output stream write and flush succeed. A detached listener, absent output stream, I/O/runtime exception or rejected write returns false; the router then neither commits the completed-packet replay marker nor ACKs the sender. Sender retry remains under its existing bounded attempt/expiry policy. Local loopback and generated DNS response delivery also propagate TUN write failure. Output-stream close is serialized against writes.

Exact-head PR CI #621 passed **457 Android API 36 instrumentation tests (0 failed, 0 skipped)**, Node 22 typecheck/build, offline infrastructure/roadmap validation, APK build/signature/checksum and native ABI checks. Native E2EE #296 passed. Two historical DNS regressions appeared in an earlier candidate (#620) when the return value for a consumed-but-unanswered DNS query was changed; the behavior was restored and the final exact-head run passed the full suite.

A successful TUN file-descriptor write confirms kernel/TUN acceptance only; it does not prove that the destination application consumed the packet. Delivery remains at-least-once: a process crash after a successful TUN write but before the durable completion marker commits can still cause redelivery. Bounded producer-side TUN read backpressure is implemented by PR #74. Per-destination fairness, measured multi-peer performance and physical-device/OEM acceptance remain open under #32 / NET-03.

## PR #74 — bounded TUN read backpressure and group-bound admission (2026-11-30)

PR #74 was squash-merged into `main` as `8517f0bbd49ed9e236f2756de838a522dd109adb`; its exact tested head was `d997548d5e930070f446c1ca85d0abb6dbb02386`. It adds typed send outcomes (`ACCEPTED`, `QUEUE_FULL`, `REJECTED`, `CANCELLED`) and typed queue-wait outcomes (`AVAILABLE`, `TIMED_OUT`, `CANCELLED`). Only temporary queue saturation pauses the dedicated TUN reader, for a bounded 16-second wait; the existing 32-packet durable retry queue, 15-second packet lifetime, four-attempt bound, wire format and offline-first routing are preserved.

Each packet captures an admission session before the blocking TUN read. Its initial send and retries remain pinned to the original `MeshIpPacketRouter` and `MeshRouter`; group/router replacement cancels the session rather than forwarding a held packet through the next group. The overlay's DNS address lookup is also bound to that router instance. Cancellation caused by VPN shutdown or group replacement is not reported as a queue-timeout packet drop. Capacity waiters are signalled only after durable ACK removal, durable expiry/terminal removal, or explicit router shutdown.

Exact-head MeshNet CI #638 passed **467 Android API 36 instrumentation tests (0 failed, 0 skipped)**. Node 22 typecheck/production build, offline infrastructure/security/roadmap validation, debug APK build, APK signature/checksum and APK artifact upload passed. Native E2EE #313 passed Olm/Megolm tests, Android native-library builds and ABI verification. Codex Code Review completed on the exact head with no findings and no unresolved threads.

The change closes the TUN read-backpressure portion of NET-03 only. The queue is still globally bounded rather than fairly partitioned per destination; multi-peer fairness/throughput measurements, physical-phone/OEM VPN and radio behavior, process-death/network churn and destination-application delivery remain unverified. Issue #32 remains open.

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


## PR #77 — foreground notification privacy boundary (2026-12-01)

PR [#77](https://github.com/esi2ei/meshnet/pull/77) isolates authenticated v6 chat delivery from operational service events and keeps full message text in the active app UI while displaying only a generic encrypted-message alert outside the app. The v7 committed-message path receives the same treatment. The follow-up also marks private-file grant/request/revocation metadata, recipient IDs, private filenames and private-transfer errors as private; those events display only a generic private-activity alert. Ordinary connectivity state and explicitly public file names remain readable.

Regression tests cover the v6 callback split, message sender/plaintext redaction, private filename/recipient redaction, and readability of ordinary service events. The change does not alter wire format, crypto, persistence, offline queueing or the React/native bridge. It is an open PR, not merged. Exact-head Node 22/offline/Android API 36/native E2EE checks remain the merge gate. Physical lock-screen, notification-history, wearable and OEM behavior remains under NOTIF-01 and is not inferred from emulator helper tests.

### PR #77 follow-up — private routing metadata and republish stability

The exact-head Android run exposed a real regression in MeshOfflineLibrary.publish(): selecting an already-private local item regenerated its revision because an older public-publication tombstone still existed. The republish path now returns the existing private item unchanged, preserving its owner, revision and private visibility. Directed routing adds an explicit notification policy; private download/grant/revocation/direct-message and file-transfer sends suppress recipient-bearing operational notifications while keeping a generic in-app/service status. The versioned catalogue-revocation handler captures the prior visibility before removal and does not display a private content ID. Focused API 36 regressions and offline source-verifier guards accompany these changes. The exact-head CI run for this follow-up is the required evidence; physical notification-shade, lock-screen, history, wearable and OEM checks remain open.

## PR #78 — task-oriented React/WebView UI redesign (2026-12-01)

PR [#78](https://github.com/esi2ei/meshnet/pull/78) remains a Draft against `main`. Its working branch preserves the eight feature panels and existing Android bridge contract while moving four everyday destinations into primary navigation and the other four into More. Home is organized around the local mesh's actual state and common tasks; no Kotlin, Rust, JNI, persistence, wire protocol or offline-first behavior is changed.

The More menu also synchronizes its ref before Android Back handling to avoid a stale-state race; both Escape and Android Back restore focus to the menu toggle. Choosing a secondary destination now restores focus after the active section changes, instead of leaving focus on a removed menu item. The updated API 36 instrumentation verifies Back dismissal/focus restoration while More is open, then the secondary-destination path to Settings → Home.

The post-review accessibility follow-up enforces the 12 px CSS text floor and 48 px Home disclosure target, adds Escape dismissal/focus restoration and announces the current More destination with `aria-current`. The Android Back instrumentation now follows the new More → Settings → Home interaction instead of querying the removed eight-tab navigation.

The follow-up also darkens secondary text where the initial light theme measured below 4.5:1 and adds WCAG contrast calculations for representative normal-text pairs in the source verifier. A complete rendered-state audit remains open.

These changes are not merged or UX-accepted. Exact-head Node, offline-verifier, Android API 36 instrumentation and native E2EE checks must pass. Phone/tablet visual review, TalkBack, text scaling, physical-device behavior and moderated task testing remain separate acceptance gates.

## PR #79 — owner-visible global device revocation ACK status (2026-12-01)

PR [#79](https://github.com/esi2ei/meshnet/pull/79) adds an owner-authenticated control-plane view of the latest 100 global device revocations, including per-required-recipient `PENDING` / `ACKNOWLEDGED` state and ACK timestamps. The Android service/native bridge and dashboard expose the owner view. The status is derived from the immutable owner-signed `required_recipients_json` recipient snapshot plus durable `device_revocation_deliveries` ACK rows; a missing delivery row remains `PENDING`, and `COMPLETE` requires every required recipient in the signed snapshot to be acknowledged. A signed snapshot with no recipients is shown separately as `NO_RECIPIENTS` with `complete=false`, never as ACK-complete. Non-owners see no owner event history. The integration tests exercise two recipients, non-owner isolation, the PENDING-to-COMPLETE transition, and an empty-recipient snapshot.

Exact-head validation on `03da79afb670a57d3c0844cfbbad35cf55939e5a`: MeshNet CI #46907302440 passed Node 22 dependency install/typecheck/production build, offline infrastructure/security/roadmap validation, Android debug APK build/signature/checksum and API 36 instrumentation (**475 passed, 0 failed, 0 skipped**); native E2EE #46907302315 passed Rust Olm/Megolm tests, Android native-library builds and ABI verification. The owner-status query is derived from the immutable `required_recipients_json` snapshot; an absent delivery row stays PENDING rather than disappearing from the recipient set. A regression test deletes a delivery row and verifies the event cannot be reported COMPLETE.

This is observability, not delivery assurance: an ACK is a recipient device's acknowledgement after locally verifying the owner-signed notice, not human review or successful network delivery to another service. A missing ACK does not prove a device is offline. Durable background retry scheduling, offline-peer expiry/reconciliation and physical multi-device/process-death acceptance remain open. The status feature is validated by CI, but SEC-01 is not complete.

## PR #80 — Android Wi-Fi LAN and local-only hotspot transport (2026-12-02)

PR [#80](https://github.com/esi2ei/meshnet/pull/80) adds Android NSD/DNS-SD TCP transport for local Wi-Fi, compatible phone hotspots and wired LANs exposed by Android, plus an explicit app-managed local-only hotspot. The local-only hotspot has no Internet uplink; ordinary tethering remains user-controlled in Android Settings.

Security review strengthened LAN admission beyond TCP and mDNS discovery:
- Discovery TXT metadata is only a connection hint.
- Both endpoints exchange an identity-signed, encrypted ephemeral `~LANH1` handshake targeted to the opposite node with the protocol-standard TTL and exact destination. This preserves the MeshFrame `ttl + hops.size == MAX_TTL + 1` invariant; exact destination binding makes the handshake terminal and non-relayed. The receiver validates frame kind, exact destination, TTL/hops, group-key decryption, device signature and local membership before passing it through `MeshRouter.receive`.
- The accepting endpoint returns its own signed targeted handshake directly over the pending socket; the handshake is not relayed.
- A LAN peer is added to the active socket registry only after both sides accept the handshake. The service allows LAN handshake admission only for a roster entry in `ACTIVE` state with its enrolled public key. Unknown or `INCOMPLETE` membership must complete the existing membership anti-entropy path over an already-established supported transport before LAN admission.
- Pending and active sockets share one eight-slot resource ceiling. The first-frame handshake has a 10-second timeout; pending sockets are closed on stop.

Regression coverage includes valid two-way targeted handshakes and rejection of wrong payload, wrong destination, unsigned frames and non-member authorization. A forged identity router test explicitly asserts a false receive result.

**Exact-head CI validation:** code/test head `c0b0d3aa496cef70fe1a2c2287ad0fa37a8ebefd` passed [MeshNet CI #781](https://github.com/esi2ei/meshnet/actions/runs/46938372189) and [Native E2EE #453](https://github.com/esi2ei/meshnet/actions/runs/46938372201). MeshNet CI passed Node 22 `npm ci`, typecheck and production build; offline infrastructure/security/roadmap validation; Android debug APK build and signature/checksum verification; and **483/483 Android API 36 instrumentation tests (0 failed, 0 skipped)**. The debug APK artifact was uploaded. Native E2EE passed Olm/Megolm crypto tests, Android native-library builds and ABI verification. The follow-up commit changes only the stale source-guard variable name from `handshake` to the test's existing `requestPayload`; the handshake implementation and non-member rejection assertion were not changed or weakened.

Physical two/three-device hotspot, AP/client isolation, multicast, mDNS reconnect, Wi-Fi/cellular transitions, wired LAN and OEM lifecycle/resource tests remain open. An independent review of the exact transport implementation is also still required before release/security claims. Source guards and emulator results do not close NET-04. The PR remains Draft.

Physical two/three-device hotspot, AP/client isolation, multicast, mDNS reconnect, Wi-Fi/cellular transitions, wired LAN and OEM lifecycle/resource tests remain open. Source guards and emulator results do not close NET-04.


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
