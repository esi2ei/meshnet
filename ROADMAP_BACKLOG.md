# MeshNet — unfinished roadmap work only

> **Live tracker reconciliation (2026-12-02, main `488cc55b72c9b95526e74d73385b905dfa74a65c`):** 14 substantive requirement/risk issues remain open (#17–#28, #31 and #32). PR #78 (task-oriented dashboard/UI redesign) and PR #80 (Android Wi-Fi LAN and local-only hotspot transport) have both been merged into main; there are no open PRs at this reconciliation. PR #78's final tested head `5e89e3d4f7f4e04f4c83dbb33e3408344ca0d106` passed its exact-head CI, including Android debug APK build/signature and API 36 instrumentation; its code-level test head passed 475/475, with the final head containing only the roadmap reconciliation. PR #80's code/test head `c0b0d3aa496cef70fe1a2c2287ad0fa37a8ebefd` passed Node 22, offline validation, APK build/signature/checksum, **483/483 Android API 36 tests (0 failed, 0 skipped)** and Native E2EE/ABI checks; the final PR head only updated roadmap evidence. Main native E2EE run #456 passed on `488cc55`. Main MeshNet CI #786 completed successfully: Node 22 typecheck/production build, offline infrastructure/roadmap validation, exact-main APK build/signature/checksum and **483/483 Android API 36 instrumentation tests (0 failed, 0 skipped)** passed. The debug APK artifact-upload step was skipped, so run #786 did not expose a downloadable APK. Native E2EE run #456 passed on the same SHA. Physical two/three-device radio/hotspot/mDNS/OEM tests, manual UI/TalkBack/font-scale testing and moderated usability sessions remain open. PR #81 is the active Draft on `work/offline-mesh-completion` and adds IPv6 ULA admission plus regression tests; its exact-head CI is pending and the change is not part of main. No requirement issue has passed all acceptance gates. `main` reports `protected=false`; a repository administrator must enable and verify required checks and branch protection.

**Reconciled:** 2026-12-02  
> **Live tracker reconciliation (2026-12-02, main `40f9f1897f8a52e8b44be720257f96cf4554133e`):** 14 substantive issues remain open (#17–#28, #31 and #32). PR #79 is merged as `9216ee32aa811f4198a4386c60589a5cfa3c815f`. PRs #78 and #80 remain Draft and synchronized with `main` at `40f9f1897f8a52e8b44be720257f96cf4554133e` (0 commits behind). PR #80 code/test head `c0b0d3aa496cef70fe1a2c2287ad0fa37a8ebefd` passed Node 22, offline validation, APK build/signature/checksum, **483/483 Android API 36 tests (0 failed, 0 skipped)** and Native E2EE/ABI checks. PR #78 tested UI code head `58d6bf626e73a7525c289af8aeac864b32571d57` passed Node 22, offline validation, Native E2EE and **475/475 Android API 36 tests (0 failed, 0 skipped)**; final head `5e89e3d4f7f4e04f4c83dbb33e3408344ca0d106` differs from that code head only in `ROADMAP_BACKLOG.md`. On that exact final head, Node 22 and offline validation passed again and Native E2EE passed; Android APK build/signature/checksum passed, while the exact-head API 36 instrumentation rerun remains in progress in CI run #757 attempt 3. Neither PR is hardware/UX accepted: physical LAN/hotspot/mDNS/radio testing for #80 and phone/tablet/TalkBack/font scaling/moderated task testing for #78 remain open. No requirement issue has passed all acceptance gates. `main` currently reports `protected=false`; the connected integration receives HTTP 403 for branch-protection details/configuration, so a repository administrator must enable and verify required checks and branch protection.

**Reconciled:** 2026-12-02  
**Runtime baseline:** PR #64 receiver replay persistence (`401c21c88b3c55e9623855fffcf90d153bcfc182`), test-only PR #66 capacity regression (`919a368891e774a5b4d093909bd332a9a8b1b8b41`), PR #71 TUN delivery/ACK integrity (`5e367eef2ecfb4bb8d404a60c8ef599eb3973686`) and PR #74 bounded TUN read backpressure (`8517f0bbd49ed9e236f2756de838a522dd109adb`). PR #71 makes receiver TUN delivery an explicit Boolean acceptance; the receiver commits its completion marker and sends ACK only after local TUN write/flush succeeds. PR #74 adds typed send/wait outcomes and a bounded 16-second producer wait only for temporary queue saturation. Each TUN packet captures a session before the blocking read; retry sends and DNS address lookup remain pinned to the original group router. Group replacement and VPN shutdown cancel the session without false timeout/drop reporting. Existing 32-packet durable retry queue, 15-second lifetime, four-attempt bound, wire format and offline-first routing are preserved. Exact-head PR #74 CI #638 passed 467 API 36 tests (0 failed, 0 skipped); Node 22 typecheck/build, offline infrastructure/security/roadmap validation, APK build/signature/checksum and artifact upload passed. Native E2EE #313 passed Rust Olm/Megolm tests, Android library build and ABI verification. The transport remains at-least-once: a crash between successful TUN delivery and durable receiver completion-marker commit can still cause redelivery. Per-destination fairness, multi-peer performance and physical-device acceptance remain open; #32/NET-03 is not closed.
**Rule:** This file is the active execution queue. Completed implementation tasks and superseded duplicate modules are intentionally omitted. Historical implementation evidence remains in `ROADMAP_AUDIT.md`, `meshnet-roadmap-integration-audit-v27.md`, and `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`. The populated scaffold is retained because it contains source, tests, specifications and external-evidence forms—not merely completed-task notes.


## P1 — additional local-network transport acceptance

### NET-04 — hotspot, infrastructure Wi-Fi and wired LAN interoperability
- The Android runtime now starts an NSD/DNS-SD TCP transport with the local mesh session. It can carry the same authenticated MeshNet frames over a phone hotspot, shared Wi-Fi access point, and Ethernet/USB-tethered LAN where Android exposes multicast service discovery.
- The Network screen now offers Android `WifiManager.startLocalOnlyHotspot` as an explicit user-controlled mesh-only hotspot. Android supplies SSID/credentials to a foreground dialog; the app releases the reservation on stop. This network has no Internet uplink and can be unavailable while ordinary tethering or another incompatible operating mode is active.
- Ordinary portable hotspot remains user-controlled in Android Settings when upstream Internet tethering is desired; MeshNet does not silently enable carrier tethering or persist the hotspot password.
- The NSD transport holds `CHANGE_WIFI_MULTICAST_STATE` / a `WifiManager.MulticastLock` while local service discovery is active, then releases it on shutdown. Verify mDNS on older Android 12/13 extension levels as well as newer foreground-managed multicast behavior.
- The current `targetSdk` is 36. Before targeting API 37, adopt the Android 17 `ACCESS_LOCAL_NETWORK` runtime permission (or a suitable user-mediated NSD service picker), and add denial/revocation UX. Do not bump target SDK without this migration.
- Discovery metadata is not an authorization boundary. Require the bidirectional identity-signed, encrypted `~LANH1` handshake (protocol-standard TTL, exact target; decoder TTL/hops invariant retained) to pass MeshRouter cryptographic checks and the local ACTIVE-roster/key-binding policy before a TCP socket becomes an active peer. Unknown/INCOMPLETE members must complete membership anti-entropy over another established transport first; do not expose group broadcast traffic over an unauthenticated bootstrap LAN socket.
- Pending and active TCP sockets share one eight-slot budget; unauthenticated handshakes time out after 10 seconds, and pending sockets are closed on mesh shutdown.
- The local TCP peer-address filter now also accepts RFC 4193 IPv6 unique-local addresses (`fc00::/7`) while continuing to reject global/public, loopback, any-local and multicast addresses. This targeted fix is under review in Draft PR #81 and is not yet in main; exact-head Android instrumentation is pending.
- Validate on physical phones across Android/OEM combinations: app-managed local-only hotspot, normal tethered hotspot owner-to-client, client-to-client, normal AP, AP/client isolation, multicast filtering, Wi-Fi-to-cellular transitions, multiple peers, relay routing, connection teardown/reconnect, and battery/data usage.
- Add a manual IP/port fallback for networks that suppress mDNS; evaluate Bluetooth Classic RFCOMM as an explicitly paired-device fallback. NFC may assist out-of-band bootstrap but is not a bulk data transport.

**Exit evidence:** two- and three-device physical test matrix with exact Android versions/OEMs, mDNS visibility, TCP connection and authenticated frame delivery, hotspot/AP isolation findings, reconnect/route-churn results, and resource measurements. Emulator/source tests alone do not close this item.


## P0 — security and messaging acceptance

### NOTIF-01 — Android notification privacy boundary
- Keep decrypted v6/v7 group-message payloads, private filenames, private recipient IDs and private-transfer errors out of Android foreground-service notifications and notification history; preserve detailed events only inside the active app UI.
- Keep ordinary connectivity/service state readable and distinguish generic group-message alerts from generic private-file activity alerts.
- Instrument the notification text mapping for positive/negative cases; test lock-screen visibility, notification history, wearable/companion mirroring and OEM-specific behavior on physical Android devices.
- Suppress routed-send operational notifications whenever their destination IDs or protocol metadata are private; retain generic status in the active app UI.
- Capture the prior visibility of a catalogue row before applying a revocation tombstone so private content IDs remain redacted after removal.
- Preserve owner, revision and visibility when the same already-private local file is selected again; re-publication must not silently create a new public generation.
- Decide whether a user-facing notification privacy preference is needed without weakening the safe default.

**Exit evidence:** exact-head Android instrumentation passes, including private republish and routed notification regressions; physical-device notification-shade/lock-screen matrix and privacy review are attached. A source helper test alone does not close this item.


### SEC-01 — device lifecycle and cryptographic acceptance
- Complete the owner recovery lifecycle: recover access without claiming transfer/export of a lost Android Keystore root key; define how existing group memberships are re-established and prove it with restart, loss and replay tests.
- **Owner-visible per-recipient ACK status validated on PR #79 exact head `03da79afb670a57d3c0844cfbbad35cf55939e5a`:** the owner dashboard reads the latest 100 revocation events and each required recipient's `PENDING` / `ACKNOWLEDGED` status and ACK timestamp. State is computed from immutable `required_recipients_json`, not just existing delivery rows; missing rows remain PENDING. `COMPLETE` is shown only when every required recipient from the signed snapshot has an ACK; an empty snapshot is `NO_RECIPIENTS`, never ACK-complete. A regression test deletes one delivery row and verifies the missing recipient remains PENDING. Exact-head CI #46907302440 passed Node 22, offline/security/roadmap validation and Android API 36 instrumentation (**475 passed, 0 failed, 0 skipped**); native E2EE #46907302315 passed.
- Keep global device revocation delivery resilient beyond peer polling: add durable retry scheduling, an explicit offline-peer expiry/reconciliation policy, and physical multi-device/process-death acceptance. The current client still fetches pending notices when the revocation inbox is refreshed; PR #79 does not add background retry scheduling.
- Complete real Android Keystore/JNI integration and multi-device interoperability for the opt-in Olm/Megolm path; commission an independent cryptographic review and close its findings.
- Establish the trust/identity policy boundary: the owner-root device registry and ten-device cap do not prove one physical human per identity.

**Exit evidence:** exact Android/native builds, instrumented recovery/revocation lifecycle tests, two-or-more-device protocol tests, and a dated independent security report with findings dispositioned.

### MSG-01 — reliable group delivery acceptance
- Validate v7 sender/receiver behavior on physical devices across disconnect, process death, membership change, replay, queue pressure and reconnect.
- Complete adversarial cross-layer protocol review and independent security review. Preserve the existing single SQLite transaction owner for message, snapshot, recipient and replay/receipt state; do not reintroduce parallel stores.
- Keep v7 explicitly opt-in and experimental until acceptance is complete; v6 compatibility is not equivalent to reliable v7 delivery.
- Define authenticated export/import, restore and owner-authorized deletion for pending outbox, quarantine and v7 delivery evidence. The active v6 queue is capped at 6,000 rows; frames beyond the 30-day protocol-validity window move transactionally to quarantine and are not replayed. The active service runtime uses `v7_group_outbox` / `v7_group_recipients` / `v7_group_receipt_events`: 2,000 messages, at most 512 recipients per snapshot and 100,000 total recipient rows; it fails closed at capacity. Only fully delivered `COMPLETE` and never-dispatched `CANCELLED` records are eligible for 90-day cleanup. `EXPIRED` (including partial delivery) and `QUARANTINED` evidence is retained; there is no export/restore or user-facing capacity-warning workflow yet. The separate legacy `delivery_*` helper/tables have 6,000 snapshot / 250,000 recipient / 250,000 receipt-event limits but are not called by the current foreground-service v7 runtime. Define terminal handling for departed/revoked members and recovery/capacity management; never silently prune pending, partial or quarantined evidence.

**Exit evidence:** physical multi-device test matrix, Android instrumentation results, protocol review and documented release decision.

## PR #62 — cancelled-message retention test (merged 2026-11-30)

- PR #62 was squash-merged as `9eaf4f90c57f66498a2a4541e8ca2c67a0088ff4`; it adds one API 36 instrumentation regression for cleanup of pre-dispatch CANCELLED v7 messages after 91 days.
- No production source changes. The test checks the outbox row and recipient snapshot are removed; the receipt-event assertion confirms no receipt can exist before a dispatch attempt (it is not evidence that a non-empty event set is pruned).
- Exact-head CI #588 and native E2EE #266 passed. The Android instrumentation task succeeded (449-test suite; no failures/skips reported in runner progress). No production source changed; PR #62 is merged.

## PR #61 — group delivery evidence retention (2026-11-30)

PR #61 was squash-merged into `main` as `4f7372462461afb1d93482747b7f684d4d7d4786`; candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` changed only the active v7 outbox cleanup predicate and its Android SQLite regression tests. Automatic 90-day cleanup now applies only to `COMPLETE` messages (every immutable snapshot recipient has a DELIVERED or READ receipt) and `CANCELLED` messages cancelled before dispatch. `EXPIRED` (including partial-delivery) and `QUARANTINED` records retain their immutable recipient snapshots and signed receipt events; there is no silent deletion of these records.

Exact-head MeshNet CI #581 passed Node 22 dependency installation/typecheck/production build, offline infrastructure and roadmap validation, APK build/signature/checksum, and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**). Native E2EE #260 passed Rust crypto tests and Android native-library/ABI checks. After merge, main native E2EE #261 passed; main CI #583 is the post-merge recheck. Emulator output showed transient console/ADB startup retries before recovering and completing all 448 tests. This is emulator evidence, not physical-device acceptance.

The fix does not implement export/import or restore. Retained EXPIRED/QUARANTINED evidence can still consume capacity; enqueue remains fail-closed when limits are reached. Physical multi-device acceptance, independent review, capacity-warning UX and authenticated export/recovery remain open.

## PR #66 — receiver replay-ledger capacity test (merged 2026-11-30)

PR #66 is test-only. It fills the 512-record receiver replay ledger and asserts that a new packet at capacity is neither delivered nor ACKed and that no live replay marker is evicted. Exact-head API 36 CI #605 passed **455 tests (0 failed, 0 skipped)**; native E2EE #280 passed. This covers the receiver-side fail-closed boundary; physical multi-peer capacity/performance and per-destination fairness remain open; bounded TUN read backpressure is implemented by PR #74.

## PR #71 — TUN write acceptance before receiver ACK (merged 2026-11-30)

PR #71 closes a false-ACK path in the receiver. `deliverPacket` now returns Boolean across the router/service boundary; the VPN service reports success only after TUN output `write()` and `flush()` complete. Missing listener/output stream and write/callback failure fail closed. The receiver writes no completion marker and sends no ACK on failure; sender retry remains bounded and unchanged. Local loopback and generated DNS responses return the actual TUN acceptance result.

Exact-head MeshNet CI #621 passed **457 Android API 36 tests (0 failed, 0 skipped)**; Node 22, offline infrastructure validation, APK build/signature/checksum and native ABI checks passed. Native E2EE #296 passed. This proves TUN file-descriptor acceptance in an emulator, not that the destination application consumed the packet. At-least-once crash window, destination fairness and physical-device acceptance remain open; bounded TUN read backpressure is implemented by PR #74.

## PR #74 — bounded TUN read backpressure and group-bound admission (merged 2026-11-30)

PR #74 was squash-merged as `8517f0bbd49ed9e236f2756de838a522dd109adb`; exact tested head `d997548d5e930070f446c1ca85d0abb6dbb02386`. It distinguishes `ACCEPTED`, `QUEUE_FULL`, `REJECTED` and `CANCELLED` sends, plus `AVAILABLE`, `TIMED_OUT` and `CANCELLED` capacity waits. Only `QUEUE_FULL` waits, for a bounded 16 seconds; permanent validation/routing/persistence failures reject immediately.

A per-packet admission session is captured before the blocking TUN read and pins send/retry to the original `MeshIpPacketRouter` and `MeshRouter`. DNS peer-address lookup is bound to the same router. Group replacement or VPN shutdown cancels the session and does not become a false timeout/drop or route a held packet through the next group. Capacity notifications follow durable ACK removal or durable expiry/terminal removal; explicit overlay shutdown wakes waiters.

Exact-head MeshNet CI #638 passed **467 Android API 36 instrumentation tests (0 failed, 0 skipped)**. Node 22 typecheck/build, offline security/infrastructure/roadmap validation, APK build/signature/checksum and artifact upload passed. Native E2EE #313 passed Rust Olm/Megolm tests, Android native-library builds and ABI verification. Codex Code Review completed with no findings or unresolved threads.

The queue remains globally bounded, not fairly partitioned per destination. Multi-peer fairness/throughput measurements, physical-phone/OEM VPN and radio behavior, process-death/network churn and destination-app consumption remain unverified. Keep #32/NET-03 open.

## P1 — network, data and runtime acceptance

### NET-01..04 — network convergence and device behavior
- Define deterministic authority and convergence for conflicting address claims across partitions and after partition merge.
- Verify VPN/DNS lifecycle, Private DNS, captive portal, OEM background restrictions, process death/restart and cross-device route recovery on physical Android devices.
- Exercise global application relay across independent regions, interruptions, queue pressure and loop/replay conditions. This is not a general IP/UDP VPN or satellite transport.

**Exit evidence:** deterministic partition/merge tests plus reproducible physical-device/network reports.

### DATA-01 — private files and durable storage
- Run Android SQLite/Keystore instrumentation for corruption, backup/restore, key loss, migration, revocation retry/ACK and recipient-grant supersession.
- Keep the source-backed storage inventory current: [`docs/PERSISTENCE_INVENTORY.md`](docs/PERSISTENCE_INVENTORY.md). It documents active owners and encryption boundaries but does not close the encryption/migration acceptance gates.
- Document and test the irreducible downloaded-copy boundary: revocation cannot erase plaintext already copied by a recipient.
- Complete independent security review of the private-file authorization, key-wrapping and storage lifecycle.

**Exit evidence:** Android instrumentation on supported API levels, restore/corruption matrix and security review.

## P1 — external services, governance and financial boundaries

### ISSUE-20 / ISSUE-21 / ISSUE-26 — authority and governance
- Validate owner-root linking, recovery, revocation and arbitration workflows in deployed service environments.
- Add trusted evidence/identity authority only through an explicit reviewed policy; device signatures and advisory tallies are not proof of factual claims or binding decisions.
- Complete legal/privacy review for identity, evidence retention, consent and arbitration. Arbitration remains advisory unless valid independent authority is established.

### ISSUE-23 — internet sharing
- Deploy and independently operate multiple gateway data-plane workers; connect routing/TUN only after security review, abuse controls, quota enforcement and fail-closed consent withdrawal are verified.
- Prove byte accounting end-to-end against real payload delivery. Current capacity reservation and receiver attestations are not independently payable evidence.
- Obtain legal-policy approval for provider offers and consent/withdrawal.

### ISSUE-24 / ISSUE-25 / PAY-01 — settlement and wallet
- Deploy and initialize the escrow program only after independent smart-contract/financial audit; establish trusted RPC/indexer operations, mint/program configuration and finalized-event monitoring.
- Validate bilateral debit/credit reconciliation, receiver evidence and reversal handling end-to-end in a controlled environment. Consent and a finalized event lookup alone are not payment completion.
- Keep offline `MESH-LOCAL-UNIT` vouchers explicitly local and non-monetary. Local journal replay checks do not prevent the same voucher being spent on another disconnected device.
- `ClusterMintConfirmation` remains deferred unless an SPL-token instruction path is introduced; do not apply an SPL mint allow-list to native SOL transfers.

**Exit evidence:** deployed audited contracts/services, finality and reversal tests, independent financial/legal review and clear user disclosures.

## P1 — QA, hardware and release

### UX-01 — task-based dashboard and accessibility acceptance
- Validate the React/WebView dashboard at 320 px width and on expanded Android windows, including increased system font/display scaling and keyboard navigation.
- Exercise the More menu, Escape/focus restoration, Android system Back, all eight retained destinations and common Home → Message/File/Network tasks with TalkBack.
- Run short moderated first-use sessions; record task completion, time, errors and observed confusion. AI-generated personas or simulated sessions are not user evidence.
- Re-run the exact-head source verifier, Node typecheck/production build and API 36 launcher/navigation instrumentation after UI/test changes.
- Inspect every rendered text/status state against its actual light/dark surface; the verifier's representative 4.5:1 checks are a regression guard, not a substitute for complete screen-level contrast review.

**Exit evidence:** exact-head CI passes; screenshots or recordings and a device/OS matrix are attached; TalkBack and font-scale findings are recorded; moderated task evidence shows no critical navigation/accessibility blocker. Emulator CI alone does not close this item.

### QA-01 — reproducible offline build
- Provision authentic Gradle wrapper JAR/distribution, Android SDK/build-tools and exact Gradle dependency cache on a trusted host.
- `package-lock.json` (lockfile v3) is committed from the exact `package.json` manifest. The historical generation run (CI run `46438318187`, PR #55 head `c776a6d7`) passed `npm ci`, TypeScript and the Vite production build. The web job keys its npm cache from this lockfile and installs only with `npm ci`; the later PR #60 exact-head Node 22 job also passed dependency installation, typecheck and production build.
- Provision the matching npm cache and prove installation in a clean network-isolated build. The lockfile pins the dependency graph but its tarballs still need a populated cache; do not claim offline installation until that test passes.
- Provision Rust/Anchor toolchain, reviewed Cargo lockfile and matching registry/git cache.
- Prove the documented offline build from a clean, network-isolated environment; do not fabricate binaries or lockfiles.

### HW-01 — physical-device acceptance
- Run BLE/GATT, Wi-Fi Aware/Direct, VPN, process-death, battery/performance and multi-region tests on a documented device/OS matrix.
- Attach reproducible logs and distinguish emulator evidence from physical-device evidence.

### REL-01 — production release gates
- Finalize license and privacy/support disclosures, production signing custody, signed AAB provenance, branch/release governance, store review and rollback/incident procedures.
- Do not infer production readiness from PR CI, debug APK assembly or source-wiring counts.
- Configure a GitHub ruleset for `main`: require pull requests, block force-push/deletion, and require the Node 22 build/typecheck, offline infrastructure/roadmap validation, Android API 36 instrumentation and native E2EE checks. As checked on 2026-11-30, the branch API reported `protected=false` and the repository/inherited ruleset queries returned no rulesets; the branch-protection details endpoint was inaccessible to the connected integration, so an administrator must verify and apply the required settings.

---

## Explicitly not backlog items

The following are implemented or intentionally superseded and must not be re-added as duplicate work without a new failing regression:

- Local offline-wallet voucher signature/journal integrity and nonce/recipient/asset conflict checks are wired before outgoing commit. They remain local-only.
- Owner-signed, group-scoped device approval cache and authenticated member-key retrieval are wired. This is not global revocation or recovery.
- The ten v27 partial control-plane/application adapters are present; their external deployment, authority and product acceptance limits are listed above.
- Fifteen source modules are superseded by active SQLite/Keystore, router/receiver or vodozemac adapters. Do not instantiate parallel stores, replay authorities or cryptographic session managers.
- The nested `roadmap-scaffold.zip` and expanded `roadmap-scaffold/` are implementation work products and must remain synchronized. Do not delete populated source/test/spec/evidence files merely to reduce documentation volume.

## Verification note

PR #51's focused CI evidence remains historical (236 Android API 36 tests). Afterward, test-only PR #57 was merged into `main` as `db5c472decd73fe0dfe6e842010a58a296ae3972`. Exact-head CI for PR #57 passed Node 22 typecheck/Vite build, offline infrastructure and roadmap validation, Android APK assembly/signature/checksum, the full API 36 emulator instrumentation suite (435 passed, 0 failed, 0 skipped), Rust E2EE tests (6 passed), native library build and both ABI checks. This is emulator/CI evidence only; it does not close physical-device, production-service, legal, independent-audit or release gates. Re-run relevant checks whenever code changes.

PR #60 was squash-merged as `6555b75f213d5664967b3720fe354d83b1734119`; its exact candidate checks passed CI #577 and native E2EE #257. PR #61 was squash-merged as `4f7372462461afb1d93482747b7f684d4d7d4786`; its exact candidate checks passed CI #581 with API 36 (**448/448, 0 failed, 0 skipped**) and native E2EE #260. Main native E2EE #261 also passed on the merge commit. Subsequent docs-only mainline workflows are tracked separately. Physical-phone, OEM, BLE/Wi-Fi interoperability, MWA/Devnet confirmation, TalkBack/visual review and independent cryptographic review remain open.
