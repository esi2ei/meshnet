# MeshNet — current roadmap audit

**Audited:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Baseline:** `main` at `db5c472decd73fe0dfe6e842010a58a296ae3972` (2026-11-30)  
**Previous relevant merges:** PR #51 (`d423e462f782fdc7d02348a1321a9c3d0f5da412`) and test-only PR #57 (`db5c472decd73fe0dfe6e842010a58a296ae3972`).

## Current source and evidence

The current integration inventory is maintained in [meshnet-roadmap-integration-audit-v27.md](meshnet-roadmap-integration-audit-v27.md), with module-by-module dispositions in [ROADMAP_MODULE_INTEGRATION_DECISIONS.md](ROADMAP_MODULE_INTEGRATION_DECISIONS.md). The only active execution queue is [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md).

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
| `docs/DEVELOPMENT_ROADMAP.md` | Detailed product/workstream requirements and acceptance criteria |
| `ROADMAP_IMPLEMENTATION_WORKSPACE.md` | Scaffold organization, source sets and verifier boundaries |
| `roadmap-scaffold/STATUS_REGISTER.csv` | Per-work-product traceability register |

Historical versioned audit snapshots and duplicate root-level status exports are intentionally excluded from the active documentation set. The git commit history remains the source of historical change traceability.
