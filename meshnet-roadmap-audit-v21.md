# MeshNet consolidated roadmap and infrastructure audit v21

**Date:** 2026-11-29  
**Input:** `meshnet-roadmap-infrastructure-v20.zip` plus v21 source fixes  
**Scope:** source integration, local simulations, automated validation and offline bundle integrity. No remote Git operation, production deployment, chain operation or physical-device acceptance was performed.

## Executive result

v21 is a source-and-validation milestone. It retains the v20 online infrastructure (signed control plane, PostgreSQL schema, one-use enrollment, WebRTC signaling/TURN, metered web gateway and finalized escrow indexer) and advances the client E2EE source path around the pinned vodozemac Olm/Megolm provider. It also fixes a governance payload validation defect discovered by actually executing the full JVM suite.

The result is **not a production release**. The available environment allowed Python service tests, JCA crypto protocol tests, Kotlin source compilation against shims, pure JVM roadmap tests and static bundle verification. It did not allow Docker, Android/Gradle, Rust/NDK, native JNI, Solana or physical-device execution.

## Roadmap workspace integrity

- Original role slots populated: **151/151**.
- Registered work-product rows: **231**.
- Non-empty workspace files: **232**.
- Kotlin main sources: **101**.
- Kotlin test sources: **58**.
- Nested `roadmap-scaffold.zip`: regenerated after the v21 source correction and verified byte-for-byte against the expanded tree.

These counts describe the source workspace; they do not constitute product acceptance.

## v21 source changes and connections

1. **E2EE provider integration:** pinned vodozemac 0.11.2 Olm/Megolm JNI source, Android coordinator, signed provider identity/OTK publication, per-device Olm direct sessions, per-member Megolm key distribution, roster-bound epochs, strict FIFO encrypted outbox, encrypted state vault and durable cursor/inbox.
2. **Fail-closed group setup:** per-group opt-in is persisted while devices publish keys; no legacy or plaintext downgrade; all active devices must be ready; a changed membership-generation fingerprint requires a new epoch; pending distribution resumes only for its original roster.
3. **Control-plane constraints:** signed one-time prekeys are checked against enrolled P-256 device identity; OTK consumption is atomic; membership is rechecked for signaling and historic events are restricted to members' join generation.
4. **Governance correction:** appeals now accept an explicit `appeal filed` state marker or a SHA-256 evidence reference, while arbitrary free-form/private content is rejected. The bounded journal remains signed, group-scoped and idempotent.
5. **Test coverage:** offline validation now invokes the pure JVM suite instead of omitting it from the main validation entrypoint.

## Executed evidence

| Suite | Result |
|---|---:|
| Python infrastructure integration | 15 passed, 0 failed |
| Pure JVM roadmap suite | 124 passed, 0 failed |
| Actual Kotlin/JCA P-256 prekey protocol harness | PASS |
| E2EE coordinator/control-plane Kotlin shim compile | PASS |
| E2EE epoch transition harness | PASS |
| Live feature wiring | 85 assertions PASS |
| Private-file authorization integration | 38 assertions PASS |
| E2EE source integration invariants | 21 checks PASS |
| SQL, source bundle, roadmap archive and Compose checks | PASS |

## Remaining acceptance gates

- **Android:** provide Gradle wrapper scripts/JAR, compatible Gradle/AGP/Kotlin distribution, Android SDK 37/NDK and emulator or physical devices; then assemble APK, run instrumentation, verify Keystore/AtomicFile behavior and test BLE/Wi-Fi/VPN/WebRTC.
- **Native E2EE:** run `cargo test --all-targets`, build `arm64-v8a` and `x86_64` JNI libraries with Rust 1.89 and Android NDK, verify JNI ABI and execute two-device Olm/Megolm interoperability. This environment has no Cargo/rustc.
- **Online stack:** launch Compose with operator-managed secrets, HTTPS domain, firewall and public TURN IP; perform DB migration/restore, signaling, TURN relay and quota tests. Docker is unavailable here.
- **Web UI:** install dependencies using a committed npm lockfile or verified offline cache and run build/typecheck. The source bundle has no `package-lock.json` or `node_modules`.
- **Settlement:** build/test/deploy the Anchor program on Devnet, initialize PDAs, exercise wallet-signed escrow and reconcile finalized events. Solana toolchain/wallet are not present.
- **Security and operations:** independent cryptographic and penetration review, abuse controls, rate limits, backup restore drills, production observability and financial/legal review.

## Product/runtime boundaries

- The vodozemac source path is Olm/Megolm, not a claim that Signal's libsignal library is enabled. The native crate and Android runtime were not built here; therefore source-level integration is not device-verified or independently audited.
- Video remains one-to-one WebRTC; no SFU or multiparty conference.
- Internet egress remains restricted to metered TCP 80/443 CONNECT; it is not arbitrary IP/UDP NAT or a general VPN gateway.
- Governance votes are server-coordinated and auditable, not decentralized consensus or threshold arbitration.
- Escrow indexing is source-only until the contract is built, deployed and configured; no real money movement is claimed.

## Conclusion

The v21 ZIP can be used as the complete offline source and test workspace for the next build/deploy stage. The software-source and locally executable test work in this environment is complete for this iteration. Production completion remains conditional on the explicit environment and external acceptance gates above; those cannot be truthfully substituted by prediction or source simulation.
