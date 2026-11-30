# MeshNet — current roadmap audit

**Audited:** 2026-11-30  
**Repository:** `esi2ei/meshnet`  
**Baseline:** `main` at `cd7af1ce7088353e1b613b8329796e5efd7b81a6`  
**Previous merged baseline:** PR #54, merge commit `cd7af1ce7088353e1b613b8329796e5efd7b81a6`

## Current source and evidence

The current integration inventory is maintained in [meshnet-roadmap-integration-audit-v27.md](meshnet-roadmap-integration-audit-v27.md), with module-by-module dispositions in [ROADMAP_MODULE_INTEGRATION_DECISIONS.md](ROADMAP_MODULE_INTEGRATION_DECISIONS.md). The only active execution queue is [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md).

The v27 inventory classifies 77/104 modules as active wired/adapter/experimental/release-gated, 15/104 as superseded by stronger active adapters, and 12/104 as genuinely unconnected due to external authority or infrastructure requirements. These are source-integration classifications, not product-completion percentages.

The roadmap workspace contains 241 registered work products and retains all 151 original roadmap slots. The expanded `roadmap-scaffold/` directory and `roadmap-scaffold.zip` are synchronized implementation work products containing code, tests, specifications and evidence templates. They are not disposable completed-task documentation.

## Verified and unverified boundaries

PR #51 was merged. Its historical exact-head CI evidence included:
- Web typecheck and production build.
- Offline infrastructure/roadmap validation.
- Native E2EE Rust tests: 6 passed.
- Focused Android API 36 instrumentation: 236 passed, 0 failed.

The unmerged Draft PR #55 (branch fix/android-crash-settings-ux-20261130) has separate, newer exact-head evidence at `d1fb89d2dd4d76229bc9e2e3c15f12a8c39a5ae3`:
- Node 22 typecheck and production build passed.
- Offline infrastructure and roadmap validation passed; the Python suite reported 23 tests passed.
- Native E2EE Rust tests: 6 passed; Android native libraries built and ABI verification passed.
- Android debug APK assembled; APK signature and checksum verification passed.
- The full API 36 emulator instrumentation suite completed **443 tests, 0 skipped, 0 failed**.

These results apply to the Draft branch, not the current main baseline, and do not close physical-device interoperability, independent security review, production-service, legal, or release gates. The 443 tests ran on an emulator; they do not prove BLE/Wi-Fi behavior or OEM lifecycle reliability on real hardware.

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
