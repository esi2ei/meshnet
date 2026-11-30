> **Roadmap housekeeping (2026-11-30):** the active queue is `ROADMAP_BACKLOG.md` (unfinished tasks only). PRs #51, #57, #60 and #61 are merged; current main baseline is `a70a20c900992eb0deb70c6a97e14eed95db92a9`. PR #61 protects expired partial-delivery and quarantined v7 evidence from automatic 90-day cleanup; only fully delivered and pre-dispatch cancelled messages remain eligible. Its exact-head CI #581 passed Node 22, offline infrastructure/roadmap validation, APK signature/checksum and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**); native E2EE #260 passed. The exact-head PR #61 checks (CI #581 and native E2EE #260) are the authoritative verification for the retention code change. Later docs-only mainline commits run their own CI and are not substituted for the exact-head PR evidence. Emulator and CI results do not replace physical-device, OEM/radio, independent security review or production-release evidence.

# MeshNet


## v27 offline source integration status (2026-11-30)

The current source integration audit is `meshnet-roadmap-integration-audit-v27.md`. The v27 continuation adds two active Android composition paths: the signed local offline-wallet journal now invokes `DoubleSpendReconciliation` before committing outgoing vouchers, validating the full local journal and rejecting duplicate nonce or changed recipient/asset claims; and owner-approved group members are recorded in an encrypted group-scoped SQLite/Keystore device-trust cache after the signed control plane commits membership. The app verifies a fresh current-owner P-256 signature for every approval (including re-approval after an owner identity change), then stores the device-key fingerprint and approval state; signature bytes are not retained as a durable audit artifact. Group-member public keys are now returned only through the authenticated group member endpoint, and successful owner removal clears only that group's local approval cache. Neither change claims global offline double-spend prevention, a human-identity registry, distributed device revocation/ACK, or account recovery. Fifteen other source modules are explicitly classified as superseded by stronger active SQLite/Keystore, router/receiver or vodozemac adapters; they must not be instantiated as competing sources of truth. The register now identifies **77/104** active-wired/adapter/experimental/release-gated modules, **15/104** superseded source modules, and **12/104** genuinely unconnected modules with external prerequisites. The roadmap workspace contains 241 registered work products, retains 151/151 original roadmap slots, and contains 104 Kotlin main sources and 65 Kotlin test sources. The PR #57 exact-head checks ran the full API 36 Android instrumentation suite (435 passed, 0 failed, 0 skipped) and the offline infrastructure/roadmap validator. That validator reported selected pure-JVM roadmap checks passing (8 and 10 tests); it explicitly skipped the full roadmap JVM suite. Do not treat every scaffold test source as executed. Physical-device and independent-review acceptance remain open. Remaining blockers include distributed device revocation and recovery, binding arbitration authority/evidence privacy, public multi-gateway transport and legal consent, receiver-attested billing, chain-backed wallet finality and global reconciliation. This source-composition metric is not product completion or launch readiness. The optional gateway remains HTTP CONNECT over TCP 80/443; escrow lookup remains read-only. See `ROADMAP_MODULE_INTEGRATION_DECISIONS.md` for the module-by-module dispositions and validation boundary.

MeshNet is an offline-first peer-to-peer messaging and connectivity prototype. The Android app packages the React/Vite dashboard inside the APK and connects its local UI to native Android radio and file APIs.

## PR #61 — group delivery evidence retention (2026-11-30)

PR #61 was squash-merged into `main` as `4f7372462461afb1d93482747b7f684d4d7d4786`; candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` changed only the active v7 outbox cleanup predicate and its Android SQLite regression tests. Automatic 90-day cleanup now applies only to `COMPLETE` messages (every immutable snapshot recipient has a DELIVERED or READ receipt) and `CANCELLED` messages cancelled before dispatch. `EXPIRED` (including partial-delivery) and `QUARANTINED` records retain their immutable recipient snapshots and signed receipt events; there is no silent deletion of these records.

Exact-head MeshNet CI #581 passed Node 22 dependency installation/typecheck/production build, offline infrastructure and roadmap validation, APK build/signature/checksum, and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**). Native E2EE #260 passed Rust crypto tests and Android native-library/ABI checks. Main native E2EE #261 also passed on the merge commit. Subsequent docs-only mainline workflows are tracked separately. Emulator output showed transient console/ADB startup retries before recovering and completing all 448 tests. This is emulator evidence, not physical-device acceptance.

The fix does not implement export/import or restore. Retained EXPIRED/QUARANTINED evidence can still consume capacity; enqueue remains fail-closed when limits are reached. Physical multi-device acceptance, independent review, capacity-warning UX and authenticated export/recovery remain open.

## App architecture

- **One dashboard UI:** `src/` contains the React/Vite application. Android builds it and bundles the resulting static files into `mobile/app/src/main/assets` at build time (generated under Gradle's build directory); the APK does not need a hosted website.
- **Native Android runtime:** `mobile/` provides BLE/GATT, optional Wi-Fi Aware, user-controlled Wi-Fi Direct, AES-GCM group-encrypted messages, bounded resumable file transfer, voice notes, opt-in live group voice, TTL relay, persistent SQLite queues, and Android Keystore-protected local credentials. Each BLE-capable node opens a GATT server while also scanning and connecting as a GATT client, so the same phone can send and receive. BLE advertiser and scanner startup are tracked independently; if BLE cannot provide both roles, the service attempts Wi-Fi Direct discovery while Wi-Fi Aware is also attempted when supported. Each device can therefore originate and receive over whichever mutually supported local radio is available.
- **Live topology, authenticated routing and event log:** the dashboard graph is populated from ready MeshNet GATT channels plus established Wi-Fi Direct and Wi-Fi Aware data-channel connections; discovery results are never counted as connected peers. A shared native peer registry tracks connection and disconnection by transport and address. Directed frames can use authenticated reverse next-hop observations and signed route advertisements bound to the active device identity. The experimental global overlay also exposes E2EE-only virtual `GLOBAL/<deviceId>` next hops; they are control-plane relays, not physical radio links. Route leases are time-bounded and do not prove a next hop is currently reachable. The event log displays native service/transport events, not fabricated blockchain activity. A browser preview cannot inspect phone radios; the packaged APK connects through a local-only bridge.
- **Global cross-region overlay (experimental v22):** explicitly opted-in devices can bridge durable, already-authenticated Mesh frames and signed route advertisements over the existing HTTPS control-plane event stream. The payload is wrapped in the per-device Olm or per-group Megolm E2EE path, checked against the ACTIVE group roster, deduplicated and held in a bounded SQLite queue with expiry/retry. It can connect geographically separated devices that have an Internet uplink; it does not make BLE/Wi-Fi radios cross oceans, provide a general IP/UDP VPN, or integrate satellite hardware. See [the global bridge design](docs/GLOBAL_MESH_BRIDGE_V22.md).
- **Client bundle boundary:** the installed APK packages the compiled dashboard runtime only. Repository source files, native Android implementation, instrumentation tests, build scripts, and internal engineering documents are not copied into the client-side JavaScript assets. The repository remains the canonical source distribution; compiled JavaScript and Android bytecode can still be reverse engineered.

## Historical source state (v24 baseline)

Historical v24 source notes have been superseded by the current v27 integration audit and the active unfinished-work queue. Use `meshnet-roadmap-integration-audit-v27.md` for current module dispositions and `ROADMAP_BACKLOG.md` for remaining acceptance/deployment work. Earlier source-count metrics are historical and must not be used as current completion percentages.

## Repository organization

The native service owns transport lifecycle and live peer state; the dashboard is a presentation/control layer. See [PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md) for the repository/module map, [ROADMAP_AUDIT.md](ROADMAP_AUDIT.md) for the latest source-to-roadmap completion audit, [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) for the ordered unfinished work, and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for architecture and engineering rules. See [docs/OFFLINE_MESH_NETWORK.md](docs/OFFLINE_MESH_NETWORK.md) for the actual offline-network boundary and the engineering gates needed for a usable local intranet. Legacy virtual-device simulation code is isolated under `test/fixtures/` and is not used by the Android runtime or treated as a real transport test.

## Offline build readiness

The archive includes the Android, web and Solana source trees plus project tests and documentation. It does not include machine-specific SDK installations or third-party dependency caches. Run `mobile/scripts/check-offline-prerequisites.sh` to check local offline-build readiness; see [OFFLINE_BUILD_STATUS.md](OFFLINE_BUILD_STATUS.md) for the audited contents and known missing build inputs.

## Offline-first behavior

The installed APK loads bundled assets through AndroidX WebViewAssetLoader at the virtual `https://appassets.androidplatform.net/assets/` origin; requests are served from the APK and do not reach the network. The Vite build uses relative asset URLs, remote fonts and avatar downloads have been removed, external WebView navigation is blocked, and the dashboard's Content Security Policy denies network connections. Bluetooth, local Wi-Fi peer transport, local message queues, file transfer, voice features, and the explicitly published content-addressed offline library do not require a cloud server. MeshNet also has an opt-in split-tunnel IPv4 overlay (100.64.0.0/10), mesh DNS names, a local HTTP library portal and an optional metered HTTP CONNECT web-egress gateway (where configured). **Offline-first does not mean public Internet access without an uplink**: the overlay connects participating MeshNet devices and services; the optional gateway requires an operator-configured upstream host, TLS, network access and per-group quota. It is limited to TCP 80/443 and is not a general IP/UDP NAT or full VPN transit.

Optional online integrations are disabled by default and can be enabled in the device-runtime settings. The opt-in online flow supports Solana Mobile Wallet Adapter authorization and user-approved native SOL transfers on Devnet through the connected wallet. It requires internet and wallet approval, is separate from the offline core, and does not send mainnet funds or operate the escrow program. Enabling this setting does not turn on cloud messaging, analytics, telemetry or automatic uploads.

## Web development

Requirements: Node.js 22+. Pull requests run the web build/typecheck on Node 22 and focused Android API 36 instrumentation tests. The complete Android instrumentation suite remains a manual workflow option. Manual workflow dispatch is available when a downloadable APK or test report is explicitly needed.

    npm install
    npm run dev

The browser dashboard can preview the interface, but native Bluetooth and Wi-Fi controls and live peer telemetry are available only inside the packaged Android APK.

## Native Android build

Requirements: JDK 17, Android SDK Platform 37, Android Gradle Plugin 9.1.1, standalone Kotlin Gradle Plugin 2.4.21, Gradle 9.3.1, and Node.js/npm. The Gradle `preBuild` task runs `npm run build` and packages the generated dashboard assets automatically.

    npm install
    cd mobile
    gradle assembleDebug

The debug APK is written to `mobile/app/build/outputs/apk/debug/app-debug.apk`. See [mobile/README.md](mobile/README.md) for Windows helper instructions, instrumentation tests, release signing and known limitations.

## Public-repository and security notes

- Never commit wallet secrets, group passphrases, API keys, keystores, signing passwords, or deployment keypairs. Release signing credentials must be stored outside the checkout and supplied through private CI secrets or a local environment.
- Debug APKs are test artifacts, not production releases. Pull-request CI builds and verifies the debug APK; PR #57 exact-head CI ran the full API 36 emulator instrumentation suite (435 passed, 0 failed, 0 skipped). Emulator tests cannot validate physical Bluetooth/Wi-Fi interoperability.
- The prototype is not yet a production secure messenger. The legacy/default v6 group path uses shared group-key AES-GCM and is not per-device E2EE. v21 adds an experimental, per-group opt-in Olm/Megolm source path using vodozemac, signed device-bound provider keys, roster-bound group epochs and a Keystore-protected state vault. The v21 Rust/JNI native libraries and Android APK are built in CI, but the provider has not been validated on physical devices or independently cryptographically audited; do not treat this source prototype as production-secure or claim verified forward secrecy. The control plane provides one-use enrollment invitations, signed device APIs, prekey relay and ciphertext storage. Local and global destination routing uses authenticated reverse paths and signed, short-lived route advertisements; global `GLOBAL/<deviceId>` hops are virtual E2EE control-plane relays, and route freshness does not establish current reachability.
- The offline wallet remains a local accounting prototype with provisional `MESH-LOCAL-UNIT` receipts only; it has no spendable balance, authoritative ledger or global double-spend protection. The v20 source adds a Solana escrow contract event with mint binding and a finalized-event indexer, but the contract has not been built, independently audited, deployed, PDA-initialized or connected to a production wallet/payment processor. Do not use this prototype to accept or transfer real funds.
- Review [SECURITY.md](SECURITY.md) before reporting security issues, and see [mobile/SECURITY_AND_ESCROW.md](mobile/SECURITY_AND_ESCROW.md) for technical boundaries.

GitHub Actions validates pull requests with Python infrastructure/security checks, Node 22 web checks, Android debug APK assembly/signature verification, and focused API 36 instrumentation tests. The complete Android instrumentation suite remains a manual workflow option. Successful routine PR runs do not upload APK or test-report artifacts; the tested web bundle is retained for one day only so Android packaging can reuse the exact build. Failure diagnostics and manual-run test reports are retained for three days; a requested debug APK is retained for seven days. Physical-device radio interoperability still requires separate device testing.
## Roadmap status and remaining work

For the evidence-based product progress and remaining gates, see [ROADMAP_AUDIT.md](ROADMAP_AUDIT.md) and [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md). The current infrastructure work is documented in [docs/INFRASTRUCTURE_DEPLOYMENT_V20.md](docs/INFRASTRUCTURE_DEPLOYMENT_V20.md) and [infra/README.md](infra/README.md). The current merged-PR validation boundary and module dispositions are summarized in `meshnet-roadmap-integration-audit-v27.md`; the dependency-ordered open work is maintained only in [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md). The nested [roadmap-scaffold.zip](roadmap-scaffold.zip) contains the same populated, role-organized roadmap work products as the expanded `roadmap-scaffold/` directory. All 151 original roadmap roles are non-empty and registered; implementation/test files are separated from specs and external-evidence checklists, and external evidence remains open until genuinely performed.



## Roadmap implementation workspace

The `roadmap-scaffold/` directory contains the populated roadmap work products. Its independently-openable snapshot remains at `roadmap-scaffold.zip` inside this source archive. Kotlin implementation source is included in the app's Android `main` source set, and test files are included only in `androidTest`. See `ROADMAP_IMPLEMENTATION_WORKSPACE.md` for exact build/test boundaries and limitations. The dashboard exposes persisted group-delivery evidence, signed governance journal/tallies, authorized private-library search, wallet budget controls and public identity export. Experimental v7 messaging is connected behind explicit per-group opt-in and mutual signed capability readiness; shared-key cryptography and external/device gates remain release blockers.


## Offline source validation (v22)

Run `infra/scripts/validate-offline.sh` for fast source-only verification. For the full suite, use `MESHNET_RUN_FULL_JVM=1 JAVA_OPTS='-Xmx2g -Xms128m' infra/scripts/validate-offline.sh`; this adds the pure JVM roadmap suite to the signed control-plane API tests, one-use enrollment token replay/expiry tests, gateway and escrow-indexer tests, Python compilation, live source wiring, private-file authorization, Kotlin P-256 and E2EE coordinator source checks, roadmap SQL, workspace ZIP parity, source-bundle invariants and Compose YAML structure. Install its validation dependencies with `python3 -m pip install -r infra/requirements-dev.txt`. This does not start Docker services, compile the Android APK or Anchor program, or replace device/network, chain and security acceptance.


## VPN retry persistence

The Android IP router now uses a bounded group-scoped encrypted retry queue backed by the current group's SQLite blob namespace (Android Keystore AES-GCM). It commits before send/retry and before ACK removal; corruption or storage failure is fail-closed. It is still bounded best-effort retry, not guaranteed delivery. The 15-second TTL and process-restart path need Android Instrumentation and physical VPN/network verification.


## v16 private-file source integration status

Owner-signed file grants and recipient-signed download approvals are now wired in source through the Android service, private catalogue and file-transfer authorization boundaries. The unauthenticated HTTP portal excludes private items. This remains a partial source milestone: the WebView/native UI supports recipient selection, private publishing and per-recipient grant/revoke actions, but no semantic revocation acknowledgement, per-recipient E2E content privacy, Android build or physical-device acceptance is claimed. See `roadmap-scaffold/P1/DATA-01/integration/PrivateFileGrantLiveWiringAudit.md`.


## v20 source paths and infrastructure boundaries

The current source connects the experimental opt-in group-delivery path, authenticated routing, private-file grants/authorization, wallet local-budget enforcement, signed governance records, durable VPN retry state and quota-aware library operations. The online infrastructure includes a signed P-256 control plane, single-use device enrollment invites, PostgreSQL persistence, Caddy HTTPS/WSS edge, TURN-backed one-to-one WebRTC signaling/media, a restricted metered TCP 80/443 CONNECT gateway and a finalized Devnet escrow-event indexer. Versioned remote message edit/delete and server-coordinated immutable proposals/votes are represented in the API.

The v21 source adds an Olm/Megolm E2EE client coordinator using the pinned vodozemac provider: P-256 device-bound signatures authenticate Curve25519/Ed25519 identity and one-time prekeys; direct messages use per-device Olm sessions; group keys are distributed per recipient through Olm; Megolm epochs are tied to the exact active-member roster and rotate on membership changes; the encrypted FIFO outbox preserves key-before-message ordering; cryptographic state is stored in the Android Keystore AES-GCM vault. This source integration has JCA/Kotlin harness coverage; CI built the Rust JNI/native libraries and Android APK and ran API 36 emulator tests, but physical-device interoperability and independent cryptographic audit remain unverified. Do not treat E2EE as device-verified or independently security-audited.

This is still not a production-complete release. Governance is server-coordinated, not decentralized consensus or threshold arbitration. The gateway is not a full IP/UDP VPN or general NAT transit. Video is one-to-one (no SFU). The Solana program has not been compiled, audited, deployed or initialized; the indexer is not a wallet/payment processor. Android APK, native Rust/JNI linkage, Docker services, full emulator/device/network tests, production services and external security/financial reviews remain unverified. The v22 global bridge is experimental and separately opt-in on each device; it queues only durable message/ACK frames and signed routes through the existing E2EE event stream. Satellite hardware integration, global any-to-any IP routing, production scale/failure testing and intercontinental device tests are not included. See `infra/README.md`, `docs/GLOBAL_MESH_BRIDGE_V22.md` and `docs/E2EE_RUNTIME_V21.md`.


## Infrastructure deployment (v20 service stack, v22 global-overlay source)

The repository now contains a Compose-based optional online control plane with PostgreSQL 18, Caddy HTTPS/WebSocket edge, expiring single-use enrollment invites, Coturn TURN, one-to-one WebRTC Android signalling/media, restricted metered TCP 80/443 CONNECT egress and a read-only finalized Solana settlement indexer. All external services are opt-in; see [infra/README.md](infra/README.md) for bootstrap, production guards, TLS/firewall configuration, Devnet-only escrow steps, backup/restore and security boundaries. This source bundle was validated offline; Docker deployment, APK compilation, physical devices and Devnet chain execution remain operator acceptance tasks.


## v27 remaining roadmap module adapters (2026-11-30)

Ten previously source-only security, relay, settlement and arbitration modules now have partial signed control-plane APIs and Android service/dashboard workflows. Both Roadmap registers record the exact boundaries. The offline local-unit wallet remains non-monetary and separate from online chain settlement; ClusterMintConfirmation remains reserved because the active wallet path uses native SOL Devnet, not SPL tokens. Multi-gateway data-plane deployment, production escrow, background revocation delivery, physical-device validation and external legal/security/financial acceptance are still open. See [the v27 integration audit](meshnet-roadmap-integration-audit-v27.md) and [module decisions](ROADMAP_MODULE_INTEGRATION_DECISIONS.md).

