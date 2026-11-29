# Offline build completeness report

This report describes the contents of the source archive as received and the additions made during the offline packaging pass. It does not claim that an APK was built or that all dependency artifacts are cached.

## Present in the received archive

- Android application sources under `mobile/app/src/main/java`.
- Android instrumentation tests under `mobile/app/src/androidTest`.
- Android manifest and Gradle Kotlin build scripts.
- React/Vite dashboard sources, TypeScript configuration, and Vite configuration.
- Solana Anchor program sources and Cargo manifests.
- Project documentation, roadmap, release test plans, CI workflow, and Dependabot configuration.

## Added in this pass

- A vector launcher icon at `mobile/app/src/main/res/drawable/ic_meshnet.xml`.
- App-name and brand color resources under `mobile/app/src/main/res/values`.
- Manifest references to the launcher icon and string resource.
- `mobile/scripts/check-offline-prerequisites.sh`, which checks the local toolchain, Android SDK, npm install, npm lockfile, and Gradle cache before an offline build is attempted.

## Missing from the received archive / not safely reproducible here

- No Gradle Wrapper scripts or `gradle-wrapper.jar` were included. A wrapper cannot be made self-contained without the authentic wrapper JAR and the matching Gradle distribution.
- No `package-lock.json` was included. Generating it with npm in offline mode was attempted, but npm reported that the required package metadata was not present in its local cache. No fabricated lockfile was added.
- No `node_modules` dependency tree was included, and the local npm cache did not contain the required package metadata. The web dashboard therefore cannot be rebuilt offline from this archive alone.
- No Gradle dependency cache, Android SDK Platform 37, or Android build-tools were available in this environment. They are machine-local toolchain components and were not fabricated or copied from unrelated installations.
- No `solana/Cargo.lock` or Cargo registry/source cache was included. Solana dependency resolution is therefore not reproducible offline from this archive alone.
- No prebuilt dashboard `dist/` was included. The Android Gradle build generates and bundles it from the web project sources.

## Build and test status

No Android APK build, full Android/Kotlin project compilation, instrumentation test, web typecheck, or Solana program build is claimed as successful in this pass. A later focused compile of `MeshIpPacketRouter.kt` with a temporary Android Base64 shim is documented below; it is not a substitute for the Android build. The environment did not contain the required offline toolchains/dependency caches. Run `mobile/scripts/check-offline-prerequisites.sh` on the target build machine before attempting an offline build.

## Important scope note

The repository's roadmap remains the source of truth for unfinished product work. Packaging completeness does not imply that partially implemented runtime features (including end-to-end group delivery) are complete. No database migration from a previously released application is introduced; this project has no released legacy app database compatibility requirement.

## Additional offline-preparation files added in the final consolidation pass

- `mobile/gradle/wrapper/gradle-wrapper.properties` pins Gradle 9.3.1. This is only the wrapper configuration; it does not replace the absent wrapper JAR/scripts or the Gradle distribution.
- `mobile/scripts/verify-offline-bundle.sh` performs a strict network-free prerequisite inventory.
- `mobile/scripts/collect-offline-cache.sh` copies pre-existing Gradle, npm, Cargo, Rust, and Android SDK caches from a provisioned machine. It never downloads dependencies and intentionally does not collect credentials.
- `OFFLINE_DEPENDENCIES.md` records declared versions, files actually added, and all remaining missing artifacts.
- `OFFLINE_BUNDLE_CONTENTS.md` summarizes the source archive and its limitations.

The actual Gradle wrapper JAR/scripts, npm lockfile and node_modules, Gradle artifact cache, Android SDK Platform 37/Build Tools 37.x, Cargo lockfile and registry cache, Rust/Anchor toolchain are still absent. These cannot be manufactured from the manifest files. The cache collection script is provided to assemble them from an already provisioned trusted machine for transfer into an air-gapped environment.


## Consolidation work after the previous archive

- Fixed `MeshQueueStore.clearAll()` so explicit credential-forget cleanup also removes immutable group-delivery snapshots, recipient rows, receipt-event evidence, and quarantined replay/outbox records in the same SQLite transaction.
- Added an Android instrumentation regression test covering deletion of the outbox frame, snapshot, recipient progress and receipt evidence. The test source is present but was not executed in this environment.
- Added `tools/verify_source_bundle.py`, a network-free structural validator for required source/configuration files and JSON/XML syntax.
- Corrected the roadmap's database-boundary note: outbox and delivery ledger share `meshnet-outbox.db`; membership remains in its own `meshnet-group-membership.db`.

The production send path is still not integrated with immutable recipient snapshots and signed per-member receipt frames. Existing v6 generic ACKs cannot safely substitute for the protocol-v7 receipt format. This remains an explicit functional blocker, not a completed feature.

## Offline build execution

Use `mobile/scripts/verify-offline-bundle.sh` for the authoritative, network-free
prerequisite check. Once it passes, run `mobile/scripts/build-offline.sh` to
execute `:app:assembleDebug` and `:app:testDebugUnitTest` with Gradle's
`--offline` flag. Run `mobile/scripts/build-offline.sh --connected` only when an
Android device/emulator is attached and the matching Android test runner is
installed; this additionally runs `:app:connectedDebugAndroidTest`.

The compatibility script `mobile/scripts/check-offline-prerequisites.sh`
forwards to the authoritative verifier so the two entry points cannot drift.
These scripts do not download tools, create fake lockfiles, or manufacture
binary caches. They stop before Gradle starts if required inputs are absent.


## Latest focused source validation (2026-11-29)

- `tools/verify_source_bundle.py`: PASS.
- `bash -n mobile/scripts/*.sh`: PASS.
- `python3 -m py_compile tools/verify_source_bundle.py`: PASS; generated `__pycache__` is excluded from source archives.
- `MeshIpPacketRouter.kt`: compiled independently with `kotlinc` using a temporary compatibility shim for Android's Base64 API. A local harness passed packet-loss retry, ACK, duplicate suppression and retry-expiry scenarios. This does not validate Android framework integration.
- Added an instrumentation test source for directed file-transfer checkpoint identity. It has not been run because Gradle/Android SDK and the matching emulator/device are unavailable.

The complete Android project still cannot be built in this workspace: `mobile/gradlew`, `mobile/gradlew.bat`, `mobile/gradle/wrapper/gradle-wrapper.jar`, Android SDK Platform 37 and Gradle caches are absent. npm lock/cache, Cargo lock/cache and Rust/Anchor toolchains are also absent.


## Source-only follow-up verification (2026-11-29)

- Corrected the DATA-01 group namespace implementation after finding the previous namespace helper was unused. The constructor now requires a group ID; service startup derives the active namespace from the encrypted saved credential, group unlock selects the matching namespace, credential change detaches the previous namespace, and explicit credential forgetting removes all namespaces.
- Stale but otherwise well-formed offline-library advertisements now return a normal rejection (`false`) to match the test contract; malformed and excessive-future timestamps remain invalid.
- Added instrumentation regression source for cross-group catalogue/blob isolation, stale versioned-ad rejection and credential-forget namespace cleanup. Updated the source verifier to reject unscoped `MeshOfflineLibrary` construction.
- The changed `MeshOfflineLibrary.kt` compiled with `kotlinc` 1.9.0 against temporary Android/JSON API stubs. A focused local harness passed hashed group-directory isolation, stale-ad rejection, future-timestamp rejection and all-namespace cleanup. This does not execute Android framework, AtomicFile, database or instrumentation behavior.
- `tools/verify_source_bundle.py`, `bash -n mobile/scripts/*.sh` and Python bytecode compilation pass. Full Gradle/Android/Node/Anchor builds remain blocked by the missing toolchains and offline caches listed above.

- Follow-up DATA-01 fault handling: `MeshOfflineLibrary` now restores its catalogue maps after failed durable commits for publish, remote advertisements, pending transitions and download promotion. A Kotlin harness with an injected pre-persist failure passed the publish and download-promotion rollback paths and verified unindexed blob cleanup; actual Android `AtomicFile` fault injection is still pending.


## v14 consolidated validation update (2026-11-29)

The offline-only Kotlin roadmap harness now runs 95 pure-JVM test methods with zero failures. Source/SQLite model/registry checks are separate and do not replace Android builds. `mobile/scripts/verify-offline-bundle.sh` currently reports eight missing build artifacts and two notices. The installed Node/npm can invoke TypeScript, but `npm run lint` fails because React, lucide-react, Vite/Tailwind and Node type packages are not present; no network install was attempted. Cargo, rustc and Anchor are absent. The durable VPN retry queue has group-scoped encrypted SQLite source integration, but Android Keystore/SQLite Instrumentation and real process-death/OEM tests remain not run. See `OFFLINE_VALIDATION_V14.md` and `ROADMAP_AUDIT.md` for the consolidated current status.


## v16 continuation — private-file integration and offline verification

The v16 source bundle adds active private-file grant/request enforcement and native/WebView controls for choosing an ACTIVE key-verified recipient, publishing a private file, and granting or revoking one recipient. UI labels are truncated device IDs, not user-verified identity names; the app tells the owner to confirm the recipient's device identity out of band. The privacy model is an application-level READ/DOWNLOAD gate, not per-recipient end-to-end encryption, and it cannot erase downloaded copies.

The v16 offline roadmap harness completed **106 tests, 0 failures**; 39 static private-file wiring guards passed; source/workspace/SQL verifiers passed; shell syntax and Python bytecode checks passed. The archive still lacks Gradle/wrapper distribution and JAR, Android SDK Platform 37 and Build Tools 37.x, npm lockfile/dependencies, Gradle dependency cache and Cargo.lock. Cargo/Rust/Anchor and Cargo registry cache are also absent. `npm run lint` exited 2 with missing React, React DOM, Lucide, Vite/Tailwind and Node type dependencies. No Android app build, dependency-backed Vite/TypeScript build, Rust/Anchor build or physical-device test is claimed. Product acceptance remains 12/48 (25.0%); detailed engineering progress remains 38/84 (45.2%).


## v19 source integration update (2026-11-29)

The v19 working tree connects an experimental, explicit-opt-in v7 group delivery path and the signed group-policy journal to the live Android service/native bridge/dashboard. The v7 sender requires every snapshotted ACTIVE peer to have a fresh signed profile and blocks silent downgrade. The transport remains on the authenticated v6 ephemeral overlay; payload encryption still uses the shared group key and is not per-device E2E. Governance events are signed and stored in a group-scoped encrypted append-only journal, but transfer is best-effort and local tallies are advisory rather than authoritative consensus. These changes do not close independent crypto review, full Android build, multi-device acceptance, wallet settlement or physical hardware evidence gates.


## v19 offline build and validation update (2026-11-29)

- Static source checks passed independently: `verify_source_bundle.py`, `verify_roadmap_sql.py`, `verify_private_file_integration.py`, `verify_live_feature_wiring.py` (85 assertions), and `verify_roadmap_workspace.py` (151/151 original slots; 231 registry rows; 232 non-empty workspace files).
- A focused Kotlin/JVM compile-harness exercise passed for signed group-policy command encoding, identity/group binding, encrypted journal idempotency/capacity, and cross-group/tamper rejection.
- The monolithic `run_roadmap_jvm_tests.sh` did not complete within the available execution window. No complete-suite pass is claimed for v19.
- Android Gradle/APK/Instrumentation remains blocked: no Gradle executable/wrapper scripts/JAR, Android SDK Platform 37 or Gradle dependency cache. Web typecheck/build remains blocked by missing `node_modules`, `package-lock.json` and cached npm packages. Rust/Anchor build remains blocked by absent `cargo`, `rustc`, `Cargo.lock` and dependency cache. No physical device or emulator tests were run.
- v19 experimental v7 transport and signed governance-journal wiring are source-connected, but the shared group-key payload encryption is not per-device E2E. Governance replication is best-effort and advisory. The report does not claim production cryptographic approval, final settlement, public Internet gateway, authoritative arbitration, production video or remote edit/delete acceptance.

## Addendum — v20 online infrastructure source

The earlier offline build inventory above is retained as a record of the Android/web/Rust toolchain boundary. v20 additionally adds the optional online service source in `infra/`: PostgreSQL 18, signed P-256 control plane, single-use enrollment invites, Caddy HTTPS/WSS edge, Coturn, one-to-one WebRTC adapter, restricted metered CONNECT gateway, Devnet settlement indexer, backup/restore and deploy/preflight scripts. This service layer is structurally validated and its local Python service tests pass, but the absence of Docker/Compose means no container was started. It does not alter the missing Android Gradle wrapper/SDK, npm lockfile/dependency cache, Cargo lockfile/Rust toolchain or physical-device acceptance status. See `meshnet-roadmap-audit-v20.md` and `meshnet-offline-validation-v20.md` for the v20-specific evidence and boundaries.


## v21 local execution update (2026-11-29)

- Python infrastructure suite: 15 tests passed, 0 failed, including 100-device prekey fan-out, invite/OTK concurrency, replay rejection, WebSocket membership revocation and cumulative gateway quota tests.
- Pure JVM roadmap suite: 124 passed, 0 failed. A real test failure in APPEAL payload validation was fixed; the contract accepts only `appeal filed` or a SHA-256 evidence reference, not arbitrary private text.
- Kotlin/JCA P-256 identity and one-time-prekey signing/verification harness passed. The E2EE coordinator/control-plane source compiled against test-only Android/JSON/native shims; this is not a full Android compile.
- E2EE, live-wiring, private-file, SQL, workspace, source-bundle and Compose YAML checks passed. The inner roadmap ZIP was regenerated and byte-compared with the expanded workspace.
- Current workspace counts: 151/151 original roadmap role slots, 231 work-product rows, 232 non-empty files, 101 Kotlin main and 58 Kotlin test sources.
- Remaining: no `mobile/gradlew`, `gradle-wrapper.jar`, Gradle, Android SDK, Cargo/rustc, `solana/Cargo.lock`, Docker, package-lock or node_modules. Thus no APK/native JNI/Anchor build, Docker deployment, npm web build, Devnet action or physical-device acceptance is claimed.
- See `meshnet-offline-validation-v21.md`, `meshnet-roadmap-audit-v21.md`, and `docs/E2EE_RUNTIME_V21.md`.

## v23 source and validation addendum — 2026-11-29

- Fixed global bridge inbox ordering: route dispatch precedes durable replay-marker commit and E2EE inbox ACK; marker-write failure leaves the event pending for a duplicate-safe retry.
- Hardened VPN DNS: use a validated non-VPN Internet network, fail closed with Android Private DNS active, and allow one bounded same-network/same-resolver TCP retry only for UDP timeout or valid truncation after validating the DNS transaction and question.
- Added eight focused pure-JVM regression cases and `tools/test_v23_focused_regressions.sh`; wired it into the offline validation scripts. The source-check orchestrator now leaves the large aggregate Kotlin suite opt-in via `MESHNET_RUN_FULL_JVM=1`.
- Validation evidence and remaining gates are recorded in `meshnet-offline-validation-v23.md` and `meshnet-roadmap-audit-v23.md`.
- No Android APK/AAB, full Gradle build, Rust/JNI native build, web build, Android instrumentation or physical-device result is claimed. The required SDKs, wrapper artifacts and dependency caches are absent. The combined `infra/scripts/validate-offline.sh` run exceeded the execution limit; its independent subchecks are reported separately.


## v24 source validation update (2026-11-29)

The v24 source pass adds recipient-specific AES-GCM private content envelopes with Olm-wrapped per-recipient keys; durable per-peer revocation persistence/retry/ACK and generation versioning; and signed, persisted group-scoped IPv4 address leases. The independent v24 offline test report is `meshnet-offline-validation-v24.md`. The 20-test v24 JVM regression harness, 8-test v23 bridge/DNS harness and 15 infrastructure Python tests passed. Source-level wiring and shim-compile evidence is recorded in that report.

The full combined source/infrastructure validation attempts exceeded the execution time limit; no combined-suite pass is claimed. Authentic Android Gradle wrapper artifacts, Android SDK/cache, npm lock/dependencies and Rust/Cargo toolchains remain absent. No APK, Android instrumentation, full web build, native build or physical-device validation is claimed.


## v26 source integration boundary (2026-11-29)

The v26 source pass connects the authenticated group policy journal to typed advisory projections for reports/appeals, endorsements, per-subject reputation and arbitration vote tallies. The service/native bridge/dashboard now expose those projections without granting owner, moderator or arbitrator authority. Private-overlay packet counters are connected from the IP router to an encrypted group-scoped ledger; the counters represent logical payload bytes accepted into the durable outbound queue or delivered to the inbound TUN, not public gateway usage or billable accounting.

The source registers contain 240 unique roadmap work products and 151/151 original roadmap slots. The roadmap scaffold contains 104 Kotlin main sources and 64 Kotlin test sources. Based on the register, 69/104 main-source modules are live, runtime-adapter wired, experimental or release-gated; 35 remain source-only. Five prior source-only modules now have an advisory/runtime adapter connection, and two new source adapters were added. These classifications do not imply production authority or feature completion.

**No v26 tests, source validators, compiles or builds were run**, per the user's explicit instruction to prioritize module connections/code completion and not run tests. v25 validation results remain historical and are not v26 evidence. APK/AAB, Android instrumentation, physical devices, Rust/JNI/Anchor, production web build, public gateway deployment, payment settlement, global consensus and independent security/financial audits remain unverified external gates.

## v25 integration boundary (2026-11-29)

The latest offline source pass adds network-generation-bound VPN DNS, current-consent VPN start, foreground-service lifecycle checks, IPv4 packet/fragment bounds, fail-closed address-conflict handling, authenticated route-safety checks, WebRTC lifecycle integration, Devnet-only native SOL gating and v6 compatibility policy checks. These are source-level integrations only; they do not establish Android framework behavior on a device.

The roadmap has 102 Kotlin main-source modules: 62 are connected, adapter-wired, experimental or explicitly release-gated; 40 remain source-only with itemized reasons in `ROADMAP_MODULE_INTEGRATION_DECISIONS.md`. The archive contains 238 registered roadmap work products, 151/151 original slots, 102 main sources and 64 Kotlin test sources.

The v25 offline validation report records the final focused JVM and source-validation outcomes. The authentic Gradle wrapper JAR/distribution, Android SDK/build-tools and Android dependency cache remain unavailable; no APK/AAB or Android instrumentation result is claimed. Rust/Cargo/JNI/Anchor, production web dependency/build, live external gateway/settlement deployment, physical multi-device behavior and independent security/financial audits also remain outside this offline source pass.


## v26 continued application wiring — no validation run (2026-11-29)

Additional source composition now exposes signed control-plane proposal/vote operations, owner-managed restricted HTTP CONNECT gateway quota/session issuance, and read-only finalized escrow event lookup in the Android dashboard. This did not alter the roadmap scaffold source count (69/104 connected/release-gated, 35 source-only). No tests, validators, compiles or builds were run in this continuation by explicit user instruction. Do not treat v25 validation results as evidence for these v26 changes.


## v26 corrected message-mutation disposition and gateway input contract

The active E2EE author edit/delete path was manually traced from `PhoneWorkspace` through `MainActivity`, `MeshForegroundService`, `MeshE2eeCoordinator.mutateGroupMessage`, detached P-256 mutation signature, control-plane revision compare-and-set, Megolm replacement encryption, and encrypted local owned-message history. `MessageEditDeleteExpiry` is therefore counted as `LIVE_APP_INTEGRATION_CONNECTED`, leaving 32/104 source-only modules and 72/104 connected/runtime-adapter/experimental/release-gated. It remains opt-in, author-only for edits, and unavailable until an offline-pending CREATE has reached the server.

Gateway daily quota parsing now requires a JSON integer exactly; booleans, decimal floats and numeric strings are not silently coerced. No tests, validators, compilers or builds were run.


## v26 owner manager lifecycle UI connection

The already-present owner manager registry/control-plane bridge was traced into `PhoneWorkspace`'s Group screen. The owner can refresh the registry, suspend an active manager and replace a previously suspended manager with an ACTIVE member. `ManagerSuspensionAndReplacement` verifies the device-bound owner authorization locally; the server verifies the owner signature, current target generation, group role and candidate membership, then commits the role transition transactionally. A signed proposal outcome does not auto-apply this operation. The register now shows 72/104 connected/runtime-adapter/experimental/release-gated and 32/104 source-only. No tests, validators, compilers or builds were run.
