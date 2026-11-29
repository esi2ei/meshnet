# MeshNet — consolidated infrastructure and roadmap audit v20

**Date:** 2026-11-29  
**Input:** `meshnet-roadmap-implementation-v19.zip`  
**Scope:** offline source integration, deployment scaffolding, local automated validation. No remote GitHub/GitLab operations, container deployment, chain deployment or physical-device validation were performed.

## Executive result

v20 adds a deployable (but not yet deployed) online infrastructure layer to the existing offline-first MeshNet source. It includes a signed device control plane, PostgreSQL persistence, one-time enrollment invitations, HTTPS/WSS edge routing, TURN-backed one-to-one WebRTC, restricted metered web egress, and a Devnet-only finalized escrow event indexer. Versioned remote message mutations and immutable server-coordinated votes are exposed through the service API.

This is an infrastructure source milestone, **not a production release or proof that every product roadmap acceptance item is complete**. The local validation suite passes. Docker, Gradle/Android SDK and Rust/Anchor toolchains are absent, so containers, APKs, contracts and real network/chain behavior have not been executed here.

## Source and roadmap integrity

- Original roadmap role slots populated: **151/151**.
- Registered work-product rows: **231**.
- Non-empty files in `roadmap-scaffold/`: **232** (including its register).
- Inner `roadmap-scaffold.zip` regenerated from the expanded workstream tree and checked by `tools/verify_roadmap_workspace.py`.
- The current v20 source bundle includes the nested roadmap archive and the expanded tree.

## Infrastructure components and boundaries

| Area | v20 source/infrastructure | Acceptance boundary |
|---|---|---|
| Device enrollment and identity | P-256 signed API; key-to-device binding; operator-issued short-lived, single-use invite; only SHA-256 invite digest stored; Android adapter reuses the installed Keystore identity | Real operator secrets, HTTPS certificates, actual Postgres/Docker runtime, rate-limit/abuse review and device enrollment tests remain operator work |
| Control plane and persistence | Python service; SQLite test adapter; PostgreSQL schema and Compose service; groups, members, signed prekeys, one-time prekeys, ciphertext relay, audit events | Postgres container startup, migration/restore drills, load and failover tests not run |
| Messages | Versioned ciphertext create/edit/delete API; author/moderator checks; expected-revision conflict protection; append-only mutation events and expiry tombstones | Full Android chat UI synchronization, multi-device offline convergence and end-to-end message history validation remain open |
| Group governance | Frozen eligible-voter snapshot, one immutable vote per device, server-side quorum/tie handling and audit trail; signed client journal is group-scoped | This is server-coordinated polling, not decentralized consensus, threshold signatures or independently replicated arbitration |
| WebRTC | Android one-to-one offer/answer/ICE client; signed WSS signaling; active membership rechecked for each client WebSocket frame; coturn HMAC REST credentials and bounded relay ports | No SFU/group video, production media load tests or physical-device/NAT traversal evidence |
| Internet access | Restricted CONNECT gateway; only TCP 80/443; public DNS/IP validation and IP pinning; single-use signed session tokens; reserved-byte quota and cumulative usage reports; loopback host bind by default | It is metered web egress, **not** a full TUN/IP/UDP VPN or general NAT transit. Public exposure needs TLS, firewall, abuse policy and operator opt-in |
| File privacy | Existing owner grant/recipient approval/READ-DOWNLOAD enforcement, private catalogue and revocation boundaries retained | No cryptographic revocation of already downloaded copies; offline revocation delivery is not guaranteed |
| Wallet and escrow | Existing local budget controls retained; Anchor escrow event includes actual mint; Devnet-only build/deploy scripts; finalized transaction indexer validates program, mint, successful invocation, status and amount; idempotent ingestion | No contract build/deploy/PDA setup or independent audit; no production wallet/processor, on-chain monitoring guarantee, legal/financial sign-off or mainnet support |
| VPN / routing | Existing authenticated route verification and bounded encrypted retry store retained | Physical interoperability, operating-system VPN behavior and process-death tests not run |
| E2E encryption | Ciphertext relay and prekey endpoints exist; optional Signal Android dependency is guarded by explicit Gradle flags | A complete per-device Signal/Double Ratchet session adapter, key storage/rotation/recovery, forward secrecy and independent cryptographic review are **not implemented**. Signal Android dependency is AGPLv3 and is disabled by default pending a licence decision |

## Security corrections made in v20

1. Device enrollment no longer treats the operator master secret as an app credential. An operator issues a random expiring invite; the service stores only the token hash and atomically consumes it once. Reuse and expiry are rejected.
2. PostgreSQL transaction row locks cover invite consumption, one-time prekey consumption, quota reservation, gateway token claim and usage sequence updates.
3. Android client canonical request digest conversion is byte-for-byte compatible with the Python API's unsigned SHA-256 hex representation.
4. WebSocket signaling rechecks current group membership on each client frame, rather than only trusting the initial handshake.
5. Gateway usage state remains `IN_USE` across intermediate reports; exact final-report retries are idempotent and counters are monotonic.
6. Gateway DNS checks reject private/reserved/mixed responses and connect using a validated pinned address; host binding defaults to loopback.
7. Settlement indexing uses correct Anchor enum tags, verifies the mint emitted by the event against the configured mint, pages historical signatures, and retries transactions not yet returned by an RPC node.
8. PostgreSQL 18 volume mount uses `/var/lib/postgresql`, its versioned data root. Existing volumes must be inspected/backed up before changing image layout.
9. Container base images are pinned to explicit current patch tags; operators should additionally pin registry digests for the deployment architecture.
10. Production control-plane startup no longer requires TURN. Public video remains a separate optional profile that requires TURN TLS, certificate/key files and a routable external IP.
11. Secret files, real `.env`, database backups and wallet/deployment keys are excluded from the source archive.

## Product roadmap acceptance status

Infrastructure source additions do not automatically close product acceptance items. The previous recorded acceptance baseline remains historical unless a current end-to-end acceptance run is performed; this audit does not mark the roadmap's unresolved acceptance items complete. The 151 populated files describe implementation work products and do not by themselves prove deployed or accepted behavior.

## Environment boundaries

Available in this execution environment: Python 3.13.5, Java runtime, Node.js 22 and local source verification dependencies. Not available: Docker/Compose, Gradle, Android SDK, Cargo/rustc/Anchor, npm dependency installation/cache, emulator/physical devices, production TLS/domain, Solana deployment wallet or external payment credentials.

The resulting ZIP is deployable source plus operator instructions. It is not a deployed service, signed APK, audited contract or financial product.
