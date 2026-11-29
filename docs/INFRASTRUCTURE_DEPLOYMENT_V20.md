# MeshNet infrastructure completion — v20

## What is included in source

- Signed P-256 control plane and matching Android client for device enrollment, groups/membership, prekey relay, ciphertext messages and message mutations, governance proposals/votes, TURN credentials, gateway configuration/credentials and settlement status. Device enrollment now uses operator-issued, short-lived, single-use invites; only invite hashes are stored.
- PostgreSQL 18 persistence and schemas, Docker Compose, Caddy TLS/WebSocket edge, local bootstrap and environment preflight scripts.
- Coturn service profile with HMAC REST credentials and bounded relay ports.
- One-to-one WebRTC Android SDK/signaling path with camera/microphone capture, ICE/SDP exchange and TURN support.
- Restricted, metered CONNECT gateway with DNS/IP SSRF controls, short-lived one-use tokens, cumulative usage receipts, TLS-capable listener and loopback-only default bind.
- Solana escrow build/deploy-to-Devnet scripts and finalized-event indexer. Settlement event now includes the actual token mint; indexer validates status enum correctly, mint/program, transaction success and paginates RPC history.
- One-time invite issuer `infra/scripts/create-enrollment-token.py`, PostgreSQL dump/restore scripts, and offline validation entrypoint at `infra/scripts/validate-offline.sh`.

## Corrections applied during v20

1. PostgreSQL 18 volume mount corrected from the pre-18 `/var/lib/postgresql/data` mount to `/var/lib/postgresql`, preserving the new image's expected data directory layout.
2. Device enrollment now uses expiring one-time invitation tokens; the operator master secret is never required by the Android app, token rows contain only SHA-256 digests, and Postgres row locks make consumption atomic.
3. Android request SHA-256 hex serialization explicitly treats digest bytes as unsigned, matching the Python API verifier; the foreground service exposes a factory that reuses the install's existing Keystore identity.
4. Gateway usage state and final-report retry semantics preserve monotonic counters and idempotently accept the exact last final report.
5. PostgreSQL row locking protects one-time prekey consumption, invitation consumption, quota reservation, gateway claim and metering updates.
6. WebSocket signaling checks current group membership for every client message, so a revoked device cannot continue to use an already-open socket.
7. Settlement indexer decodes Anchor enum variants correctly, checks the Mint emitted by the escrow program, paginates up to 20,000 signatures per poll cycle and retries finalized signatures whose RPC transaction is not yet available.
8. SQLite initialization explicitly closes its connection; the prior ResourceWarning was eliminated.
9. Canonical roadmap escrow source and the inner `roadmap-scaffold.zip` were resynchronized; the 151-slot baseline and the full registered workspace validate.

## Validation executed

- `infra/tests`: integration/unit suite passed, including signed API end-to-end, expiring single-use enrollment (including replay/expiry denial), gateway token/DNS constraints and Anchor event/mint decoding.
- Python compilation: control plane, DB adapter, CONNECT gateway and settlement indexer passed.
- Live feature wiring: 85 source assertions passed.
- Private-file integration: 38 checks passed.
- Roadmap SQL decision/progress model passed.
- Roadmap workspace: 231 registered rows, 232 non-empty files, all 151 original zero-byte slots populated; inner ZIP content byte-for-byte matches expanded workspace.
- Source-bundle structural/text checks passed.
- Compose YAML parsed; all six services present; PostgreSQL 18 volume path checked.
- Bash scripts passed `bash -n`; invite issuer passed Python compile.

## Not executed / deployment prerequisites

Docker Engine/Compose, Gradle wrapper and Android SDK, Rust/Cargo/Anchor toolchain and actual device/network/chain credentials are absent from this working environment. Therefore the following were **not** claimed as passed: running the Compose stack, building/installing APK, physical-device video/voice/TURN tests, Anchor build/test/deployment, Devnet payment settlement, production DNS/TLS/firewall setup or load/security tests.

The CONNECT gateway is metered TCP 80/443 web egress, not a full IP/UDP VPN gateway. Video support is one-to-one WebRTC, not an SFU/multi-party service. Solana service is read-only indexing after a separately audited and deployed escrow program. Prekey/ciphertext relay does not constitute full Signal Double Ratchet/per-device forward-secret E2E; Signal libsignal remains optional pending AGPLv3 licence decision and reviewed key/session adapter. Governance votes are immutable server-coordinated polls, not decentralized consensus or threshold arbitration.

## Operator acceptance checklist

- [ ] Review all secrets, hostname, certificates, firewall and backup policy.
- [ ] Start local containers and verify database/control-plane/Caddy health.
- [ ] Build Android app and run instrumentation tests on at least two physical devices.
- [ ] Validate TURN allocation from both NAT and non-NAT networks; test call lifecycle and permission denial.
- [ ] Load-test gateway quotas, DNS rebinding attempts, abusive clients and metering reconciliation.
- [ ] Audit/build/test escrow, verify program ID/upgrade authority and canonical cluster mint, initialize config PDA, and run Devnet wallet settlement/refund tests.
- [ ] Decide project licence compatibility before enabling libsignal; complete key storage, identity verification, session reset and recovery review.
- [ ] Perform external penetration test and production restore drill.


## Production service split

The production Caddy/control-plane stack can be launched without TURN. Video is an optional profile: when the configured domain is public, `infra/scripts/start-video.sh` requires TLS enabled, non-empty certificate/key files and a configured routable TURN external IP. This prevents the messaging API from being coupled to video infrastructure while refusing an insecure public TURN setup.

The PostgreSQL 18 named volume is mounted at `/var/lib/postgresql` per the [official image's PostgreSQL 18+ data directory guidance](https://hub.docker.com/_/postgres). Inspect/backup old volumes before moving between previous Compose snapshots.
