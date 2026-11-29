# MeshNet offline continuation — validation record v11

Date: 2026-11-29

## Scope

Continued from `meshnet-source-roadmap-implementation-v10.zip`. All work was local and offline. No GitHub operation, remote dependency resolution, push, merge, or branch update was performed.

## Implementation changes

- Added `GroupCapabilityInventory`, a read-only projection of short-lived signed capability leases for the current ACTIVE membership roster.
- Added `CapabilityLeasePersistence.inspect(...)` so expired but structurally valid leases can be shown as `EXPIRED` without making the normal authorization lookup accept expired records.
- The inventory distinguishes `UNKNOWN`, `V6_ONLY`, `EXPIRED`, `KEY_CHANGED` (when surfaced by a future provider), and `V7_READY`; current service advertisements remain v6-only.
- `GroupCapabilityInventorySnapshot.v7DataTransfersEnabled` is hard-coded false by design. Even a future lease that projects as `V7_READY` cannot enable the service data plane.
- Exposed the inventory through `MeshForegroundService.groupCapabilityStatusJson()` and `MainActivity.runtimeStatusJson()` with a short five-second cache. Only member IDs and lease timestamps are returned; public keys and passphrases are not exposed.
- Added a dashboard section that shows capability inventory and explicitly labels the v7 data plane OFF.
- Added regression coverage for self-member exclusion, unknown/v6-only/expired counts, and the invariant that even a complete v7 lease never enables data transfer.

## Validation performed

- Targeted Kotlin compilation of the new inventory model, capability lease store, and the capability tests using the installed Kotlin 1.9 compiler and a temporary JUnit-compatible shim: PASS.
- Targeted inventory test runner: **4 passed, 0 failed**.
- `python3 tools/verify_source_bundle.py`: PASS, including new inventory/UI safety invariants.
- `python3 tools/verify_roadmap_workspace.py`: PASS after rebuilding the independent inner ZIP.
- TypeScript syntax transpilation for the modified dashboard component: performed separately with the globally installed TypeScript compiler API; this is syntax validation, not full project type-checking.
- ZIP packaging and nested roadmap archive checks: performed after the report was written.

## Explicit non-claims / remaining blockers

- The v7 application data plane remains disabled. This inventory is not mutual negotiation and not a transport authorization.
- The production chat composer remains v6. No v7 message, delivery receipt, or per-device E2E session is claimed active.
- Full Android Gradle build and Instrumentation are still blocked by the absent authentic Gradle Wrapper, Android SDK 37 and dependency cache.
- The web project cannot be fully type-checked or built offline without its exact npm lockfile and cached dependencies. No lockfile was fabricated.
- Solana/Anchor cannot be built offline without the Rust/Anchor toolchain, lockfile and dependency cache.
- AndroidKeyStore/SQLite behavior on a real device, BLE/Wi-Fi multi-device interop, independent cryptographic audit, production signing and external approvals remain unverified.

No product-acceptance percentage was increased. No GitHub operation was performed.
