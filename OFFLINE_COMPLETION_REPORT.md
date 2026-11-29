# MeshNet offline consolidation report

This report describes the single source bundle and separates completed local edits from work that cannot be truthfully marked complete in this offline environment.

## Completed in this consolidation pass

- Fixed `MeshQueueStore.clearAll()` so the explicit forget-credentials action clears, in one SQLite transaction, outbox rows, received replay IDs, directed targets, group-delivery receipt events, recipient rows, immutable delivery snapshots, and quarantined outbox/replay records.
- Added `forgettingCredentialsClearsOutboxSnapshotRecipientsAndReceiptEvidence` to the Android instrumentation suite.
- Added `tools/verify_source_bundle.py` for offline checks of required source files, JSON syntax, and Android XML syntax.
- Updated the roadmap's storage-boundary description: outbox and delivery ledger are in `meshnet-outbox.db`; membership events remain in `meshnet-group-membership.db`.
- Updated offline build documentation to reflect the exact current blockers and to avoid presenting structural checks as a successful build.

## Current source inventory

- Android production Kotlin sources: 29 files.
- Android instrumentation test sources: 25 files.
- Android manifest and XML resources: present and parse successfully.
- React/Vite dashboard sources and configuration: present.
- Solana Anchor program source and Cargo manifests: present.
- Product documentation, architecture, security notes, release test plan, and development roadmap: present.

## Still incomplete — do not treat these as implemented

### Build reproducibility

The archive/environment still lacks a genuine Gradle Wrapper JAR and scripts, Gradle 9.3.1 distribution/cache, npm lockfile and installed dependencies, Android SDK Platform 37 and Build Tools 37.x, Cargo.lock, Cargo registry cache, Rust toolchain, and Solana/Anchor CLI. They cannot be synthesized safely from dependency declarations. `mobile/scripts/collect-offline-cache.sh` can collect these only from a trusted, already-provisioned machine.

### Group delivery runtime

The signed immutable snapshot and per-member receipt data structures and local persistence primitives exist. The production `MeshRouter`/`MeshForegroundService` path still sends group messages through the generic outbox path. The current v6 generic ACK is not a signed per-member v7 receipt and must not be interpreted as one. Router/service/UI integration, protocol-versioned signed receipt transport, and terminal-state handling remain unfinished. This pass deliberately does not add a shortcut that could produce false delivery claims.

### Security and device verification

No Android APK build, Kotlin compilation, instrumentation run, web typecheck/build, Solana program build, connected-device test, BLE/Wi-Fi Direct/Wi-Fi Aware interoperability test, or security audit was completed in this environment. The database is not thereby proven encrypted at rest, and the observed membership roster is not globally authoritative.

## Checks actually executed in this environment

- `tools/verify_source_bundle.py`: passed required-file, JSON, and XML structural checks.
- `bash -n` on the three offline shell scripts: passed.
- Independent Python XML parse of Android manifest/resources: passed.
- `mobile/scripts/verify-offline-bundle.sh`: correctly reported 8 missing prerequisites and 2 additional notices; exit status 1.
- Gradle, Android SDK, Cargo/Rust, npm dependencies, and Gradle caches were not available, so compile/build/device tests were not run.

## Recommended next steps

1. On a trusted connected build machine, provision the exact declared toolchain and dependency versions, generate lockfiles from verified metadata, and run all web/Android/Solana builds and tests.
2. Use `mobile/scripts/collect-offline-cache.sh` to collect the resulting toolchains and caches, excluding all signing keys and wallet secrets.
3. Transfer that cache bundle into the offline environment and repeat all builds with offline flags.
4. Implement the protocol-v7 group delivery slice as a separate, test-driven change: durable snapshot creation at send time, signed per-member receipt frames, strict snapshot/key/identity checks, atomic receipt persistence, and truthful UI state. Do not retire a group message until every member in its immutable snapshot reaches a valid terminal state.
5. Run two-or-more-device tests for offline recipients, duplicate/reordered receipts, restart recovery, member join/leave races, and transport changes.

## Compatibility note

No previously released app database is assumed. No migration from `meshnet-group-delivery.db` is introduced. Existing schema evolution remains forward-only through the current SQLite helper versioning.

## Additional continuation work

- Added `mobile/scripts/build-offline.sh`, which runs debug assembly and local
  unit tests with Gradle `--offline`, and optionally connected instrumentation
  tests with `--connected`. It refuses to proceed when prerequisite checks fail.
- Consolidated `check-offline-prerequisites.sh` into a compatibility entry point
  that delegates to `verify-offline-bundle.sh`, avoiding two divergent checks.
- Documented the exact offline build commands in `OFFLINE_BUILD_STATUS.md`.

## Latest local verification snapshot

Environment observed during this continuation: OpenJDK 21.0.12.1, Node.js
22.16.0, and npm 10.9.2. The authoritative offline prerequisite check reports
8 missing prerequisites and 2 notices: Gradle 9.3.1/complete wrapper, wrapper
JAR, Android SDK Platform 37, Android Build Tools 37.x, npm lockfile, installed
web dependencies (or an adequate locked cache), Gradle dependency cache, and
`solana/Cargo.lock`; Rust/Cargo and its registry cache are also absent.

The source-structure verifier passed; all shell scripts passed `bash -n`.
The offline prerequisite check exited 1 as expected. No Gradle build, Kotlin
compile, Android instrumentation test, npm build/typecheck, or Solana build was
run. This is an explicit blocker report, not a passing build claim.


## Roadmap continuation pass — 2026-11-29

See `ROADMAP_EXECUTION_REPORT.md` for the detailed work log and remaining gates. This pass corrected MSG-01 status documentation, changed misleading v6 receipt UI events to accurately describe directed receipts and unavailability of per-member group confirmation, and added packet MTU/malformed-fragment instrumentation test source. The source validator, shell syntax checks and Python syntax check passed. Android/web/Solana builds and all device/external gates remain unverified because their required toolchains, dependency caches, hardware or independent reviewers are unavailable in this offline environment.


- Offline-library removal now persists owner/content/revision-bound tombstones and replays versioned ephemeral revocations on reconnect; the v1 fallback remains best effort, per-peer ACKs are not implemented, and downloaded copies are not remotely deleted.

- Added an origin-bound `~L1R|<content-sha256>` catalogue revocation message. A receiver removes a remote catalogue entry only when the authenticated frame origin matches the entry's recorded provider.
- Offline-library removal now persists owner/content/revision-bound tombstones and replays versioned ephemeral revocations on reconnect; the v1 fallback remains best effort, per-peer ACKs are not implemented, and downloaded copies are not remotely deleted.
- Added instrumentation source for owner-only remote revocation and local-copy removal.
- Updated the dashboard action label to “Remove local copy” and disclosed that disconnected peers may retain the listing until the seven-day TTL and that already-downloaded copies cannot be remotely erased.
- This is not durable revocation: there is no offline-peer acknowledgement/retry protocol or remote deletion of downloaded copies. Private/unicast file authorization remains open. Android instrumentation was not run in this environment.

## Latest source-to-roadmap reconciliation — 2026-11-29

The current source snapshot is reconciled in `ROADMAP_AUDIT.md` and `ROADMAP_BACKLOG.md`. Confirmed stale statements about the third delivery database, missing atomic Outbox/Snapshot transaction, membership pagination, and VPN retry were corrected in the relevant protocol, preservation and release-test documents. The actual production group sender still does not invoke `enqueueGroupMessage`, and protocol v7 receipt routing remains open. At that checkpoint, the product acceptance checklist stood at 12/48 (25.0%); the detailed engineering checklist at 32/78 (41.0%). The latest engineering count is updated in the subsequent MSG-01 hardening entry. The nested `roadmap-scaffold.zip` keeps its 151 blank placeholders intentionally empty and catalogs each one in `STATUS_REGISTER.csv`.


## Latest offline source correction — membership sync group isolation

Membership sync cursors are now stored per group, peer and remote store. Schema-v2 cursors without a group identifier are preserved in a quarantine table and never reused as active cursors. Switching group credentials clears the prior group's local event/cursor state and aborts the switch if that cleanup fails; explicit forget clears all membership history and rotates the local store identity. New instrumentation test source covers these cases. This is not yet Android-build-verified because the required Gradle/SDK toolchain and dependency caches are absent.


### Focused verification for membership cursor isolation

- `tools/verify_source_bundle.py`: PASS, including new source invariants and regression-test presence.
- Changed `MeshGroupMembershipStore.kt` and `MeshMembershipSyncProtocol.kt`, plus their two modified instrumentation test sources, compiled with `kotlinc 1.9.0` against temporary Android/JSON/JUnit API-shape stubs. This validates Kotlin syntax and the exercised method signatures only; it does not validate the real Android framework or Gradle project.
- A Python `sqlite3` simulation passed for v2 cursor quarantine, v3 cursor isolation by group, and group-reset store-ID rotation.
- Android instrumentation and full app build remain NOT RUN because Gradle Wrapper JAR/scripts, the Gradle distribution/cache and Android SDK Platform 37 are absent.


## NET-04 packet-boundary regression addition

Added Android instrumentation source for truncated DNS/UDP frames (declared UDP length beyond the available bytes, shorter than the UDP header, and truncated UDP header) and reconciled the existing packet-boundary/fragment regression cases. Android instrumentation remains unexecuted. At that earlier checkpoint, the detailed checklist recorded 32/78 (41.0%); product acceptance remained 12/48 (25.0%).


## DATA-01 revocation replay update

Offline-library publication records now have random generation IDs. Local and remote revocation tombstones persist in the AtomicFile catalogue, are replayed over v2 authenticated ephemeral controls on reconnect, and are bounded to 512 entries globally / 128 per origin for eight days. V1 broadcast compatibility remains. Four regression-test sources cover persistence, stale legacy ads, republish generations and delayed old revocations. Per-peer ACKs and remote deletion of downloaded copies remain open; full Android instrumentation is still not run.


## DATA-01 group isolation update

Follow-up re-audit found the earlier namespace claim was not wired: the namespace helper was unused and the library constructor still selected one shared root. The current implementation now requires an explicit group ID, stores all library state beneath a SHA-256-derived group namespace, restores only the namespace selected by the encrypted saved credential, detaches the old namespace during group changes and deletes all namespaces on explicit credential forgetting. Tests cover cross-group catalogue/blob isolation and credential-forget cleanup. No unscoped pre-release catalogue migration is assumed. Encryption-at-rest and physical-media erasure remain open.


## Follow-up source correction (2026-11-29)

A source-vs-report mismatch was corrected: group namespace isolation is now wired through `MeshOfflineLibrary(context, groupId)` and the service lifecycle instead of relying on an unused helper. Stale advertisements now return a normal rejection rather than throwing, matching the existing test contract. The source verifier was updated to assert the actual constructor, service lifecycle and regression-test names. Android tests remain unexecuted because this offline workspace has no Gradle Wrapper JAR/distribution or Android SDK.

## Previous consolidated archive — v4 (historical, 2026-11-29)

- Output: `meshnet-source-roadmap-audited-v4.zip` (superseded by v5 below).
- Outer ZIP contains 118 files, including the standalone `roadmap-scaffold.zip` inside the source root.
- Nested roadmap archive validated independently: 151 intentionally empty placeholder files and 151 matching status-register entries are preserved; all six index/register documents remain readable.
- Outer and nested ZIP integrity checks pass. `tools/verify_source_bundle.py`, shell syntax checks and focused Kotlin source/type-shape validation pass.
- Not a self-contained offline build kit: the Gradle wrapper/JAR/distribution, Android SDK Platform 37/Build Tools, Gradle dependency cache, npm lock/cache and Cargo lock/toolchain remain missing as enumerated in `OFFLINE_BUILD_STATUS.md`.


## DATA-01 AtomicFile commit rollback update (2026-11-29)

A persistence failure could previously leave in-memory publication/remote/pending state ahead of the durable catalogue. The current implementation snapshots the state before these mutations, restores it if `AtomicFile` commit fails, and removes newly unindexed blobs. Regression-test source now injects write failures for local publication, pending-state mutation and download promotion; the failed download path restores the remote/pending state and removes the new unindexed blob. The test source is type-checked but not run on Android here.


## Latest consolidated archive — v5 (2026-11-29)

- Output: `meshnet-source-roadmap-audited-v5.zip`.
- Includes the v4 group-isolation correction plus DATA-01 catalogue commit rollback and three fault-injection test sources for publication, pending-state and download-promotion failures.
- The changed `MeshOfflineLibrary.kt` and `MeshOfflineLibraryTest.kt` type-check with the temporary Kotlin/API stubs; the focused rollback harness passes.
- Outer archive retains 118 files and contains the independent `roadmap-scaffold.zip`; the nested archive retains 151 empty placeholders and 151 matching register entries.
- Outer and nested ZIP integrity checks are run during packaging. The exact SHA-256 is supplied in the delivery message.
- Full Android/Gradle, instrumentation, Vite and Solana builds remain blocked by the absent offline toolchains and caches listed in `OFFLINE_BUILD_STATUS.md`.


## MSG-01 generic ACK hardening — 2026-11-29

The durable Outbox layer now prevents generic v6 directed-ACK handling from retiring group broadcasts, even when stale `directed_targets` metadata exists. Target registration, ACK validation and message retirement each enforce that a queued frame is a directed MESSAGE to the exact destination and that no immutable group snapshot exists. Regression-test source covers stale-row injection, signed group snapshot isolation and directed-unicast compatibility. The changed store and queue test source passed Kotlin syntax/type-shape compilation with temporary API stubs; Android instrumentation and full Gradle build remain unexecuted.


## MSG-01 receipt chronology hardening — 2026-11-29

Snapshot verification now rejects timestamps more than five minutes in the future. Receipt persistence rejects a validly signed member receipt if its timestamp predates the immutable message snapshot. A focused regression test source proves that this receipt is not added and cannot advance delivery progress. Queue store, delivery ledger and queue/ledger instrumentation sources pass Kotlin type-shape compilation with temporary API stubs; actual Android SQLite/JUnit instrumentation remains unexecuted.


## SEC-01 threat-model draft — 2026-11-29

Added `docs/SECURITY_THREAT_MODEL.md` as a source-derived working draft with assets, trust boundaries, attacker models, current protections, open threats, required invariants and release gates. It does not choose an audited session protocol, replace an independent security audit or close SEC-01. The v7 design proposal is linked as a separate draft.


## MSG-01 ACK origin defense in depth — 2026-11-29

The authenticated ACK sender ID now flows from `MeshRouter` into `MeshQueueStore.acknowledge(messageId, receiptOrigin)`. SQLite rechecks that sender against the actual directed frame destination (or the persisted destination marker for a direct send with no queued frame) before deleting. Wrong-origin ACKs leave the message intact. Router, queue and ledger test sources pass focused Kotlin type-shape compilation with temporary API stubs; Android instrumentation remains unexecuted.

## Router-to-SQLite ACK-origin integration — 2026-11-29

The ACK callback now propagates the authenticated frame origin to SQLite. An integration test source uses a deliberately permissive Router validator and confirms that the storage layer still rejects an attacker-origin ACK and accepts the intended destination's ACK. Kotlin type-shape compilation passed with temporary API stubs; the test has not run on Android.

## Protocol and threat-model drafts — 2026-11-29

Added `docs/PROTOCOL_V7_DESIGN.md` and `docs/SECURITY_THREAT_MODEL.md`. They are draft artifacts only and do not count as implemented v7 or approved security review.


## v21 integration and executed validation (2026-11-29)

The latest source update adds the vodozemac Olm/Megolm provider path in Rust JNI source, Android coordinator, signed provider identity/OTK protocol, per-device direct Olm sessions, per-member Megolm key distribution, membership-generation-bound group epochs, strict encrypted FIFO outbox and Keystore AES-GCM state vault. E2EE is explicit per-group opt-in and fail-closed; no implicit legacy/plaintext fallback is used. The governance appeal payload validation mismatch was fixed and regression-tested.

Executed evidence: 15 Python infrastructure tests passed; 124 pure JVM roadmap tests passed; Kotlin/JCA P-256 protocol harness passed; E2EE coordinator Kotlin shim compilation passed; epoch gate passed; 85 live wiring assertions and 38 private-file authorization checks passed; E2EE/SQL/source/workspace/Compose checks passed. The nested roadmap ZIP is verified against the expanded tree (151 original roles, 231 registered products, 232 non-empty files).

Still unverified: Rust/vodozemac native build and JNI ABI, Android Gradle/APK/Keystore instrumentation and phones, Docker/PostgreSQL/Caddy/Coturn deployment, npm web build, Anchor build/Devnet, public TURN and gateway behavior, independent crypto/financial audit. These require toolchains, dependencies, credentials, hosts or hardware that are absent from this offline environment. See `meshnet-roadmap-audit-v21.md` and `meshnet-offline-validation-v21.md`.


## v25 module connection and boundary reconciliation — 2026-11-29

- Active source wiring was updated for the VPN network-generation/DNS guard, explicit VPN consent recovery, foreground-service lifecycle gate, IPv4 MTU/fragment bounds, fail-closed IP address conflict resolution, route safety, WebRTC call lifecycle, Devnet-only native SOL guard and V6 compatibility policy.
- `ROADMAP_IMPLEMENTATION_STATUS.csv` and the nested `roadmap-scaffold/STATUS_REGISTER.csv` now agree on 238 unique work-product records. There are 102 roadmap Kotlin main sources and 64 roadmap Kotlin test sources.
- The current source-to-runtime measure is 62/102 main-source entries connected or release-gated and 40 source-only. Each of the 40 has a module-specific disposition in `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`; this is not reported as full feature completion.
- Final v25 validators, v23 (8) and v25 (10) focused JVM tests, and all 15 Python infrastructure tests passed. The v24 revocation harness rerun exceeded the execution limit and is explicitly recorded as not completed. See `meshnet-offline-validation-v25.md` for exact scope and unavailable external gates.


## v26 module connection continuation — 2026-11-29

Per user instruction, this pass prioritizes code completion and live module wiring; **no tests, source validators, compiles or builds were run**.

- Added `GroupPolicyFeatureProjection` to connect signed policy journal events to the existing report/appeal state guard, typed endorsement policy, per-member abuse-resistant reputation scoring and local tenure eligibility. Reports remain OPEN/advisory; evidence content is not replicated; the independent evidence verifier defaults to deny; arbitration tallies never produce binding decisions.
- Connected that projection from `MeshForegroundService` through `MainActivity` runtime JSON and `PhoneWorkspace`, including recent reports, endorsements, per-member score/evidence counts and advisory arbitration tallies. Tightened endorsement/reputation payload validation to require evidence digests and bounded -5..5 weights.
- Connected `ByteAccurateMetering` to actual `MeshIpPacketRouter` logical-packet acceptance/delivery points. `AndroidGroupDeliveryRuntime` persists counters through the existing encrypted group SQLite/Keystore blob adapter. The dashboard labels aggregates as bounded recent diagnostic traffic and clearly excludes public gateway/billing usage.
- Hardened source boundaries in the existing mutation, quota, manager-transition, Sybil, endorsement, reputation, report/evidence, relay allocation, service-consent, dual-signature, receiver-accounting, wallet-finality, double-spend and arbitration policy modules. These modules remain gated unless their owner, evidence, consent, trusted registry or settlement verifier is actually configured.
- Updated root and nested registers in lockstep: 240 work-product records, 151/151 original roadmap slots, 104 Kotlin main sources and 64 Kotlin test sources. The register now marks 69/104 as live/runtime-adapter/experimental/release-gated and 35 as source-only. This is not a feature-completion score.

The v26 archive is a source-only continuation. No claim is made for Gradle/Android compilation, APK/AAB generation, Android instrumentation, Rust/JNI/Anchor builds, web production build, multi-device acceptance, public gateway operation, global consensus, payment settlement or independent audit.


## v26 further source-completion pass (2026-11-29)

The control-plane integration was continued beyond the typed journal projection and private-overlay meter: signed proposal create/list/vote actions are exposed in the Android group dashboard; the optional restricted CONNECT gateway's owner quota and one-use session credential issuance are exposed through the native service; and the Wallet dashboard can query finalized escrow events from the existing indexer status API. The backend returns only the requesting member's own vote. Gateway credentials are memory-only and removed after expiry or quota update. A protocol-label mismatch in gateway response validation was corrected to the actual descriptive HTTP CONNECT/TCP 80/443 value.

No test, source validator, compiler or build was run in this continuation, as requested. The earlier v25 test results are historical and are not evidence for the v26 edits. The online operations require a configured/deployed control plane; the gateway and settlement indexer require their own operator profiles and secrets. Proposal outcomes do not mutate roles or execute payments; gateway does not become a full IP/UDP VPN; settlement lookup does not transfer funds or reconcile the offline wallet.


## v26 message-mutation path correction (2026-11-29)

Manual call-path inspection found that the existing `MessageEditDeleteExpiry` policy was already connected: the PhoneWorkspace author controls invoke the native bridge and service; the E2EE coordinator fetches authoritative message revision/author/expiry, signs the mutation with the device key, applies local policy, re-encrypts edits via Megolm, calls the signed revision-checked control-plane route, and persists the new revision/deleted marker in encrypted owned-message history. The roadmap status was stale and falsely said the UI/store were not wired. Both root and nested registers were corrected to `LIVE_APP_INTEGRATION_CONNECTED`; source-wiring changes from 69/104 to 72/104, source-only from 35 to 34. This is E2EE opt-in only; pending offline CREATE events cannot be changed until accepted.

The gateway quota API also now strictly rejects non-JSON-integer quota values rather than coercing booleans, strings or decimal floats. No tests, validators, compilers or builds were run.


## v26 owner manager lifecycle app path correction (2026-11-29)

Manual call-path inspection confirmed that the owner manager registry and suspend/replace actions are already exposed by `MainActivity` and `MeshForegroundService` and are consumed by the `PhoneWorkspace` Group screen. The existing policy creates a P-256 owner-bound authorization tied to action, target and generation; the control plane checks owner membership/signature, ACTIVE target membership, replacement eligibility and generation, then updates manager records and member role in one transaction. The register previously omitted this app path. Both registers now classify `ManagerSuspensionAndReplacement` as `LIVE_APP_INTEGRATION_CONNECTED`, bringing the source-wiring measure to 72/104 and source-only to 32/104. Proposal votes do not automatically execute manager changes.

No test, source validator, compiler or build was run.
