# MeshNet offline validation report v20

**Date:** 2026-11-29  
**Source:** `meshnet-roadmap-implementation-v19.zip`, modified in `/mnt/data/meshnet_v19_work`  
**Execution mode:** local/offline source verification. No service containers were started and no external network, wallet or device was used.

## Passed checks

| Check | Result | Details |
|---|---|---|
| `./infra/scripts/validate-offline.sh` | PASS | Full offline validation entrypoint completed with exit code 0 |
| Python infra tests | PASS | 4 tests: signed API end-to-end including one-use invite replay/expiry; gateway token authentication and expiry; DNS/private-IP rejection; Anchor event/status/mint decode |
| Python syntax compilation | PASS | Control plane, database adapter, gateway, settlement indexer and invite issuer |
| Bash syntax | PASS | All `infra/scripts/*.sh` and `infra/solana/*.sh` |
| Live feature wiring | PASS | 85 source assertions across 11 files |
| Private file integration | PASS | 38 source-level authorization/wiring assertions |
| Roadmap SQL logic | PASS | Group-scoped delivery progress, receipt counters, expiry, retention and cancellation invariants |
| Roadmap workspace | PASS | 231 registered work products; 151/151 original role slots populated; 232 non-empty workspace files; inner ZIP matches expanded workspace |
| Source bundle checks | PASS | Required source paths, source invariants, JSON/XML validity and explicit Android build boundary |
| Compose YAML structure | PASS | YAML parse; six services; pinned image tags; PostgreSQL 18 volume target verified |
| Shell/issuer script checks | PASS | `bash -n` and Python `py_compile` |

The four Python test cases completed in approximately 0.7 seconds in this environment. The aggregate validator also completed with exit code 0. Source verifiers explicitly state that they are not Android/compiler/device test substitutes.

## Not run / not established

- Docker Engine and Compose are not installed: no PostgreSQL instance, Caddy edge, Coturn, gateway or settlement indexer container was launched. Compose was parsed as YAML and structurally checked only; no Docker Compose config/build result is claimed.
- Gradle, Android Gradle wrapper scripts/JAR and Android SDK are unavailable: no APK build, Kotlin Android compilation, instrumentation test or device install was performed.
- Cargo/rustc/Anchor are unavailable: no Solana contract compilation, Anchor tests, Devnet deployment, PDA initialization or wallet transaction was performed.
- No real DNS domain, production certificates, public firewall/NAT, TURN reachability, gateway internet egress, video call or load/penetration test was available.
- No production payment processor, canonical production mint/authority, smart-contract audit, financial/legal review or mainnet deployment was performed.
- No full Signal Protocol/Double Ratchet session adapter is included or tested. The AGPLv3 libsignal Android dependency remains opt-in and disabled by default pending a licence decision and key/session adapter.

## Important runtime boundaries

- Video is one-to-one peer-to-peer WebRTC with TURN relay support, not an SFU or multiparty conference service.
- Internet gateway is metered HTTP CONNECT on TCP 80/443, not arbitrary IP/UDP TUN routing or a complete replacement for the MeshNet VPN.
- Governance is server-coordinated immutable voting over a frozen voter snapshot; it is not decentralized consensus or threshold arbitration.
- Escrow indexer watches finalized events from a separately built/deployed Devnet program; the source bundle does not itself deploy the program or move funds.
- Ciphertext relay and prekey endpoints do not alone guarantee per-device E2E or forward secrecy.

## Reproduction

Install the Python dependencies and run:

```sh
python3 -m pip install -r infra/control-plane/requirements.txt PyYAML==6.0.3
./infra/scripts/validate-offline.sh
```

To deploy only after provisioning host prerequisites and reviewing the environment, follow `infra/README.md` and `docs/INFRASTRUCTURE_DEPLOYMENT_V20.md`. Never place real `.env`, private TLS keys, wallet keypairs or DB backups in the source ZIP.
