# MeshNet E2EE runtime integration v21

**Status:** integrated source prototype; native and Android runtime acceptance is still pending.

## Cryptographic layout

- The Android Keystore P-256 device identity is the enrolled root of trust for provider keys. The device signs the Curve25519/Ed25519 identity bundle and every Curve25519 one-time prekey with separate, domain-separated canonical payloads.
- The pinned Rust provider is `vodozemac = 0.11.2` (Rust 1.89, edition 2024). Its JNI boundary exposes narrow Olm account/session and Megolm group-session operations. Pickles are private state and must only be persisted through the Android Keystore AES-256-GCM vault; they must never be logged or uploaded.
- Direct device messages use Olm sessions. The first outbound message authenticates and consumes the receiver's signed one-time prekey; later messages use the persisted Olm session ratchet.
- Group messages use Megolm. A sender creates a new Megolm epoch and sends its session key individually to each active device inside that device's authenticated Olm session. The group key is never sent in plaintext to the relay.
- The sender binds each epoch to a fingerprint of the full active roster, including each member's membership-generation sequence. A join/rejoin/revocation changes the fingerprint and requires a new epoch. A previous epoch is never shared with a device that joined later.
- The epoch status is stored as `PENDING` before network I/O and becomes `READY` only when each member's key delivery is accepted or durably queued. Group sends are blocked while pending. A saved pending epoch can resume only against exactly the same roster.
- The encrypted FIFO outbox persists the Olm/Megolm ratchet update and its ciphertext before sending. One failed earlier delivery blocks later sends so that a group key cannot be overtaken by messages encrypted with that key. Retries retain the original message ID and ciphertext.
- Inbound session state, inbox items and server event cursor are committed atomically in the encrypted vault. A failed decrypt does not advance the cursor. Megolm session IDs are bound to both authenticated sender and a hash of key material.

## User and operator flow

1. Deploy the control plane behind HTTPS/WSS and configure a group member's app with the control-plane origin.
2. Every Android device must be enrolled and have an active membership in the same group.
3. Each device explicitly opts in to E2EE for that group. It creates/restores its local Olm account, publishes its signed identity and one-time prekeys, and keeps retrying maintenance while other members prepare.
4. The group sender may establish the first Megolm epoch only when the server reports every active member ready. There is no silent fallback to the legacy shared group key or plaintext.
5. If the roster changes, the old epoch stops being usable for new sends and a new epoch is distributed to the current roster.
6. If the Android Keystore key or local Olm account is lost, the client fails closed and requires device recovery/re-enrollment; it must not silently create a new account while stale server prekeys exist.

## Validation actually executed in this workspace

- Python integration tests exercise signed enrollment/API requests, replay rejection, one-use invitation and OTK concurrency, membership revocation, WebSocket signaling, and quota-accounted gateway sockets.
- A 100-virtual-device test exercises signed identity/prekey publication, parallel OTK consumption and membership readiness.
- The actual Kotlin P-256 identity/prekey payload implementation is compiled and executed in a JVM harness with JCA crypto; domain separation, device binding, tampering, duplicate IDs and key lengths are tested.
- The Android coordinator, control-plane client and native-call contracts are Kotlin-compiled against test-only Android/JSON/native shims. This validates Kotlin syntax and contracts, not the real Android runtime or JNI library.
- The pure JVM roadmap suite executes the dependency-free roadmap policy/persistence tests.

## Explicitly not proven here

- `cargo test`, Android cross-compilation, JNI ABI/linkage and native Olm/Megolm crypto are not executed because Cargo/rustc/Rust target toolchains are unavailable in this environment.
- The Android app, Android Keystore/AtomicFile behavior, instrumentation tests, APK packaging and physical-device interoperability are not executed because Gradle, wrapper scripts/JAR and Android SDK/emulator are unavailable.
- Docker/PostgreSQL/Caddy/Coturn production startup, actual public-network ICE/TURN traversal, internet egress, Solana program compilation/deployment and real settlement are not executed.
- The source integration has not received an independent cryptographic/security audit. Do not make production safety, compliance, or forward-secrecy claims solely from these local tests.

## Relevant source

- `mobile/app/src/main/java/com/meshnet/app/MeshE2eeCoordinator.kt`
- `mobile/app/src/main/java/com/meshnet/app/MeshE2eeStateStore.kt`
- `mobile/app/src/main/java/com/meshnet/app/MeshE2eeVault.kt`
- `mobile/app/src/main/java/com/meshnet/app/MeshPreKeyProtocol.kt`
- `mobile/native/meshnet-e2ee/src/lib.rs`
- `infra/control-plane/server.py`
- `tools/verify_e2ee_integration.py`
