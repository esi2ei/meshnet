# MeshNet source bundle contents and verification boundary (v26 current; historical notes retained)

This archive is the complete source checkout plus the populated roadmap workspace. It is not a self-contained offline SDK/cache image and does not contain deployment secrets, production certificates, wallet keypairs, database data, Android signing keys or third-party dependency caches.

Included source areas:
- Android app, native service, WebRTC/signaling adapters, instrumentation source and Gradle Kotlin build files.
- React/Vite dashboard source and web build configuration.
- Solana Anchor escrow program source and Devnet-only build/deploy scripts.
- `infra/`: signed P-256 control plane, PostgreSQL schemas, Docker Compose, Caddy, Coturn, restricted metered CONNECT gateway, finalized Devnet settlement indexer, bootstrap/preflight, one-time invitation issuer and backup/restore scripts.
- `roadmap-scaffold/` and matching `roadmap-scaffold.zip`: all 151 original roadmap role paths populated, implementation/test/spec/evidence files organised by workstream.
- Infrastructure deployment, security boundary, audit and offline validation reports.

The archive deliberately excludes `infra/.env`, `infra/secrets/`, wallet/deploy keypairs, database volumes/backups, `.gradle/`, `node_modules/`, `build/`, `dist/`, Python bytecode and local toolchain caches. Generate per-environment secrets with `infra/scripts/bootstrap-infra.sh`; never distribute a populated `.env` or secrets folder.

For the exact results run `./infra/scripts/validate-offline.sh` after installing `infra/control-plane/requirements.txt` and `PyYAML==6.0.3`. This checks local Python service paths, source wiring, private-file authorization, SQL and roadmap ZIP parity, source text/config invariants and Compose YAML structure. It does **not** start Docker, compile Android/Rust/Anchor, install dependencies for the app, or test actual hardware/network/chain behavior. See [meshnet-offline-validation-v20.md](meshnet-offline-validation-v20.md), [meshnet-roadmap-audit-v20.md](meshnet-roadmap-audit-v20.md), and [infra/README.md](infra/README.md).

## v23 additions

- `meshnet-roadmap-audit-v23.md` — current source-level workstream audit and open acceptance gates.
- `meshnet-offline-validation-v23.md` — validation evidence, exact scope and unavailable build/device prerequisites.
- `tools/test_v23_focused_regressions.sh` — reproducible focused JVM regression runner for global bridge inbox sequencing and DNS wire validation.


## v24 additions

- `meshnet-roadmap-audit-v24.md` — current source wiring and workstream status, including a transparent source-connection metric.
- `meshnet-offline-validation-v24.md` — exact independent test evidence and unavailable build/device boundaries.
- `tools/test_v24_revocation_regressions.sh` — 20 focused JVM regression tests for revocation persistence/reconnect, grant versioning, authenticated IP leases and private-content encryption.
- Updated `ROADMAP_IMPLEMENTATION_STATUS.csv`, `ROADMAP_WORKSTREAM_STATUS.csv` and `roadmap-scaffold/STATUS_REGISTER.csv` with current v24 status/evidence.


## v26 source integration additions

- `meshnet-roadmap-integration-audit-v26.md` — current active-path connection map and authority boundaries.
- `meshnet-offline-validation-v26.md` — source-only v26 change record; explicitly states that no tests/builds were run per user instruction.
- `ROADMAP_MODULE_INTEGRATION_DECISIONS-v26.md` — source-only versus advisory/runtime-wired module dispositions.
- `FEATURES/ISSUE-20-PublicGovernance/GroupPolicyFeatureProjection.kt` — typed read-only projection of authenticated signed group policy events into reports, endorsements, per-member reputation and advisory arbitration tallies.
- `FEATURES/ISSUE-23-InternetSharing/EncryptedOverlayTrafficLedger.kt` — encrypted per-peer/day logical-payload counters for the private IPv4 overlay.
- Updated both root and nested status registers to 240 unique roadmap records, 151/151 original slots, 104 Kotlin main sources and 64 Kotlin test sources.

The current v26 register records 72/104 main-source modules as live/runtime-adapter/experimental/release-gated and 33 as source-only. `MessageEditDeleteExpiry` is counted as live app integration because its signed E2EE mutation path is connected end to end. No v26 tests or builds were run; see the v26 validation note. The overlay meter is explicitly diagnostic and not billable, and governance/reputation/arbitration projections do not grant authority.

## v25 additions

- `meshnet-roadmap-integration-audit-v25.md` — current active-path integration review and external release gates.
- `ROADMAP_MODULE_INTEGRATION_DECISIONS.md` — module-by-module dispositions for all 40 remaining source-only Kotlin modules; superseded alternatives and missing external authority/infrastructure are distinguished from live wiring.
- `meshnet-offline-validation-v25.md` — final v25 offline test outcomes and unavailable platform/device boundaries.
- `tools/verify_v25_module_wiring.py` — source-level wiring guard for VPN/DNS, lifecycle, packet, route, address conflict, WebRTC, wallet and v6 compatibility paths.
- `tools/test_v25_module_wiring_regressions.sh` — focused JVM regression runner for address-conflict resolution, video-call lifecycle and v6 compatibility policy.
- Updated root and nested implementation registers: 238 unique roadmap work products, 151/151 original roadmap slots, 102 Kotlin main sources and 64 Kotlin test sources.
- Refreshed `roadmap-scaffold.zip` from the exact expanded roadmap workspace.

The v25 integration count is 62/102 connected, runtime-adapter wired, experimental or release-gated; 40/102 remain source-only and are not represented as production-complete.


### v26 continued wiring details

- `MeshForegroundService.kt` — dedicated signed control-plane executor for proposal/vote, gateway quota/session and read-only settlement lookups; gateway bearer token remains in memory and expires out of status.
- `MainActivity.kt` — native bridge/runtime status for signed governance, restricted gateway and settlement lookup.
- `PhoneWorkspace.tsx` — group dashboard for server-recorded proposals/votes and restricted gateway setup; Wallet view for read-only finalized escrow event status.
- `infra/control-plane/server.py` — proposal-list response now includes only the authenticated caller's own `my_vote` value.
- `meshnet-roadmap-integration-audit-v26.md`, `meshnet-offline-validation-v26.md`, `ROADMAP_MODULE_INTEGRATION_DECISIONS-v26.md` — current active paths, source-only boundaries and no-tests record.

These additions do not represent a full IP/UDP VPN, automatic role mutation, payment execution, global wallet reconciliation, production deployment or independent audit. E2EE message edit/delete remains opt-in and applies only after the server accepted the original CREATE event. Owner manager suspend/replace actions are explicit, owner-signed operations and are not triggered by proposal votes. No v26 tests/builds were run.
