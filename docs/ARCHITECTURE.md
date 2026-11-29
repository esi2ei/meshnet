# MeshNet architecture and repository map

## System boundaries

MeshNet is an Android-first, offline-first peer-to-peer prototype. The browser dashboard is a local control surface; it is not a network service and does not simulate radio state.

```text
React/Vite dashboard (src/)
        |
        | local JavaScript bridge
        v
MainActivity + WebViewAssetLoader
        |
        | bound foreground-service API
        v
MeshForegroundService
  |-- MeshPeerRegistry       live, established transport connections
  |-- MeshRouteRegistry      authenticated observations + bounded reverse next hops
  |-- MeshBleTransport       BLE/GATT
  |-- MeshWifiDirectTransport user-started Wi-Fi Direct
  |-- MeshWifiAwareTransport optional Wi-Fi Aware
  |-- MeshRouter              encrypted frames, relay and receipts
  |-- MeshQueueStore          durable outbox, replay protection and bounded global spool
  |-- MeshGlobalBridge        E2EE envelope codec for frames and signed route ads
  |-- MeshE2eeCoordinator     Olm direct / Megolm group relay through HTTPS events
  |-- MeshFileTransfer        bounded resumable file transfer
  |-- MeshLiveVoiceCall       opt-in ephemeral group audio
  |-- wallet stores/transfers local-unit journal and optional Devnet MWA
        |
        v
Android platform APIs, SQLite, Keystore and local radio sockets
        |
        +---- explicit E2EE global overlay (HTTPS control-plane events) ---->
              other ACTIVE, opted-in devices in the same E2EE group
```

The APK serves Vite output from its own assets through AndroidX WebViewAssetLoader. The dashboard must not require a hosted web page, remote source endpoint, CDN font, avatar service, or cloud messaging backend for local mesh operation.

## Repository layout

| Path | Responsibility |
|---|---|
| `src/App.tsx` | Dashboard composition and native runtime polling |
| `src/components/PhoneWorkspace.tsx` | User-facing native service controls |
| `src/components/MeshSimulator.tsx` | Direct radio links and observed multi-hop frame routes |
| `src/components/SystemInfo.tsx` | Native service and transport event history |
| `mobile/app/src/main/java/com/meshnet/app/` | Android activity, foreground service, transports, protocol and storage |
| `mobile/app/src/androidTest/` | Android instrumentation and storage/protocol tests |
| `mobile/app/src/main/AndroidManifest.xml` | Android permissions, components and foreground-service declarations |
| `mobile/app/build.gradle.kts` | Android build, dashboard bundling and release-signing gate |
| `solana/programs/meshnet-escrow/` | Anchor escrow program source; not production-deployed or Android-integrated |
| `test/fixtures/` | Legacy, explicitly non-production simulation fixtures |
| `docs/` | Architecture and maintenance documentation |
| `.github/workflows/` | Pull-request CI plus opt-in full-suite/manual artifact workflow |

## Live peer lifecycle

A peer is inserted into `MeshPeerRegistry` only after a transport establishes its data socket or GATT connection callback fires. Discovery results, Wi-Fi P2P scan results, Aware service advertisements, and log text do not count as connected peers.

The peer registry key combines transport and remote address so the same IP/address observed on two transports remains distinct. Disconnect callbacks remove only the matching transport peer. Stopping the mesh clears the registry.

The router reports a route observation only after a frame is decoded and authenticated, and only when the current node is not already in the frame's hop history. The observed path is the group-key-authenticated hop list plus this receiving node. `MeshRouteRegistry` validates node IDs and loop-free paths, caps history at 64 paths, and expires observations after 30 minutes. It learns up to three reverse next-hop candidates per destination from the immediate ingress peer. In addition, `AuthenticatedRouteAdvertisementCodec` signs short-lived route leases with the enrolled device identity; the service binds the signer to the ACTIVE roster, rejects replay/loop/expired records and admits the immediate ingress as a transport-qualified next hop. The v22 global bridge carries those signed records through the existing E2EE event stream and represents a remote bridge as `GLOBAL/<deviceId>`. BLE, Wi-Fi Direct and Wi-Fi Aware still use peer-specific radio writes. Unknown destinations may use bounded local flooding; a route advertisement does not prove that a cached next hop is currently online. The dashboard renders observed radio paths separately from virtual global bridge hops. Candidate next hops are now scored using measured per-peer observations: BLE scan RSSI plus targeted-write acceptance/failure and local write-completion latency for transports that expose it. Scores are smoothed, bounded, and decay toward neutral after five minutes without fresh measurements; route cost combines hop distance and link score. This is a local transport-quality estimate, not end-to-end RTT, throughput, or proof of future reachability.

Current topology sources:
- BLE/GATT: the remote MeshNet service and writable characteristic must be discovered before the client-side peer is registered; server-side peers are registered on accepted GATT connections.
- Wi-Fi Direct: accepted/connected TCP data sockets after P2P group negotiation.
- Wi-Fi Aware: accepted/connected TCP data sockets after Aware network negotiation.

These are direct links to the remote socket endpoint. They are not proof of end-to-end reachability, route quality, or a stable device identity. A transport may reconnect with a different IP address.

## Client bundle boundary

The installed APK contains the production-built dashboard assets and its runtime UI code. It must not include raw repository source, native Android implementation files, instrumentation tests, build scripts, or internal documentation in the JavaScript bundle. Do not add repository-wide `import.meta.glob(..., { query: '?raw' })` imports or an in-app source browser. Source maps must remain disabled for packaged builds. Android instrumentation verifies that representative source-file markers and source-map assets are absent from the dashboard bundle.

The Git repository remains the canonical source distribution. Removing source files from the APK prevents the application from exposing the full checkout as a browsable in-app feature; it does not make client-side JavaScript or Android bytecode impossible to reverse engineer.

## Engineering rules

1. Keep platform I/O in native Android classes; React components should call only the narrow bridge exposed by `MainActivity`.
2. Keep peer membership event-driven. Never create a peer from a discovery result or parse arbitrary human-readable log strings to infer connection state.
3. Keep transport identity explicit. A connection on BLE, Wi-Fi Direct, and Wi-Fi Aware must not overwrite another transport's connection record. Physical route next hops are transport-qualified (`BLE/`, `P2P/`, `AWARE/`); `GLOBAL/` is a virtual E2EE control-plane destination handled only by `MeshGlobalBridge`, never by a radio socket.
4. Keep discovery separate from connection. Wi-Fi Direct remains user-controlled; Wi-Fi Aware remains optional and hardware-dependent.
5. Keep persistent data bounded and private. Queue, replay, transfer, and wallet stores must preserve their existing quotas and validation.
6. Keep experimental code clearly separated from production runtime. Simulation fixtures are not Android transports, cryptographic implementations, or acceptance tests.
7. Do not claim release readiness from static review. Builds, instrumentation, radio interoperability, security review, wallet behavior, and physical-device checks are separate validation gates.

## Known boundaries

- The direct graph shows established transport links; the separate route graph shows only authenticated paths that actually reached this node. Neither is a complete network map or a live route-quality calculation.
- Authenticated route control exists: signed route advertisements are device-identity-bound, ACTIVE-roster-checked, sequence/replay-gated and short-lived. The v22 global overlay transports them and durable MESSAGE/ACK frames over Olm/Megolm events. It is not a full link-state/consensus routing protocol, does not guarantee route reachability, and has not been validated across physical devices or continents.
- The legacy/default group AES-GCM path is not per-device E2EE. The v21 Olm/Megolm source path is experimental and remains unverified on Android/JNI devices; the global bridge is gated on that path and has no plaintext fallback.
- Offline local-unit vouchers are not money, a spendable ledger, or a settlement system.
- The Anchor escrow source is not deployed, audited, or integrated into the Android wallet flow.
- `GLOBAL/<deviceId>` is an application-level virtual hop through the configured HTTPS event service, not a physical cross-continent radio link, a generic IP/UDP tunnel or a public Internet gateway. A device using satellite Internet as its ordinary Android uplink may carry the HTTPS events, but MeshNet has no satellite modem/constellation integration.
- Global relay requires devices in the same ACTIVE E2EE group, explicit per-device bridge opt-in, a ready control plane, and persistent Internet connectivity. No global bandwidth, latency, throughput, availability or scale claim has been measured.
- Physical BLE/Wi-Fi, cross-region relay, file interruption, live-audio quality, and OEM background behavior require multi-device validation.

See [the Android guide](../mobile/README.md), [release test plan](../mobile/RELEASE_TEST_PLAN.md), and [security and escrow notes](../mobile/SECURITY_AND_ESCROW.md) before release work.
