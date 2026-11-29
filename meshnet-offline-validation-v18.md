# MeshNet v18 — offline validation report

**Date:** 2026-11-29  
**Scope:** local source snapshot only; no remote Git operation was performed.

## Connected application paths

- **ISSUE-17 authenticated route control:** signed route advertisements are accepted only from ACTIVE roster members whose public key is bound to the outer sender; malformed, replayed, expired and looping paths are rejected. The ingress peer is the only next hop trusted for an advertised route. Alternate authenticated ingress paths are retained for failover when one peer disconnects. Sequence counters and receive-side replay watermarks are group-scoped and persisted in Android SharedPreferences; watermark writes are synchronous, fail-closed and bounded to 4,096 records.
- **ISSUE-18 public device identity export:** the native Android flow signs a canonical device ID/public-key/fingerprint/expiry proof with the Keystore identity and protects it with PBKDF2-HMAC-SHA256 plus AES-256-GCM. The private Keystore key is not exported.
- **ISSUE-22 offline library:** authorized search checks local ACTIVE membership and current READ/DOWNLOAD grants before returning private rows. The actual publish/download commit paths consult the quota guard before writing bytes.
- **DATA-01 private files:** owner-signed grants, recipient approvals, group-scoped persistence, per-recipient grant/revoke paths and READ/DOWNLOAD enforcement remain connected across manifest, chunk, completion, catalogue, listing and export boundaries.
- **ISSUE-19 messaging ACL:** group and direct sends require the local device to be ACTIVE and its roster key to match the local identity before the ACL check and Router dispatch.
- **ISSUE-25 offline wallet budget:** the outgoing voucher and device-local daily-spend counter are committed before radio enqueue, guarded by a process-wide lock; clock rollback fails closed.
- **NET-04 VPN retry:** bounded encrypted group-scoped retry persistence remains connected to the active IP router.

## Validation performed in this snapshot

| Check | Result |
|---|---|
| `tools/verify_live_feature_wiring.py` | PASS — 66 source wiring assertions across 9 files |
| `tools/verify_private_file_integration.py` | PASS — 38 private-file integration assertions |
| `tools/verify_roadmap_sql.py` | PASS — SQL decision-model checks |
| `tools/verify_source_bundle.py` | PASS — required paths, configuration, JSON/XML and source invariants |
| `tools/verify_roadmap_workspace.py` | PASS — 228 registered work products, 229 workspace files, 151/151 original slots populated, nested ZIP byte-identical |
| Targeted JVM route/control/identity-export tests | PASS — 11 tests, 0 failures |
| Targeted JVM route-registry/failover tests | PASS — 3 tests, 0 failures |
| Shell/Python syntax checks | PASS |

The full `tools/run_roadmap_jvm_tests.sh` suite did not complete within the available execution window. The previous v17 baseline of 109 passed/0 failed is historical evidence only and is **not** presented as a fresh v18 full-suite result.

## Not verified / intentionally gated

- Android Gradle build, APK assembly, Android Instrumentation, Keystore/SQLite integration and physical-device radio interoperability were not run. The available package lacks the Gradle wrapper JAR/executable and Android SDK/build toolchain.
- The web dependency-backed build/typecheck was not run; package lock and dependency cache are unavailable.
- Rust/Solana Cargo/Anchor build and tests were not run; Cargo lock and toolchain/cache are unavailable.
- v7 group application-data/receipt transport remains disabled. The connected app continues to use the established v6 application-data path until protocol interoperability, key negotiation and receipt semantics receive integration validation.
- Per-device E2E encryption, forward secrecy/ratchet, authoritative membership, message edit/delete history, semantic recipient revocation acknowledgements, downloaded-copy deletion, group governance/reputation/arbitration, internet gateway relay, video media transport, global financial settlement/double-spend consensus and production escrow remain incomplete or externally dependent.
- The offline wallet uses provisional `MESH-LOCAL-UNIT` records; it is not real money, a globally authoritative balance or settlement.
- Product acceptance remains 12/48 (25.0%); detailed engineering checklist remains 38/84 (45.2%). These are separate roadmap measures and were not increased by source-only integration.

## Conclusion

This archive contains the full expanded source snapshot and its role-organized roadmap workspace. The connected features above are wired to active source entry points; the unverified and gated items remain explicitly marked rather than presented as working features. This report does not claim release readiness or full roadmap completion.
