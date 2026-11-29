# MeshNet — consolidated offline roadmap audit v19

**Date:** 2026-11-29  
**Input:** `meshnet-roadmap-implementation-v18.zip`  
**Mode:** offline source edits and local validation only. No GitHub/GitLab fetch, branch change, issue update, pull request or merge was performed.

## Executive result

The v19 package connects additional feature paths into the active Android service and dashboard. This is a source/runtime integration milestone, **not completion of the full product roadmap and not a production release**. The project still requires a provisioned build environment, real multi-device tests, protocol/security review, owner decisions and external financial/legal acceptance.

### Workspace integrity

- Original roadmap roles populated: **151/151**.
- Registered implementation work products: **231**.
- Non-empty files in `roadmap-scaffold/`: **232** including `STATUS_REGISTER.csv`.
- Kotlin main sources in roadmap workspace: **101**.
- Kotlin test sources in roadmap workspace: **58**.
- `roadmap-scaffold.zip` is refreshed from the expanded folder and verified file-for-file by `tools/verify_roadmap_workspace.py`.

### Connected feature paths

| Feature | v19 source/runtime connection | Boundary still open |
|---|---|---|
| Group/direct messaging ACL (ISSUE-19) | Sender checks local ACTIVE membership, exact device-key binding and SEND policy before Router dispatch | Not owner-authoritative remote moderation; edit/delete/expiry history not wired to durable chat store |
| Experimental group delivery (MSG-01) | Per-group opt-in; signed capability profile; complete local roster gate; immutable recipient snapshot; durable sender outbox; receiver replay/message persistence before signed per-member receipt; no silent v6 downgrade | Shared group AES-GCM key, not per-device E2E; no ratchet/forward secrecy; multi-device tests and independent review absent |
| Governance/reputation/arbitration signals (ISSUE-20/21/26) | Signed bounded commands; encrypted group-bound append-only journal; idempotency; cross-group rejection; advisory local tally; UI and service bridge | Best-effort transfer only; no per-member semantic ACK; no owner-authoritative quorum/role mutation or final arbitration |
| Authenticated routing (ISSUE-17) | ACTIVE-key-bound route signatures, persisted replay watermarks, loop/expiry checks, ingress validation and alternate-route handling | Physical multi-device convergence/failover and Android instrumentation absent |
| Private files (DATA-01) | Owner-signed grant, recipient approval, READ/DOWNLOAD checks, private catalog/portal filtering, revocation journal and encrypted group namespace | No per-recipient E2E file content key; offline revocation is best-effort and cannot erase downloaded copies; device instrumentation absent |
| Distributed storage (ISSUE-22) | Authorized search and local quota checks before publication/download commit | Owner-authorized renewable quota leases, backup lifecycle and device crash evidence remain open |
| Public device identity (ISSUE-18) | Signed public identity proof can be exported under passphrase-based encryption; private Keystore key stays non-exportable | Not a private-key recovery/re-enrollment mechanism; onboarding and revocation remain open |
| Wallet budget (ISSUE-25) | Device-local daily cap and rollback guard enforced before signed voucher queue/send | Local non-monetary records only; no global balance, double-spend consensus or settlement |
| VPN/IP retry (NET-04) | Bounded group-scoped encrypted retry queue and durable state | Android process-death/OEM/physical networking tests remain open |

## Roadmap progress — do not conflate source wiring with acceptance

The product acceptance checklist remains **12/48 (25.0%)** and the detailed engineering checklist remains **38/84 (45.2%)** in the project source-of-truth. v19 source connections do not automatically close acceptance items because Android compilation, instrumentation, security review, physical-device interoperability and owner approvals remain open.

The previous snapshot of GitHub issues #17–#28 (0 fully accepted, 8 partial, 4 not implemented) is historical. Remote issue and pull-request state was not rechecked for this offline package.

## Outstanding work that cannot truthfully be called complete here

1. **Production-grade E2E:** adopt and integrate an audited maintained per-device session/group protocol; enrollment/fingerprint approval; key rotation/revocation/recovery; forward secrecy/ratchet; cross-language vectors; independent cryptographic review.
2. **Authoritative governance and arbitration:** owner/manager delegation model, eligible voter proof, anti-Sybil resistance, deterministic quorum/tie-break and timeout rules, independent evidence workflow, per-member delivery acknowledgements and replicated conflict handling. Current records are signed signals only.
3. **Message edit/delete/moderation:** durable versioned message history and signed author/moderator commands, receiver authorization, tombstone propagation, offline convergence and evidence UI.
4. **Internet sharing:** public gateway/NAT and provider egress, explicit provider/consumer consent, byte-accurate metering, abuse controls, billing, carrier/legal approval and hardware/network validation. The current overlay is a private intranet.
5. **Financial settlement:** an audited and deployed contract/program, trusted asset/authority configuration, recipient-measured payload accounting, escrow lifecycle, distributed ledger/reconciliation, double-spend controls, wallet/provider integration and legal/financial review. Current local voucher units are non-monetary.
6. **Video media:** session negotiation, camera/microphone permissions, codecs, congestion control, relay/NAT traversal, lifecycle cleanup and device interoperability. A lifecycle policy module is not a video transport.
7. **Build/release:** Android Gradle/APK/Instrumentation, dependency-backed React/Vite checks, Rust/Anchor builds, signing, privacy/support/legal decisions and store acceptance.

## Environment limitations

This work environment lacks Gradle and Gradle wrapper JAR/scripts, Android SDK Platform 37 and Gradle dependency cache; it lacks `node_modules`, `package-lock.json` and npm cache for the web build; it lacks `cargo`, `rustc`, `Cargo.lock` and Rust/Anchor dependency cache. No Android emulator/physical devices or external service credentials are present. No such dependencies or evidence were fabricated.

