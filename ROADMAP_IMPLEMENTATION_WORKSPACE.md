# MeshNet — consolidated roadmap implementation workspace

**Snapshot:** 2026-11-29 (v17)  
**Mode:** offline/local only  
**Source base:** `meshnet-roadmap-audited-v14.zip`

## Work-product coverage and organization

- Original roadmap roles populated: **151/151**.
- Registered non-register work products: **225**.
- Files under `roadmap-scaffold/`: **226**, including `STATUS_REGISTER.csv`.
- Zero-byte files: **0**.
- Kotlin files: **153** (97 implementation/support + 56 test sources).
- Markdown: **66**; work-product CSV: **3** (plus `STATUS_REGISTER.csv`); Rust: **2**; TypeScript: **1**.
- `STATUS_REGISTER.csv` has 225 unique, fully populated rows; every non-register file has one row. The original 151 paths remain exact and non-empty. The workspace verifier checks missing/unregistered paths and byte-for-byte inner-ZIP equality.

The 151 roadmap paths are implementation work locations, not display placeholders. Code-bearing roles hold source/adapters/tests; protocol roles hold specifications; external-proof roles hold evidence templates until real evidence exists. No physical-device, legal or independent-audit evidence is manufactured.

## v21 E2EE integration and validation

The v21 source adds the pinned vodozemac Olm/Megolm JNI adapter and Android coordinator. Device P-256 signatures bind provider identity and one-time prekeys; direct messages use Olm sessions; group session keys are individually distributed via Olm; group Megolm epochs are tied to the current active roster and rotated when membership generation changes; the durable encrypted FIFO outbox preserves key/message order; and Android Keystore AES-GCM protects persisted cryptographic state. E2EE is explicitly opted in per group and never silently downgrades.

Executed locally: 15 Python service tests, 124 pure-JVM tests, Kotlin/JCA identity-prekey harness, Kotlin coordinator shim compile, epoch-gate tests, 85 live wiring checks, 38 private-file checks, E2EE source invariants, SQL checks, and inner ZIP parity. Native Rust/JNI, Android Gradle/Keystore instrumentation, real phones, Docker, public network and chain deployment remain unverified. See `docs/E2EE_RUNTIME_V21.md` and `meshnet-offline-validation-v21.md`.

## v17 live application wiring

- Wired `GroupAclAndDirectAcl` into the Android foreground service entry points for group and direct user-message sends. Sending is rejected unless the local device is ACTIVE in the signed local membership projection and its roster public key matches the active device identity. ACL policy is evaluated before dispatch to the live router. This is sender-side local enforcement only; it is not an authoritative remote membership service or complete edit/delete/moderation protocol.
- Wired `BudgetCapsAlertsAndRecovery` into the real outgoing offline-wallet voucher path. Before any radio envelope is sent, the signed voucher is verified, the configured device-local daily cap and alert threshold are evaluated, and the voucher journal plus spend counter are committed together. A local-day rollback locks new spending rather than resetting the limit.
- Added a process-wide lock around budget reads, configuration and spend commits because the Android activity and foreground service hold separate store instances over the same preferences file. This prevents a lost-update race between UI configuration and service sends within the app process.
- Connected the budget state and configuration through `MainActivity`'s native bridge and the Android dashboard Wallet tab. The screen reports today's spend, remaining allowance and threshold/clock warnings; it can enable or disable the cap.
- Added three focused pure-JVM policy tests and 20 static live-wiring assertions. These checks cover source connection and policy behavior, not a full Android app build.

## v16 source additions

- Connected owner-signed grants and recipient-signed approvals to active service-level private publish/request/revoke paths.
- Added compact-node-ID to stable grant-ID mapping and separate encoded-key fingerprints; the Android adapter accepts the mapping only after cryptographic public-key/node-ID verification.
- Connected READ/DOWNLOAD checks to manifest, every received chunk, completion/recovery and read/export boundaries; prevented private grant history from falling through as a public transfer when a private catalogue row is removed.
- Filtered private items from the unauthenticated HTTP portal and permission-gated remote private catalogue rows in the service JSON projection.
- Added higher-version signed revocation generation when removing a locally owned private item and a source-level integration audit.
- This is partial source integration only. The WebView/native UI now supports recipient selection, private publishing, and per-recipient grant/revoke controls. Human-readable identity confirmation, semantic revoke acknowledgements, per-recipient E2E content encryption, Android build/SQLite/Keystore tests and physical-device validation remain open.

## v15 historical source additions

- Added owner-signed private-file grants, recipient-device-signed approval records and bounded versioned group-scoped persistence.
- Hardened durable revocation persistence and queue inputs.
- Added the original integration contract and policy regression coverage.

## v14 historical changes retained in this archive

- Fixed a duplicate `EncryptedRoadmapBlobPersistence` interface declaration in the membership-store roadmap source.
- Extracted pure VPN DNS-response validation and packet-drop rate-limit logic into `MeshVpnDiagnostics.kt` so the helpers can be compiled/tested without Android `VpnService`.
- Reordered `MeshIpPacketRouter` constructor parameters so existing trailing-lambda test call sites bind to `deliverPacket`; service construction uses named arguments.
- Added `android.util.Base64` behavior and `Assert.fail` to local compile shims. These are harness-only API-shape implementations.
- Normalized the roadmap work-product registry and expanded verification for blank fields, duplicate paths, unregistered files and inner-ZIP differences.

## Local validation actually performed

- `./tools/run_roadmap_jvm_tests.sh`: **109 passed, 0 failed** in the v17 local run. These are pure-JVM roadmap policy/protocol tests only; Android application classes are not all compiled by this harness.
- `python3 tools/verify_roadmap_sql.py`: PASS for source-derived SQLite aggregation/group isolation/cancellation predicates. This is a Python SQLite decision-model check, not Android SQLite Instrumentation.
- `python3 tools/verify_source_bundle.py`: PASS for required source paths, critical source invariants and XML/JSON validity.
- `python3 tools/verify_live_feature_wiring.py`: PASS for 20 source-wiring assertions across the Android service, wallet store, native bridge, dashboard and policy tests.
- `python3 tools/verify_roadmap_workspace.py`: PASS after inner-archive repack; validates all registered files, original 151-path baseline, populated status records, Kotlin package isolation, Gradle source sets, canonical Rust include and byte-for-byte nested archive equality.
- Shell syntax and Python bytecode checks: PASS. Inner and outer ZIP integrity checks: PASS.

## Not run / still blocked

- Android Gradle build and Android SQLite/Instrumentation: not run. Authentic Gradle wrapper JAR/distribution, Android SDK Platform 37/Build Tools and exact Gradle cache are unavailable.
- Complete web build/typecheck: not run. `package-lock.json`, `node_modules` and cached React/Vite/Tailwind/type packages are absent.
- Rust/Anchor build/test: not run. `Cargo.lock`, Rust/Anchor toolchain and crate cache are absent.
- Physical BLE/Wi-Fi/VPN multi-device tests, performance/battery tests, independent cryptographic and smart-contract audits, legal review, production signing and store approval: not performed.

## Progress accounting

- Product acceptance remains **12/48 (25.0%)**.
- Detailed engineering checklist remains **38/84 (45.2%)**; source wiring alone does not close Android build, hardware, security-audit or product acceptance items.
- These are checklist ratios, not product quality or release readiness.

All changes are local and offline. No GitHub push, PR update or merge was performed.
