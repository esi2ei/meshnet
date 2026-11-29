# MeshNet v24 — source completion audit

**Date:** 2026-11-29  
**Baseline:** `meshnet-roadmap-infrastructure-v23.zip` and the extracted source workspace  
**Scope:** source-level implementation, service wiring, focused local tests and archive integrity. This is not a production-release sign-off.

## Executive summary

v24 adds source-level behavior to two previously incomplete workstreams and tightens the project status evidence. It does not claim that every roadmap feature is complete.

### DATA-01 — private file access and revocation

- Private content is encrypted with authenticated AES-GCM; each recipient receives an independent random content key.
- Content keys are wrapped using the authenticated recipient-specific Olm transport and recovered from the encrypted E2EE vault.
- The envelope is bound to the exact group, owner, recipient, file digest and key fingerprint; receiver verifies the decrypted plaintext SHA-256 before exposing the file.
- Private transfer rechecks READ/DOWNLOAD grants at manifest, chunk, completed-file listing and read/export boundaries.
- Owner-signed revocation generations are monotonic per file. Durable queue rows are stored in the active encrypted group namespace, and ACK state is tracked independently for each required recipient.
- Reconnect retry sends only to the exact pending recipient. A newer signed grant for one recipient can supersede that recipient's stale revoke retry without retiring other recipients' outstanding obligations.
- A single-recipient revoke is committed to the durable queue before network dispatch; private deletion queues all revocations before removing the owner copy.
- Explicit limit: revocation prevents future authorized access/transfer but cannot erase a copy already downloaded by a recipient.

### NET-01 — authenticated overlay address leases

- The active Android service reserves group-scoped IPv4 leases in the encrypted blob store before establishing the TUN interface.
- Local address selection probes around retained leases rather than relying on a hash being collision-free. Active and recently expired leases prevent premature address reuse.
- Remote claims bind group ID, enrolled peer identity, key fingerprint, IPv4 address, generation, issue time and expiry in a canonical signed payload.
- Claims have bounded lifetime and signature size, reject stale/future/invalid claims and are verified against the current ACTIVE membership key.
- The route is installed only after signature verification and atomic persistence of the lease. Lower generations and same-generation address substitution are rejected.
- Open: distributed authority and deterministic conflict/partition-merge convergence across independent peers; multi-device route recovery evidence.

### Existing v23 changes retained

The global E2EE bridge still routes before committing the replay marker and ACK; it does not ACK when durable marker persistence fails. VPN DNS uses a validated non-VPN network, fails closed when Android Private DNS is active and permits a single bounded TCP retry only for UDP timeout/truncation on the same network/resolver.

## Code progress metric

The current register contains **235** work-product rows, of which **102** are tracked main-source implementation entries. **37 (36.3%)** have live, adapter, policy or otherwise connected source wiring statuses. **65 (63.7%)** remain `SOURCE_ADDED_NOT_PRODUCTION_WIRED`. This percentage measures wiring status only; it is not a claim that those 37 entries have passed full Android/runtime acceptance or that the remaining 65 are all missing code.

Workspace inventory: 235 registered roadmap work products, 236 non-empty workspace files including the register, all 151 original roadmap slots populated, 102 Kotlin main sources and 61 Kotlin test sources.

## Remaining code and acceptance work

- Connect the remaining isolated main-source modules where they are intended for the active product; remove or explicitly defer obsolete/duplicate implementations only after call-site and dependency review.
- Complete deterministic IP conflict resolution and partition-merge convergence.
- Complete storage migration/corruption/recovery behavior, account/identity recovery UX and downloaded-copy handling.
- Run authentic Android Gradle builds, Android instrumentation, JNI/Rust builds and application-level tests; shim compilation is not a substitute.
- Run multi-device local/cross-region interoperability and performance tests.
- Complete web and Solana builds with real dependency locks/toolchains.
- Obtain independent cryptographic/protocol review and release approval.

No feature is described as production-ready solely because its source is present or a local test passes.
