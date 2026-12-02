# MeshNet security threat model (working draft)


## Current v21 source boundary

The app has an experimental v7 group send/receive path behind per-group opt-in, signed ACTIVE-member capability checks, durable snapshots/outbox and signed receipts. The additional E2EE source path uses vodozemac Olm/Megolm: P-256 device signatures authenticate provider identity and one-time prekeys; direct messages use per-device Olm sessions; group Megolm keys are distributed individually through Olm; and group epochs are bound to the active membership generation and rotate after roster changes. The encrypted FIFO outbox preserves key-before-message ordering, while an Android Keystore AES-GCM vault stores account/session state. The Rust JNI crate and real Android runtime were not built or exercised in this workspace, so these are source-level protections awaiting native/device validation and independent review, not accepted production security properties. The legacy shared-key AES-GCM path remains in use unless a group explicitly enables E2EE; no silent downgrade is allowed once E2EE sends are selected. Signed governance events remain auditable signals, not owner-authoritative consensus. Private-file grants are application-level authorization, not cryptographic confidentiality against every group member. Local wallet caps do not provide global settlement.

**Status:** offline source-derived working draft; not an independent security audit or approved release threat model.  
**Review date:** 2026-11-29.  
**Scope:** Android mesh transports, group messaging/membership, offline file library, local network/VPN plane, dashboard bridge and wallet/escrow prototypes.  
**Related design:** [PROTOCOL_V7_DESIGN.md](PROTOCOL_V7_DESIGN.md) is a draft group-delivery protocol proposal and depends on decisions recorded here.

## v21 validation status

Local evidence currently includes 15 Python service tests, 124 pure JVM roadmap tests, JCA P-256 identity/OTK tests, Kotlin coordinator compilation against test-only shims and static source-integration checks. It does not include Rust/vodozemac compilation, JNI linkage, Android Keystore instrumentation, physical devices or independent crypto audit. See `meshnet-offline-validation-v21.md` and `docs/E2EE_RUNTIME_V21.md`.

## 1. Purpose and security posture

This document identifies assets, trust boundaries, attacker capabilities, current protections and gaps visible in the checked-in source. It is intended to make implementation order and release blockers explicit. It does not certify the cryptography, Android lifecycle, BLE/Wi-Fi transports, local storage, smart contract or release process.

MeshNet is currently a pre-release prototype. A feature being present in source or passing a local source-level check is not evidence that it is secure, interoperable or production-ready. Release decisions require reproducible builds, adversarial tests, physical-device evidence and independent security review.

## 2. System boundaries and data flow

### 2.1 Peer and transport plane

Android devices exchange frames over BLE/GATT, Wi-Fi Direct, Wi-Fi Aware and relayed routes. `MeshRouter` validates frame structure and authenticated origin, encrypts/decrypts using the active group key, handles message/ACK/ephemeral kinds and updates mutable route metadata when relaying. Transport peers and relay paths are not inherently trusted merely because they can forward bytes.

### 2.2 Identity and group membership

Each installation has a P-256 signing identity stored through Android Keystore. The node ID is derived from the public key. Signed JOIN/LEAVE events are recorded in an append-only SQLite membership log. Paged synchronization is crash-resumable and its persistent cursors are group/peer/remote-store scoped. A local merged roster can expose counter gaps/conflicts but is not global consensus and does not prove that every offline partition has seen the same membership state.

### 2.3 Group message and receipt path

The default/legacy `MeshCrypto` path derives an AES-GCM key from an out-of-band passphrase using PBKDF2-HMAC-SHA-256 and a fixed project salt. The same group key is shared among participating devices. v6 frames have an origin identity signature and AES-GCM AAD; a generic v6 ACK is only valid for a directed destination and is not group delivery evidence.

The separate experimental E2EE path in v21 uses a vodozemac provider: device P-256 signatures bind the provider Curve25519/Ed25519 identity and one-time prekeys; direct payloads use Olm sessions; Megolm group session keys are sent individually via each member's Olm session. The sender binds each epoch to the ACTIVE roster and join-generation fingerprint, persists `PENDING` before distribution and blocks group sends until key delivery is accepted or durably queued for every active device. Membership changes require a new epoch. The client encrypts its local Olm/Megolm state with Android Keystore AES-GCM and stores crypto state, inbox and event cursor atomically. This integration is source-level only here: the Rust provider, JNI ABI, Android Keystore/AtomicFile behavior and two-device interop have not been built/run in this workspace. Do not make production security or forward-secrecy claims until the exact provider/version and integration receive native/device tests and an independent review.

### 2.4 Offline library and local files

The offline library publishes content-addressed SHA-256 IDs, stores local blobs and catalogues, supports resumable transfer and maintains owner/revision-bound revocation tombstones. Current catalogues and blobs are group-visible, not a private-file ACL system. Group namespaces are derived from a hash of the active group ID. Revocation replay is bounded and best-effort; per-peer confirmation is not implemented, and already-downloaded copies are not remotely erased.

### 2.5 Overlay network, DNS and VPN

The app has a private overlay address/route plane, local `.mesh` DNS and Android VPN/TUN plumbing. The outbound VPN retry path now persists a bounded 15-second queue in the active group's Keystore-encrypted SQLite blob namespace, so a short service/process recreation can restore pending rows while the key and database remain available. This is best-effort packet retry, not guaranteed application delivery; Android reboot, key invalidation, clock changes, OEM lifecycle and real-network behavior remain unverified. The VPN is a private mesh overlay, not an unrestricted public Internet gateway or NAT service.

### 2.6 Dashboard, wallet and contracts

The Android app embeds a local web dashboard with a native bridge. Wallet support includes a local voucher/receipt prototype and Devnet wallet authorization/transfer flow. The escrow program exists as source but has not been built/deployed/audited in this offline source snapshot. No feature should imply real-money balance, production settlement or production escrow.

## 3. Assets and security objectives

| Asset | Security objective | Current source boundary |
|---|---|---|
| Device signing private key | Confidentiality and integrity; no silent identity replacement | Android Keystore P-256 identity; recovery/re-enrollment policy is incomplete |
| Group passphrase / legacy AES key | Confidentiality and lifecycle control | Shared out-of-band key remains the legacy/default path; explicit E2EE groups use the Olm/Megolm provider source path |
| Device Olm account and session ratchets | Confidentiality, integrity, per-device peer separation | vodozemac source adapter; encrypted Keystore vault; native JNI/device validation and recovery tests pending |
| Megolm group session keys | Group confidentiality and roster rotation | Individually distributed through Olm; epochs bound to membership generation; native and physical interoperability pending |
| Message plaintext | Confidentiality, integrity, correct group isolation | Legacy groups share AES-GCM group key; E2EE opt-in groups use Olm direct/Megolm group ciphertext at source level; do not treat as production-verified |
| Message queue and receipt evidence | Durability, integrity, no false delivery claim | Outbox + snapshots + receipt rows share SQLite; at-rest encryption absent |
| Membership log/cursors | Integrity, group isolation, anti-replay | Signed append-only events and group-scoped cursor schema; at-rest encryption and global authority absent |
| Private files / metadata | Per-recipient confidentiality and authorization | Content addressing and group namespaces; private ACL and E2E encryption absent |
| Revocation state | Authenticity, durable replay, bounded retention | Owner/revision-bound tombstones; no per-peer ACK or remote deletion of downloaded copies |
| Overlay routes/IP assignments | No spoofed ownership, loops or unsafe route changes | Bounded parser/TTL/retry; authenticated allocation authority and full convergence tests absent |
| Local dashboard/native bridge | Only intended local operations, no untrusted origin access | Embedded bridge exists; complete bridge permission/origin audit remains open |
| Wallet/escrow state | No false funds/settlement claim; keys never leaked | Devnet/local-unit prototypes; exact program, audit, mainnet guard and legal controls incomplete |
| Release signing and user data | Supply-chain integrity and recoverability | Production keystore, AAB and store/privacy release gates remain open |

## 4. Trust boundaries

1. **Radio/network to app:** BLE, Wi-Fi and relay transports can drop, reorder, duplicate, delay, replay or inject packets. Validate every frame and application payload after transport delivery.
2. **Group member to group member:** legacy shared-key groups grant decryption to every key holder. In E2EE opt-in groups, P-256 device binding authenticates Olm/Megolm provider keys and the sender distributes Megolm keys to each current member through Olm. P-256 signing establishes control of a device key, not human identity, role or authorization; source-only integration still requires native/device verification.
3. **Local persisted state:** SQLite/AtomicFile files can be read, modified, rolled back or deleted by a rooted/compromised OS, backup tooling, physical extraction or app bugs. Current membership/delivery DBs and library metadata are not encrypted at rest.
4. **Dashboard to native bridge:** web content must not gain native capabilities outside a narrow, origin-bound allowlist. Local-only hosting is not sufficient proof that arbitrary content cannot invoke privileged bridge methods.
5. **Application to Android platform:** Keystore, content URI grants, foreground service, VPN permission, notification and background execution behavior vary across Android releases/OEMs and require actual platform tests.
6. **Wallet/RPC/contract boundary:** RPC responses and unsigned transaction data are untrusted; wallet authorization and on-chain deployment/program ownership must be independently checked.
7. **Build/release boundary:** downloaded artifacts, dependency metadata, toolchains and release credentials are part of the trusted computing base. Missing locks/caches make offline reproducibility unverified.

## 5. Attacker profiles

| Attacker | Capability assumed | Primary risks |
|---|---|---|
| Unauthenticated nearby device | Can advertise, connect to radios, send malformed/oversized frames | Parser abuse, resource exhaustion, route poisoning, identity spoof attempts |
| Malicious authenticated group member | Knows shared passphrase and can sign with its own enrolled device key | Read all group traffic, send malicious content, create misleading membership events, lie in self-reported receipts, flood peers |
| Malicious relay/transport peer | Can drop, delay, reorder, duplicate or selectively forward opaque frames | Availability loss, replay attempts, stale routes, capability negotiation interference |
| Compromised/rooted member device | Can read app memory/storage, copy group key and modify local databases | Group-wide confidentiality compromise, receipt fabrication for that device, token/file exfiltration |
| Stale or partitioned member | Holds an older but valid membership view or capability record | Delivery to removed devices, inconsistent recipient rosters, replay across group transitions |
| Malicious file requester/provider | Controls catalog entries, file names, transfer timing or content | Path/metadata abuse, unauthorized access, quota exhaustion, hash mismatch and privacy leakage |
| Malicious dashboard content | Attempts to call native bridge functions or access local endpoints | Privileged action invocation, local data disclosure, unintended file/permission actions |
| Malicious or compromised RPC/contract admin | Returns misleading status or controls upgrade/admin keys | Incorrect wallet display, transaction substitution, escrow custody or upgrade risk |

Out of scope for this prototype but relevant before production: nation-state radio/network interception, fully compromised Android kernel/baseband, coerced users and physical attacks against hardware security modules. Excluding them does not remove the need for ordinary device-compromise response and re-enrollment.

## 6. Current controls visible in source

- P-256 per-install device signing identity in Android Keystore with node-ID/public-key binding checks.
- AES-GCM message encryption and authenticated data under the shared group key.
- Strict v6 frame version, size, TTL/route, timestamp, identity-field and kind validation.
- Message/replay queue limits and duplicate suppression; expired or incompatible state is quarantined rather than silently treated as delivered.
- Signed membership JOIN/LEAVE records, counter-conflict visibility, paged crash-resumable sync and group-scoped sync cursors.
- Sender-signed immutable recipient snapshots and member-signed receipt primitives with expected-key binding and monotonic progression.
- One SQLite transaction for group Outbox frame + snapshot + recipient rows, with rollback/restart instrumentation source.
- Storage-level defense in depth against a generic directed ACK retiring a broadcast/group snapshot, including stale/conflicting target rows; authenticated ACK origin is passed from Router into SQLite and rechecked against the durable destination before deletion.
- Receipt chronology bound to snapshot creation time and five-minute future-skew rejection.
- Group-hashed offline-library namespaces, content hash verification, owner/revision-bound revocation tombstones and rollback on AtomicFile commit failures.
- Bounded packet retry/ACK and IP fragment assembly with source-level edge-case regression coverage.
- Private group-message delivery uses a dedicated in-app callback; the Android foreground notification receives only a generic message alert. Private-file grant/request/revocation metadata, recipient IDs, private filenames and private-transfer errors use a generic activity notification. Explicitly public file names and ordinary connectivity status remain readable. Regression tests cover message-path separation, notification redaction and ordinary-event readability.

These controls are limited to the exact source paths described. They do not prove all runtime paths invoke the primitives, and they do not replace Android instrumentation or physical-device tests.

## 7. High-priority threats and required treatment

### SEC-01 — shared group key is not per-device E2E

**Threat:** any member holding the group passphrase can decrypt all traffic and can generate its own authenticated application actions. Compromise or voluntary disclosure by one member exposes the group. Static shared-key derivation does not give forward secrecy or selective member revocation.

**Required treatment:** select an audited, maintained session/group protocol; device enrollment and fingerprint approval; per-device sessions/ratchets; group-key distribution and rotation; revocation and key-loss/recovery policy; independent crypto review. Do not invent a custom ratchet or call current AES-GCM group mode E2E.

### SEC-02 — identity is key control, not trusted membership authority

**Threat:** a valid self-signed P-256 key proves a sender controls that key, not that the human is who they claim or is authorized to join/administer a group. A malicious member can create events under its own key. Local offline replicas may disagree or be incomplete.

**Required treatment:** explicit invitation/onboarding, fingerprint verification, owner/admin policy, removal/revocation, counter/partition-conflict resolution and stale-roster signaling. Do not call a local roster global consensus.

### SEC-03 — global device revocation delivery state can remain unresolved

**Threat:** the control plane can commit a global device revocation and persist per-recipient rows, but a peer that is offline or never refreshes its inbox may not acknowledge the notice. Showing only the initial pending count can hide which devices have responded and can create pressure to overstate revocation completion.

**Current mitigation:** owner-authenticated status now exposes the most recent 100 revocation events and each required recipient's durable `PENDING` / `ACKNOWLEDGED` row, including acknowledgement timestamps. `COMPLETE` requires all required rows to be acknowledged; an empty recipient snapshot is surfaced as `NO_RECIPIENTS` with `complete=false`. A non-owner receives no owner event history. An ACK is only evidence that the recipient device acknowledged a locally verified owner-signed notice; it is not proof of human review or downstream message delivery. Missing ACK is not proof of offline state.

**Required treatment:** implement durable scheduled retries beyond manual inbox refresh; define an explicit expiry/reconciliation policy that never silently rewrites a pending recipient as acknowledged; add process-death, clock-skew, offline-peer and two-or-more physical-device acceptance. Do not mark the entire revocation delivery complete while any required recipient remains pending.

### MSG-01 — false group delivery confirmation / replay

**Threat:** a generic v6 ACK or a single recipient's receipt could be misinterpreted as all-member delivery; a forged, replayed, pre-snapshot or conflicting receipt could advance progress.

**Current mitigation:** generic ACK storage/validation guard, signed immutable snapshot and per-member receipt records, key binding, monotonic state and timestamp ordering. The service now wires signed, roster-bound capability statements over the authenticated ephemeral overlay. Experimental v7 packet/receipt sending is opt-in per device and gated on fresh profiles for all snapshotted ACTIVE recipients plus a complete conflict-free local membership projection. The normal composer remains v6 unless the user enables the experimental v7 mode.

**Required treatment:** approve the v7 wire design; independently audit the shared-key model or replace it with per-device session/group keys and ratchets; complete cross-language vectors, durable receipt/replay tests, all-recipient terminal state, truthful UI and 2–3+ device interoperability. The current experimental path is not a production E2E guarantee. A `READ` receipt is a device assertion, not proof a human read it.

### DATA-01 — group-visible content mistaken for private sharing

**Threat:** content-addressed IDs, obscured catalogues or group namespaces do not provide private recipient authorization. A member can request or copy group-visible files; remote revocation cannot erase downloaded copies.

**Required treatment:** private ACL evaluated at discovery/request/manifest/chunk/export boundaries; per-recipient encrypted file keys; consent and retention; durable per-peer revocation ACKs; explicit UI text that downloaded copies cannot be remotely erased. Test malicious requester and offline peer recovery.

### NOTIF-01 — private content and metadata exposed by system notifications

**Threat:** Android may display foreground-service notification text outside the app UI, including on the lock screen, notification shade, connected devices or in notification history. Sending decrypted chat text, sender IDs, private filenames, recipient IDs or private-transfer errors through a general status-event path can disclose private group activity even when the in-app message store is encrypted.

**Current mitigation:** v6 and v7 inbound group messages use a distinct private-message callback and render only a generic encrypted-message notification. Private-file grant/request/revocation and transfer events are marked private and render a separate generic activity notification. Private directed sends can suppress destination-bearing router diagnostics while the service retains a generic in-app status. The versioned catalogue-revocation path captures prior visibility before removal so private content IDs are not surfaced. The full relevant event remains in the active app UI where required. Tests assert message text, sender ID, filename and recipient ID are absent from notification text, while ordinary connectivity events remain readable; a private re-publication regression preserves the existing owner/revision/visibility.

**Required treatment:** validate actual lock-screen, notification-history, wearable/companion-device and OEM behavior on physical Android devices; review whether users need a notification privacy preference; ensure future event producers classify sensitive data before using the general notification channel. Source-level redaction does not prove that stale notifications from earlier application versions have been removed from OS history.

### DATA-02 — sensitive metadata stored in plaintext

**Threat:** extraction of SQLite membership/delivery rows or `catalog.json` can disclose node identities, group IDs, member rosters, file metadata and delivery patterns even when message payloads are encrypted.

**Required treatment:** Keystore-backed at-rest encryption with key invalidation and recovery/backup policy; metadata minimization; secure deletion limitations documented; corruption and device migration tests. Do not silently erase user data when a key is lost.

### NET-01/03/04 — route, address and VPN availability/integrity

**Threat:** duplicate/hash-colliding overlay addresses, malicious route claims, relay loops, radio churn, packet floods, VPN permission revocation or OEM background restrictions can cause interception, service failure or resource exhaustion.

**Required treatment:** authenticated collision-aware address lease/authority, route expiry and loop prevention, sender-flood limits, VPN lifecycle tests across Android APIs/OEMs, device performance/battery/packet-loss measurements. Memory-only packet retry is not durable delivery.

### UX/bridge — capability and permission confusion

**Threat:** labels such as Internet, delivered, private, wallet balance, voucher or escrow may imply guarantees the code does not provide; an embedded bridge may expose privileged functionality to unintended web content.

**Required treatment:** control-by-control action/permission/error/loading/accessibility audit, accurate disclosure, narrow bridge method allowlist and origin validation, first-run tests with a new user.

### PAY-01 — financial correctness and custody

**Threat:** local vouchers or Devnet transfers may be mistaken for spendable value or escrow; unreviewed contract code, admin keys or wrong token/program ID could cause loss.

**Required treatment:** no-mainnet-by-default guard, explicit cluster/mint/program/admin confirmation, idempotent wallet reconciliation, exact deployed binary/program ownership verification, independent audit and legal review. No real-money release before those gates.

### QA/REL — supply-chain and release integrity

**Threat:** unpinned dependencies, absent lockfiles/caches, ad hoc wrapper binaries, leaked signing material or unreproducible releases can compromise source integrity or make fixes unverifiable.

**Required treatment:** authentic Gradle/npm/Cargo locks and caches, SHA-pinned CI actions with least privilege, exact-head builds/tests, owner-managed production signing keys outside Git, signed release artifact verification and release review.

## 8. Required security invariants

1. No generic v6 ACK retires a broadcast or group snapshot.
2. No group-delivery success is inferred from a single ACK, timeout or transport queue acceptance.
3. No `DELIVERED` receipt is sent before durable message commit and replay-marker commit.
4. Every receipt is bound to the exact message ID, group ID, snapshot digest and expected recipient public key.
5. A changed identity key, incomplete/conflicted roster or unknown/expired capability blocks reliable group delivery.
6. A v7 parse failure never falls back to v6; a v6-only peer never silently downgrades a reliable v7 group send.
7. Every local file/catalogue/revocation query is scoped to the currently unlocked group; raw group IDs are never used as filesystem path components.
8. File access is authorized at every transfer stage; content hash validation is not authorization.
9. Local-only voucher/Devnet/escrow prototypes never imply production or real-money settlement.
10. No build, test, hardware or audit gate is marked complete without recorded evidence from that exact source revision.

## 9. Release blockers and evidence owner

| Gate | Required evidence | Status in this offline archive |
|---|---|---|
| QA-01 reproducible builds | Authentic Gradle wrapper/distribution, Android SDK 37/Build Tools, npm lock/cache, Cargo lock/cache; successful offline builds | Blocked: 8 missing items, 2 notices in prerequisite report |
| SEC-01 protocol/trust model | Approved threat model, audited protocol choice, onboarding/revocation/recovery, ratchets/key rotation | Draft only; implementation/review open |
| MSG-01 v7 | Approved wire contract, independently reviewed crypto/session keys, cross-language tests, 2–3+ device interoperability and release approval | Experimental opt-in source path wired; shared-key crypto and device evidence gates remain open |
| DATA-01 private storage | ACL, E2E file keys, at-rest protection, per-peer revocation ACK | Partial; acceptance open |
| NET/HW | Android instrumentation and 2–3+ physical device logs/metrics | Not run |
| PAY-01 | Exact program/admin/mint, Devnet validation, external contract/legal review | Not complete |
| REL-01 | Release signing, AAB, privacy/store/licensing/support review | Not complete |

**Owner decisions required before production:** choose the security/session protocol; approve membership/identity authority; decide file privacy/retention semantics; select license and release scope; provide a production signing process; approve any mainnet/real-money scope. These decisions cannot be inferred from code and must not be made silently by implementation.

## 10. Review checklist for future changes

- Identify the assets and trust boundary affected by each code change.
- State attacker control and failure modes; include offline/partition/replay behavior.
- Add positive and negative tests with forged identity, wrong group, stale key, corrupted database and persistence failure.
- Prove that transport acceptance is not mistaken for durable delivery.
- Record what was actually executed and on which Android API/device/build.
- Update this threat model and the acceptance matrix when a design choice or capability changes.
- Keep independent crypto/contract review and physical validation as separate release gates.
