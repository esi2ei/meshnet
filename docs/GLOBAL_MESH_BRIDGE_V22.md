# Global Mesh E2EE bridge — v22 source design

**Status:** experimental Android source integration; not release-approved  
**Date:** 2026-11-29  
**Scope:** same-group application-layer relay across Internet-connected MeshNet devices

## Goal and precise boundary

The bridge connects separated local MeshNet radio islands when at least one opted-in device in each relevant location has an Internet uplink to the configured MeshNet HTTPS control plane. It reuses the existing Olm/Megolm encrypted event stream. It does not create an ocean-crossing BLE/Wi-Fi link, a new public relay listener, an arbitrary IP/UDP VPN, a general NAT gateway, or satellite modem integration.

A phone that already has satellite Internet exposed as its normal Android network may use that uplink for HTTPS like any other network. MeshNet does not discover, configure, control or integrate with satellite constellations or modem-specific APIs.

## Five infrastructure areas reviewed

| Area | v22 source result | Boundary / remaining acceptance |
|---|---|---|
| Multi-hop routing | Existing local BLE/GATT, Wi-Fi Direct and Wi-Fi Aware routing retained. Signed route advertisements bind route origin to device identity and ACTIVE membership. `GLOBAL/<deviceId>` adds a virtual E2EE next hop. | No full global link-state protocol; route leases do not prove current reachability. Physical multi-device tests remain open. |
| Store-and-forward | Existing local durable mesh outbox retained. New SQLite global bridge spool and replay cache survive process restart. | Bounded best-effort delivery, not guaranteed delivery. Device storage limits and seven-day bridge expiry apply. |
| Global routing | Signed route advertisements are carried through the E2EE group event stream and accepted only after signature, identity, roster, replay and expiry checks. | Same ACTIVE E2EE group only; server coordinates ciphertext event distribution. No decentralized consensus or arbitrary routing across unrelated groups. |
| Network bridge | Explicitly opted-in Android service wraps durable MESSAGE/ACK frames or signed ROUTE advertisements in Olm direct or Megolm group messages. | Uses the existing HTTPS control plane; not a generic IP packet bridge or a substitute for the restricted web-egress gateway. |
| End-to-end encryption | Existing v21 vodozemac Olm/Megolm source path is reused; no plaintext fallback is added. | Native Rust/JNI, Android runtime, multi-phone interoperability and independent cryptographic review remain unverified. |

## Event and routing flow

1. A local `MeshRouter` produces/receives a durable `MeshFrame` (`MESSAGE` or `ACK`). Ephemeral/media frames are rejected by the bridge codec.
2. An opted-in service creates a versioned `MESH_GLOBAL_BRIDGE_V1` envelope binding the payload to the local group ID, publisher device ID and creation time. SHA-256 detects payload alteration; the inner Mesh frame retains its existing authentication/encryption checks.
3. The bounded SQLite queue stores the envelope. The E2EE coordinator then persists Olm direct ciphertext or Megolm group ciphertext and ratchet state before the local bridge row is retired.
4. The configured HTTPS control plane distributes opaque ciphertext events. Each receiving device decrypts them through its Olm/Megolm state.
5. The service checks that the authenticated event sender is still ACTIVE, validates the envelope's group and publisher binding, checks payload integrity/age/type, marks the frame ID in the persistent seen cache, and calls the existing router with ingress `GLOBAL/<senderDeviceId>`.
6. A local destination can consume the frame; a remote destination can use the virtual global next hop when a signed route is available. The remote bridge next hop is sent by Olm directly to that device. Group broadcasts use Megolm.
7. Signed route advertisements travel as `ROUTE` envelopes. On receipt, the service binds the signer to the ACTIVE roster's enrolled device identity, verifies the signature and sequence/lease through the existing authenticated route-control state, and records the immediate `GLOBAL/<senderDeviceId>` ingress as a next hop.

## Controls and resource limits

- Bridge is off by default and requires explicit per-device opt-in while the mesh service is running, group E2EE is enabled and an HTTPS control-plane URL is configured.
- `ready` additionally requires E2EE state `ENABLED` and an initialized router. Every device that should relay must opt in separately.
- FRAME envelopes accept only `MeshFrame.KIND_MESSAGE` and `MeshFrame.KIND_ACK`; ROUTE envelopes accept only the existing signed route-advertisement format.
- Maximum inner payload: 16 KiB. Maximum serialized envelope: 32 KiB.
- SQLite migration: database version 13 to 14. Per group: at most 256 queued bridge rows and 2 MiB aggregate payload. Frame/route rows are persisted with expiry; route advertisements expire at their signed short lease (five minutes), and durable frame envelopes are bounded to seven days.
- Persistent replay cache: at most 8,192 frame IDs per database, expired entries are pruned and entries are retained for up to 30 days.
- Retry delay starts at five seconds and doubles with a five-minute cap. The local bridge row is retired after the E2EE coordinator durably accepts the encrypted event; the coordinator's own encrypted FIFO then owns ciphertext retry and ratchet ordering. The local seven-day spool expiry does not cancel or purge an item already accepted by that separate E2EE FIFO. Receiver-side envelope age and signed-route lease checks still apply when the event is eventually decrypted.
- Group E2EE events reach all active group devices. A device that is not opted into the bridge consumes a recognized bridge envelope without dispatching it to the local mesh or showing its base64 wrapper in the user inbox.
- Disabling E2EE pauses bridge sends; no fallback to legacy/plaintext transport is permitted.

## UI and operations

The Group/E2EE section exposes the Global mesh bridge switch, state (`OFF`, `WAITING`, `READY`), pending count and explanatory status. Status is local to the device; it is not proof that another device, the control plane or a remote route is reachable.

Each participant must have: a current ACTIVE membership, the same group ID, E2EE enabled and ready, the bridge explicitly opted in, a configured reachable HTTPS control plane and a functioning Internet uplink. Server-side capacity/rate limiting and retention policy must be validated before public deployment.

## Validation added in v22

- Codec tests: group/publisher binding, durable-frame allowlist, digest tampering, signed route signature/origin binding, payload age/size, and expiry of the signed route lease.
- Queue tests: persistence, first-writer-wins idempotence, conflicting IDs, attempt tracking, completion, replay deduplication and expiry/size rejection.
- Route test: a `GLOBAL/<deviceId>` ingress can become an authenticated virtual next hop.
- Source integration checker: verifies schema migration, opt-in/readiness gates, Olm/Megolm-only send path, receive validation, dedup-before-router ordering, opt-out consumption, UI wiring and expired-route rejection.

The local source checker does not execute Android instrumentation. The current environment has no Android SDK/Gradle wrapper, and this work has not been tested on two or more physical devices or across independent regions. Native vodozemac/JNI, Android Keystore behavior, route churn, queue pressure, real control-plane capacity, regional/intercontinental delivery and independent security review remain release gates.
