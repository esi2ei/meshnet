# MeshNet offline continuation — validation record v10

Date: 2026-11-29

## Scope

This update continues from `meshnet-source-roadmap-implementation-v9.zip`. No network access, GitHub push, merge, or remote branch change was used. The production chat path remains v6; this pass adds only signed, expiring v6-only capability-preview exchange. V7 application group-packet and receipt transport remain disabled.

## Code and organization changes

- Added `V7CapabilityAnnouncement` with a domain-separated P-256 signature transcript binding group, member ID, public key, advertised versions/features, issue and expiry times, and nonce.
- Added `CAPABILITY` as a distinct bounded `~V7C1` chunk transfer kind.
- Connected `MeshForegroundService` to the roadmap runtime's authenticated v6 ephemeral overlay. It broadcasts local capability previews and intercepts capability chunks before user-chat handling.
- Accepts peer preview only when the outer origin is an ACTIVE member in the current local signed roster, the inner identity signature is valid, and group/member/public-key bindings match.
- Capability leases persist in the active group's SQLite-backed blob namespace. Store format v2 adds `issuedAt`, prevents an older signed preview from overwriting a newer one, prunes expired records, and reads legacy v1 records.
- Legacy v1 capability leases without `issuedAt` remain readable for migration but evaluate as `V6_ONLY`; they cannot make a peer `V7_READY`.
- The service explicitly calls `acceptTransportChunk(..., allowDataTransfers=false)`. V7 `GROUP_PACKET` and `RECEIPT` transfers are consumed/dropped and do not fall through to chat. The local advertisement is v6-only and includes `group-delivery-v7-preview-disabled`.
- Fixed the receipt verifier test fixture to use the deterministic receipt-ID contract so its equivocation assertions reach the intended persistence boundary.
- Added five targeted capability tests: signed round-trip/v6-only status, anti-replay, legacy v1-to-v2 migration, issue-less lease rejection, and capability chunk assembly/malformed transfer rejection.

## Verification results

- **145 Kotlin roadmap source/test files compiled** with the installed Kotlin compiler against temporary Android, SQLite, and JUnit-compatible API shims.
- **73 pure-JVM test methods passed; 0 failed** using a local reflection runner. This is not Android Instrumentation.
- `python3 tools/verify_source_bundle.py`: PASS.
- `python3 tools/verify_roadmap_workspace.py`: PASS after rebuilding the independent nested archive.
- The original 151 roadmap work-product paths from the previous source register were compared with the current workspace: 151/151 exist and are non-empty.
- Current `roadmap-scaffold` inventory: 212 files, 0 zero-byte files, 145 Kotlin files (51 test sources), 61 Markdown/text work products, 3 CSV registers, 211 status-register rows, 0 unregistered files.
- ZIP CRC and inventory checks are performed after final packaging.

## Not run / offline blockers

- Android Gradle build and Android Instrumentation: NOT RUN. `mobile/gradle/wrapper/gradle-wrapper.jar`, `mobile/gradlew`, `mobile/gradlew.bat`, and Android SDK 37 are absent; no system Gradle installation or Gradle distribution cache was found.
- Web build: NOT RUN. `package-lock.json` and `node_modules` are absent. `npm install --package-lock-only --offline` failed with `ENOTCACHED` for `@tailwindcss/vite`; no lockfile was fabricated.
- Solana/Anchor build: NOT RUN. Cargo, rustc and Anchor toolchains plus `solana/Cargo.lock` and dependency cache are absent; no lockfile was fabricated.
- Real SQLite/AndroidKeyStore behavior and multi-device BLE/Wi-Fi interoperability: NOT RUN.
- Independent cryptographic audit and protocol sign-off: NOT RUN.

## Current product boundary

The capability preview is inventory/diagnostic plumbing only. It is not a mutual v7 negotiation and cannot authorize v7 data transmission. The MainActivity composer still uses legacy v6. The candidate payload cipher still uses the shared group key and is not per-device end-to-end encryption, does not provide a ratchet, and does not provide forward secrecy. Do not remove the data-transfer gate or claim reliable group delivery until the wire protocol is approved, the per-device session design is reviewed, the app send/receive/UI path is integrated, and Android/multi-device tests pass.

No product-acceptance percentage was increased in this pass. No GitHub operation was performed.
