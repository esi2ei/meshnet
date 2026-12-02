# MeshNet offline mesh network: capabilities and completion gates

## What "offline" means in the current build

MeshNet is an offline-first, device-to-device application. Its Android data plane can use BLE/GATT, Wi-Fi Direct, Wi-Fi Aware and Wi-Fi LAN/hotspot transport to carry MeshNet frames between nearby devices. The LAN path also covers Ethernet or USB-tethered local networks when Android exposes local service discovery. The router supports bounded multi-hop forwarding, destination-aware delivery, receipts and a durable message outbox. The application also has local file and voice features.

MeshNet now includes an **opt-in local IPv4 intranet** in addition to its application-frame transports. The Android app uses VpnService/TUN, deterministic per-device addresses in 100.64.0.0/10, bounded IPv4 fragmentation/reassembly over signed ephemeral MeshNet frames, a local DNS resolver for node-fingerprint mesh names, and a small HTTP portal that exposes only files explicitly published to the offline library.

This is still **not public Internet access**. The VPN captures only 100.64.0.0/10; ordinary Internet traffic is not redirected through the mesh. When no node has an upstream connection, public Internet hosts remain unreachable. Gateway election, NAT/uplink sharing, IPv6, and a general-purpose service directory remain out of scope.


### Hotspot and ordinary local-network connections

The Android service now starts a Wi-Fi LAN transport alongside the existing radio transports. It advertises a bounded TCP listener using Android Network Service Discovery (DNS-SD/mDNS), discovers other MeshNet devices on the same local network, and sends the same authenticated MeshNet frames through the existing router.

- From the Network screen, a user can explicitly start an Android-managed **local-only hotspot** using `WifiManager.startLocalOnlyHotspot`; Android returns the SSID and credentials to a foreground dialog, and MeshNet releases its reservation when the user stops it or leaves the mesh.
- This app-managed local-only hotspot has **no Internet uplink**. It is intended only to connect nearby devices for MeshNet traffic. The user can instead enable the ordinary portable hotspot in Android Settings when Internet tethering is also desired.
- Other phones join either hotspot, and MeshNet's NSD/TCP transport attempts local discovery automatically. The same LAN path can operate on a shared Wi-Fi access point and on Ethernet/USB-tethered LANs when Android exposes the interface to NSD/multicast.
- The LAN transport holds Android's Wi-Fi multicast lock while NSD discovery is active, then releases it on shutdown. This supports mDNS reception on older Android builds that do not manage multicast reception for foreground apps.
- The LAN admission filter accepts private IPv4/site-local and link-local addresses plus RFC 4193 IPv6 unique-local addresses (`fc00::/7`); public/global IPv6, loopback, any-local and multicast addresses remain rejected. This permits local TCP transport sockets only: MeshNet's VPN overlay and IP packet routing remain IPv4-only, so no IPv6 overlay, gateway or end-to-end IPv6 routing is claimed.
- The current Android target is API 36. Android 17 (API 37) requires `ACCESS_LOCAL_NETWORK` for apps targeting 37 or higher; that permission is intentionally not requested while MeshNet targets 36. Treat the target-SDK upgrade as a separate permission and UX migration, not a free build-number change.
- Hotspot startup remains an explicit user action. The app does not silently turn on carrier tethering or persist hotspot credentials; the local-only credentials are displayed only in the foreground dialog and are not written to notifications or logs. Android requires the declared Wi-Fi state and nearby-device permissions, and it may reject local-hotspot startup when an incompatible tethering mode is already active.
- Discovery TXT records are untrusted hints only. Peer authorization, message signatures and encryption remain enforced by the existing MeshNet frame/router path.
- A TCP connection is initially pending, not an active peer. The accepting endpoint first sends an unpredictable 128-bit TCP challenge. The initiator returns an identity-signed, encrypted ephemeral `~LANH1|nonce` frame targeted to the accepting node with the protocol-standard TTL and exact target; the accepting endpoint returns its own signed `~LANR1|nonce` response. Both exact nonce-bound frames must pass destination, signature, decryption, current group authorization and `MeshRouter.receive` checks before either socket enters the active peer registry. The protocol-standard TTL preserves the MeshFrame decoder invariant `ttl + hops.size == MAX_TTL + 1`; the exact destination makes it terminal, so the direct LAN handshake is not relayed to other mesh peers.
- LAN handshake admission requires an already-projected ACTIVE member whose enrolled public key matches the signed device identity. A device with no roster entry or an INCOMPLETE membership projection cannot become an active LAN peer; it must complete membership anti-entropy over an already-established supported transport first. Existing `~GM2|` membership anti-entropy controls remain restricted to the bootstrap path; application data is never accepted through that exception.
- Active and pending sockets share one eight-slot resource limit. The first-frame handshake times out after 10 seconds, and pending sockets are closed on mesh shutdown. Invalid, unsigned, replayed, misdirected or unauthorized first frames never become active peer links.
- Some hotspot implementations block client-to-client traffic or multicast discovery. In those cases NSD discovery can fail even though devices show the same Wi-Fi name; manual IP connection is not implemented yet.
- This is source-level transport integration, not physical-device acceptance. Android vendor, hotspot, AP-isolation, Ethernet/USB, battery and multi-hop tests are still required.


## Implemented foundation

- BLE/GATT, Android Wi-Fi Direct / Wi-Fi Aware, and NSD/TCP Wi-Fi LAN transports for shared Wi-Fi, phone hotspots and compatible wired LANs.
- Versioned, authenticated MeshNet frames with TTL and route metadata.
- Bounded reverse-route learning and peer-targeted delivery.
- Durable outbox and message receipts.
- File-transfer and voice paths exposed through the Android bridge.
- Live peer and observed-route telemetry in the local dashboard.
- An opt-in Android VPN/TUN data plane for the private 100.64.0.0/10 IPv4 overlay.
- Deterministic device addresses, signed ephemeral multi-hop packet delivery, and bounded IPv4 fragment reassembly.
- Mesh DNS for node-fingerprint .mesh names, with a reserved virtual DNS service address.
- A bounded HTTP portal bound to the local overlay IP; it serves only explicitly published content-addressed library files.

The above describes code paths, not a claim of production-grade security or multi-device interoperability. Physical-device tests across different Android vendors and radio combinations are still required.

## Blocking engineering gaps

### 1. Device identity and session security

The current AES-GCM design still derives one group key from a shared passphrase, so every group member can decrypt group traffic. Protocol v6 now adds a stable Android Keystore P-256 signing identity per installation: the public-key fingerprint is the node ID, and each origin signs the immutable payload digest and message identity. Relays preserve that origin signature while re-encrypting route metadata. This prevents a group member from forging another enrolled node's origin, but it does not provide explicit device approval/revocation, a ratchet, forward secrecy or protection from a compromised group key. Do not describe this as Signal-grade end-to-end encryption.

Before production messaging:
- add an explicit trust/onboarding model with QR/fingerprint verification and device approval;
- use a maintained, audited session protocol rather than custom cryptographic primitives;
- support device revocation, group-key rotation, ratcheting and forward secrecy;
- prove recovery, multi-device replacement and downgrade resistance with protocol tests;
- obtain an independent cryptographic review of the custom frame-signature integration.

### 2. Remaining IP-network and gateway work

The first local IPv4 overlay is implemented in the Android branch:
- users explicitly grant Android VPN permission before VpnService establishes the TUN;
- each device gets a deterministic 100.64.0.0/10 address derived from its signed node identity;
- IPv4 packets are fragmented into bounded, signed ephemeral frames, routed to the destination node, and reassembled before delivery to its TUN;
- the virtual DNS endpoint resolves node-fingerprint .mesh names using current mesh address announcements;
- the completion branch bounds neighbor address records with a three-minute TTL and refreshes announcements every 60 seconds while the overlay is active;
- non-mesh DNS lookups are forwarded through a protected UDP socket bound to the selected underlying Android Network; the response transaction ID and DNS response bit are validated, and with no uplink they return SERVFAIL;
- public application traffic is deliberately excluded from the VPN route and continues over the device's ordinary network.

This is a best-effort IPv4 overlay, not a fully validated Internet-like network. The completion branch adds bounded neighbor-address expiry and periodic announcements, but real multi-hop route convergence and relay-loss recovery remain unverified. DNS forwarding is a bounded UDP path; large DNS replies that require TCP fallback and private-DNS-over-TLS upstreams are not yet handled by the mesh resolver. Physical-device testing, congestion/back-pressure, loss/retry behavior, IPv6, and interoperability measurements remain outstanding. Gateway advertisement/election, explicit user-controlled uplink sharing, NAT/forwarding, metering and abuse controls are not implemented.

### 3. Offline content and services

The Android app now includes a first usable offline-library slice:
- users explicitly publish files into a private, content-addressed local library;
- SHA-256 IDs and metadata advertisements let nearby mesh members discover published files;
- a member can request an advertised item; the existing resumable chunk-transfer protocol carries the bytes;
- completed downloads are promoted into the library only after the requested content ID, size and SHA-256 digest match;
- local storage is capped at 100 MiB, each item at 10 MiB, local entries at 32, and remote advertisements expire after seven days;
- files are not shared automatically: publication is an explicit user action.

The HTTP portal now serves files already present in the local library through the overlay address and DNS name. It is intentionally read-only and does not expose arbitrary local files or a general service directory. Remaining content work includes signed service/provider metadata, conflict-aware synchronization, efficient unicast chunk delivery and physical multi-hop transfer validation.

### 4. Operational reliability

- Test at least three physical Android devices in a multi-hop topology, including relay loss and reconnection.
- Measure goodput, latency, radio duty cycle, battery drain and queue growth.
- Exercise malformed frames, slow peers, simultaneous connections, partial reads and route churn.
- Verify permissions, foreground-service lifecycle, background restrictions and OEM-specific Wi-Fi behavior.
- Run release signing, dependency/security review and an independent cryptographic audit before production distribution.

## Acceptance criteria for an offline intranet milestone

1. Three or more devices can discover and form a multi-hop network without a router or mobile-data connection.
2. A node can publish a local service/content object and another node can discover, verify, fetch and cache it across at least one relay.
3. Transfers resume after a relay disconnects and do not corrupt or duplicate the delivered object.
4. Routing, connection count, memory, queues and radio retries remain bounded under malicious or failing peers.
5. UI clearly separates local-only services from optional uplink/gateway services.
6. Instrumented physical-device evidence is recorded for the supported Android versions and chipsets.

## Validation status

The 0.1.0 debug trial APK was built by GitHub Actions, its debug signature was verified, and the Android API 36 emulator instrumentation suite plus Node 22/24 web checks passed. This validates the CI build/test environment only. No physical two-phone or three-phone BLE/Wi-Fi/IP-overlay test has been recorded yet, and no independent cryptographic or smart-contract audit has been completed.

See the organized task list and evidence checklist in docs/DEVELOPMENT_ROADMAP.md.

## Current release boundary

Until the gaps above are implemented and validated, MeshNet should be presented as an offline-first mesh messaging and local file/voice transport prototype, not as a replacement for public Internet, a production secure messenger, or a settled offline payment network.
