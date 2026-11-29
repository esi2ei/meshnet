# MeshNet module integration decisions — v27

**Date:** 2026-11-30  
**Scope:** merged v27 source integration and exact-head CI reconciliation. PR #51 merged into `main`; focused validation results are recorded below.  
**Meaning of “connected”:** a source module is counted as connected only when the active Android/runtime composition calls it (or uses a production adapter that supersedes it). Presence in the Android source set, a test reference, or a documentation link alone does not count.

## Current integration graph

```text
MainActivity (explicit user action / Android consent)
  ├─ MeshForegroundService
  │   ├─ signed local membership + identity/key binding
  │   ├─ v6 legacy compatibility policy (best-effort only)
  │   ├─ MeshRouter (authenticated mesh frame and ephemeral overlay)
  │   │   ├─ route registry (authenticated, expiring, loop-free next hops)
  │   │   ├─ AndroidGroupDeliveryRuntime (opt-in v7 group delivery)
  │   │   │   ├─ encrypted group SQLite namespace / Keystore key
  │   │   │   ├─ immutable membership snapshot + durable outbox
  │   │   │   ├─ atomic inbound message + snapshot + replay commit
  │   │   │   ├─ durable signed receipt-dispatch outbox
  │   │   │   └─ signed policy command journal (advisory replication only)
  │   │   │       └─ GroupPolicyFeatureProjection → typed reports/endorsements/per-member reputation/advisory arbitration
  │   │   │           └─ native status JSON → PhoneWorkspace (no binding authority)
  │   │   ├─ private-file authorization / grant and revocation path
  │   │   └─ live voice signalling lifecycle
  │   ├─ dedicated signed control-plane executor (separate from E2EE ratchet queue)
  │   │   └─ MeshControlPlaneClient (P-256 signed HTTPS requests)
  │   │       ├─ server-recorded group proposals + immutable votes / frozen ACTIVE voter snapshot
  │   │       ├─ owner-authorized restricted CONNECT gateway quota + one-use short-lived session token
  │   │       └─ read-only finalized escrow event lookup (optional Solana indexer)
  │   └─ service foreground lifecycle policy
  ├─ MeshVpnService (explicit current Android VPN consent)
  │   ├─ ConnectivityManager network-generation tracker
  │   ├─ DNS policy tied to the currently validated physical Network
  │   └─ MeshIpPacketRouter
  │       ├─ MTU / packet-boundary policy
  │       ├─ fragment assembly TTL and duplicate-fragment policy
  │       ├─ encrypted retry queue
  │       ├─ authenticated address claims + fail-closed conflict resolver
  │       └─ logical packet meter → EncryptedOverlayTrafficLedger → native status/dashboard (diagnostic only)
  └─ native SOL Devnet transfer guard (no implicit Mainnet path)

MeshOneToOneVideoCall ──> VideoCallLifecycle (observational state only)
```

## v26 partial runtime connections (read-only/advisory where authority is absent)

| Module | New active relationship | Remaining boundary |
|---|---|---|
| `FEATURES/ISSUE-20-PublicGovernance/EligibilityAndQuotaPolicy.kt` | `GroupPolicyFeatureProjection` derives local tenure eligibility from current ACTIVE key-bound roster entries and stored JOIN events. | Local eligibility only; owner authority, quota-weight enforcement and cross-peer consensus remain disabled. |
| `FEATURES/ISSUE-21-Reputation/AbuseResistantScoring.kt` | Connected per subject through `scoreDetailed`; UI displays only independently verified evidence count and bounded score. | Evidence verifier defaults to deny. Without a trusted evidence provider, accepted evidence count and score remain zero. |
| `FEATURES/ISSUE-21-Reputation/EndorsementRecord.kt` | Typed endorsements are parsed from signed journal commands, validated and projected to the dashboard. | A device signature proves origin, not factual validity of the endorsement or evidence. |
| `FEATURES/ISSUE-21-Reputation/ReportsAppealsAndEvidence.kt` | Signed report/appeal digest references pass typed policy validation and appear as OPEN advisory reports. | Private evidence remains unreplicated; no trusted moderator roster or replicated case-state authority exists. |
| `FEATURES/ISSUE-23-InternetSharing/ByteAccurateMetering.kt` | Counts logical private-overlay payload bytes after durable queue acceptance or successful inbound TUN delivery. | Diagnostic only; no public gateway, consented relay session, receiver attestation or billable accounting. |
| `FEATURES/ISSUE-20-PublicGovernance/GroupPolicyFeatureProjection.kt` | New service-connected projection over authenticated signed journal and active local roster. | All projections are read-only; manager, owner, moderator, arbitration and finance authority flags remain false. |
| `FEATURES/ISSUE-23-InternetSharing/EncryptedOverlayTrafficLedger.kt` | New encrypted per-group/per-peer/day ledger using the active SQLite/Keystore blob persistence. | No claim for public-relay usage or financial-grade accounting. |

## Additional application-level control-plane connections (v26 continuation)

| Existing source/API | New app composition | Authority and completion boundary |
|---|---|---|
| `MeshControlPlaneClient.createProposal/listProposals/vote` + control-plane `/proposals` routes | Native service executor → `MainActivity` bridge → Group dashboard | P-256 signed requests; server freezes ACTIVE voter snapshot, prevents duplicate vote and returns only caller's `my_vote`. `APPROVED`/`REJECTED` is a stored vote outcome; no role or financial side effect is executed. |
| `MeshControlPlaneClient.configureInternetGateway/internetGatewayCredentials` + gateway routes | Group owner controls quota and requests one-use session credential in dashboard | Token held in memory and cleared after expiry/quota change. Proxy remains HTTP CONNECT over TCP 80/443 only; not connected to TUN/UDP and requires operator deployment. |
| `MeshControlPlaneClient.settlementStatus` + optional settlement indexer | Wallet dashboard query by order PDA | Read-only lookup of an event already ingested by the indexer; it does not create transactions, send funds or reconcile the offline wallet. |
| `MessageEditDeleteExpiry` + `MeshE2eeCoordinator.mutateGroupMessage` + signed control-plane mutation API | E2EE author controls in `PhoneWorkspace` → `MainActivity` bridge → `MeshForegroundService` → coordinator | Signed device-bound mutation, server-authoritative revision, author/expiry checks, Megolm re-encryption for edits and encrypted local history are connected. E2EE remains opt-in; an offline-pending create cannot be mutated until accepted by the server. |
| `ManagerSuspensionAndReplacement` + `/groups/{id}/managers` control-plane routes | Owner manager registry and Suspend/Replace controls in `PhoneWorkspace` → `MainActivity` → `MeshForegroundService` | P-256 owner signature, action/target/generation binding, ACTIVE membership check and server-side transactional compare-and-set are connected. A proposal vote never auto-applies manager changes; the owner explicitly initiates them. |

These app-side connections reuse existing service/API/UI paths. The message-mutation and owner manager-lifecycle policies are now correctly represented as live application paths in the register; no new scaffold main source is added.

## Remaining source modules and their real integration boundaries (v27)


Of the 27 modules previously marked source-only, **15 are now classified `SUPERSEDED_BY_ACTIVE_RUNTIME`** because the active Android SQLite/Keystore, receiver/router, or vodozemac path already owns the same responsibility. They must not be instantiated as parallel sources of truth. The other **12 remain `SOURCE_ADDED_NOT_PRODUCTION_WIRED`** because the required owner authority, infrastructure, settlement evidence, or legally valid consent is not available. A module is not made live by adding a no-op reference or an unrelated constructor call.

### Superseded by an active adapter or transaction boundary

| Module | Active relationship / reason not to instantiate a second implementation |
|---|---|
| `P0/CORE/PersistenceAdapters.kt` | Android uses the encrypted, group-scoped SQLite/Keystore blob adapter; a second file store would fork persistence authority. |
| `P1/DATA-01/storage/EncryptedMembershipDatabase.kt` | Membership state is already group-scoped in the active encrypted SQLite store. |
| `P1/DATA-01/storage/EncryptedReceiptDatabase.kt` | Receipt progress is already committed by the active SQLite receipt verifier/outbox. |
| `P1/DATA-01/storage/KeystoreBackedDatabaseKey.kt` | The active adapter already obtains its key from Android Keystore. |
| `P0/MSG-01/receiver/FileDurableReplayStore.kt` | The active receiver commits body, signed snapshot and replay marker atomically; a separate replay write would split that commit. |
| `P0/MSG-01/protocol/ReplayProtection.kt` | Same atomic inbound transaction; a pre-check outside that transaction is not an acceptable replacement. |
| `P0/MSG-01/receiver/FileReceiptStateStore.kt` | Receipt replay/equivocation and progress are stored by the active SQLite receipt verifier. |
| `P0/MSG-01/receiver/ReceiptPersistence.kt` | `GroupDeliveryRouterIntegration` commits inbound data before receipt emission and uses a durable exact-byte receipt outbox. |
| `P0/SEC-01/crypto/DowngradeReplayGuard.kt` | Active `DowngradePolicy` and the atomic inbound replay store already enforce the two checks at the correct inner-frame boundary. |
| `P0/SEC-01/storage/EncryptedDeliveryStore.kt` | Active SQLite group outbox and encrypted receiver store own delivery state. |
| `P0/SEC-01/storage/EncryptedMembershipStore.kt` | Active membership store owns signed group membership state. |

### Alternative cryptographic design superseded by the opt-in vodozemac path

| Module | Boundary |
|---|---|
| `P0/SEC-01/crypto/GroupKeyDistribution.kt` | Active E2EE coordinator distributes Megolm epochs individually over Olm sessions; do not introduce a parallel envelope protocol. |
| `P0/SEC-01/crypto/GroupKeyRotation.kt` | Active E2EE epoch rotation binds to authenticated membership generations; no second epoch authority. |
| `P0/SEC-01/crypto/PerDeviceRatchet.kt` | Active opt-in path uses maintained vodozemac Olm sessions; no custom ratchet is activated. |
| `P0/SEC-01/crypto/SessionKeyManager.kt` | No `ReviewedSessionProtocol` implementation is configured for this generic adapter; the maintained provider is wired separately. |

### Owner-device trust cache connected in v27

- After the signed control plane confirms that the current device is the active group owner and commits a target device as an ACTIVE member, `MeshForegroundService.addAuthoritativeGroupMember` fetches that member's enrolled public key from the authenticated group member list.
- `AndroidDeviceTrustRuntime` binds each fresh owner-signed approval request to the group ID, target device ID, SHA-256 fingerprint, random challenge and timestamp. It invokes `DeviceOnboarding` and persists the resulting fingerprint/approval state through `FileDeviceTrustPersistence` over the existing encrypted group-scoped SQLite/Keystore blob adapter. The signature is verified before persistence but is not stored as a durable audit artifact; every subsequent approval call requires a fresh signature from the current owner identity.
- On a successful owner-authorized control-plane member removal, the app clears only the matching local group-approval cache row. It does not mark the device globally revoked. The control plane remains the authoritative membership source; the cache is not replicated and does not establish a human/account identity or a global Sybil-resistant registry.
- The signed `DeviceRevocation` per-recipient outbox and ACK pipeline, plus actual credential recovery, remain unconnected. The local mirror must not be mistaken for distributed revocation or account recovery.

### Owner-authorized device lifecycle not yet deployed

| Module | Missing prerequisite |
|---|---|
| `P0/SEC-01/onboarding/DeviceRecovery.kt` | Full owner-controlled recovery ceremony, protected verifier storage and revocation lifecycle. |
| `P0/SEC-01/onboarding/DeviceRevocation.kt` | Configured owner signer plus atomic revocation/outbox/recipient-ACK pipeline. |

### Features requiring authority, external infrastructure, or verified semantics

| Module | Missing prerequisite / safety boundary |
|---|---|
| `FEATURES/ISSUE-20-PublicGovernance/SybilResistance.kt` | Complete owner-approved device registry and identity-per-owner enforcement. |
| `FEATURES/ISSUE-23-InternetSharing/RelaySplitAndGateway.kt` | App controls owner-authorized group quota and requests a one-use bearer session from the existing optional gateway API. The proxy itself is HTTP CONNECT over TCP 80/443 only; the app does not route MeshVpnService/TUN traffic through it, and there is no multi-gateway scheduler or verified public deployment. |
| `FEATURES/ISSUE-23-InternetSharing/ServiceOffersAndConsent.kt` | Provider-offer catalogue, enforceable consent/withdrawal and legal-policy approval. |
| `FEATURES/ISSUE-24-FairSettlement/DualSignatureExchange.kt` | Audited escrow and durable counterparty signature exchange/settlement authority. |
| `FEATURES/ISSUE-24-FairSettlement/ReceiverPayloadAccounting.kt` | Payment-grade receiver attestation tied to a trusted relay session and order. |
| `FEATURES/ISSUE-24-FairSettlement/WalletSettlementReconciliation.kt` | App now exposes a read-only query for an order's finalized event through the signed control plane and optional indexer. The arithmetic reconciliation object is not yet invoked against a global debit/credit ledger; no Devnet deployment, watcher runtime or audited reconciliation is claimed. |

| `FEATURES/ISSUE-25-OfflineWallet/PendingConfirmedReversedLedger.kt` | Authoritative chain/clearing-house finality adapter; local vouchers remain non-monetary records. |
| `FEATURES/ISSUE-26-Arbitration/ArbitratorEligibilityAndSelection.kt` | Connected to the authenticated ACTIVE owner/manager/arbitrator roster for deterministic odd 3–21 member panels; case-party IDs are excluded and the proposing device must be in the frozen panel. | No independent conflict-of-interest or reputation oracle; selection is role-based and the final vote is not a binding legal ruling. |
| `FEATURES/ISSUE-26-Arbitration/EvidencePrivacyAndAppeal.kt` | Private case-evidence vault and verified party/moderator ACL. |
| `FEATURES/ISSUE-26-Arbitration/QuorumTimeoutAndReplacement.kt` | Replicated arbitration-round protocol and trusted voter set; current votes are advisory signals only. |
| `P1/PAY-01/wallet/ClusterMintConfirmation.kt` | Reserved for an SPL-token instruction path. The current native SOL flow must not use a token-mint allow-list. |

### Local offline-wallet reconciliation connected in v27

- `MeshOfflineWalletStore.recordOutgoing` now adapts every persisted outgoing voucher and the candidate voucher into `SpendClaim` records, preserving the exact canonical bytes signed by the sender.
- Before writing a new row, the app re-verifies each voucher's ECDSA signature against its embedded P-256 key, checks that the key hashes to the wallet address, and compares persisted row metadata against the signed payload.
- `DoubleSpendReconciliation` now treats a reused nonce with a different recipient or asset as a conflict, not merely a duplicate with matching sender/amount.
- This is a local journal-integrity and replay/conflict check. It cannot detect the same voucher spent on another disconnected device, create a global balance, or turn `MESH-LOCAL-UNIT` receipts into money. Those limits remain explicit in the source and UI contract.
- Added Android instrumentation coverage for altered stored voucher metadata and module tests for same-nonce recipient conflict and identical replay classification. These tests are added to the branch but are not yet CI-verified.

## v26 control-plane connections and v27 offline-wallet integration (2026-11-30)

- `MeshForegroundService` now owns a dedicated single-thread control-plane executor, separate from the Olm/Megolm maintenance executor. The native bridge and `PhoneWorkspace` connect `MeshControlPlaneClient` proposal create/list/vote operations. Requests are signed with the enrolled P-256 device identity; the server freezes the ACTIVE voter snapshot, stores votes immutably, and returns only the requesting member's own `my_vote` field. A result such as `APPROVED` records the proposal outcome only; it does not execute role changes, payments, legal rulings or other side effects.
- The group owner can set/disable the existing optional gateway's daily quota through the same signed control plane and explicitly request a one-use short-lived bearer credential. Credentials stay in the in-memory service status and are removed after expiry or any quota change. The Android client validates endpoint, port, expiry, cap and the server's descriptive HTTP CONNECT protocol string. The backend remains a restricted TCP 80/443 web proxy; it is not connected as a TUN/VPN transport, UDP relay or general NAT.
- The Wallet view can query a finalized order event by Base58 order PDA through the signed control plane. This is read-only status from the optional Solana indexer; it does not send funds, establish a global balance, reconcile all counterparties or convert the offline local-unit ledger into money.
- `my_vote` is returned only for the authenticated requester; the API does not expose an individual voter roster in the proposal-list response. Quota reconfiguration clears any previously displayed in-memory bearer token. A mismatch between the backend's descriptive protocol string and the client validator was found during source review and corrected to the actual HTTP CONNECT/TCP 80/443 contract.
- The 77/104 active-wiring count includes the signed opt-in E2EE edit/delete path, owner-signed manager lifecycle UI, local outgoing-voucher reconciliation and the owner-signed local device-approval cache. Separately, 15 source modules are intentionally replaced by stronger active runtime adapters; only 12 are still unconnected. Distributed device revocation/ACK, recovery ceremony, full arbitration case authority, multi-gateway split scheduling, payment-grade receiver attestation and global wallet reconciliation remain open.

## v25 source changes recorded (historical)

- `MeshVpnService` binds DNS forwarding to a current validated physical network and generation; late DNS replies from a prior network are dropped.
- VPN reactivation requires a current Android VPN grant and explicit activity-originated consent. Process death does not silently restore the tunnel.
- `MeshForegroundService` gates startup on a ready notification channel and a user-initiated token, reports `CONNECTED` only after successful initialization, and returns to `STOPPED` on failure.
- `MeshIpPacketRouter` enforces the active TUN MTU and fragment assembly bounds/expiry; conflicting duplicate fragments discard the assembly.
- Address claim resolution compares generations only for the same peer and same key. Two different peers claiming the same address remain an explicit conflict.
- Multi-hop route advertisements pass the route safety policy before being observed/forwarded.
- `MeshOneToOneVideoCall` drives the lifecycle state machine from signalling and actual WebRTC peer-connection state. This is not a claim of automatic ICE repair or device-validated media.
- Native SOL transfers remain Devnet-gated; the SPL-token mint confirmation helper is not misapplied to native SOL.
- `MeshForegroundService.sendMessage` and `sendDirectMessage` now call the v6 compatibility policy before legacy group-best-effort and directed-unicast dispatch. v6 is not used as reliable v7 group delivery.

## Count and validation boundary

The synchronized root and nested registers contain **241** unique work-product records and retain **151/151** original roadmap slots. The roadmap scaffold contains **104 Kotlin main sources** and **65 Kotlin test sources**. The source-wiring register marks **77/104** main-source modules as live, runtime-adapter wired, experimental or release-gated; **15/104** are intentionally superseded by active implementations; **12/104** remain genuinely unconnected/source-only. Pre-existing E2EE edit/delete and owner-signed manager lifecycle paths remain correctly classified; v27 additionally wires local wallet reconciliation and an owner-signed local device-approval cache. These paths do not imply that every feature is complete, authoritative or production-ready.

**Exact merged-head validation:** PR #51 merged into `main` as `d423e462f782fdc7d02348a1321a9c3d0f5da412`. Web typecheck/production build and offline infrastructure/roadmap validation passed; native E2EE Rust tests passed 6/6; focused Android API 36 instrumentation passed 236/236 with zero failures. APK signature/checksum and `arm64-v8a`/`x86_64` native artifacts were verified. The complete Android instrumentation suite was not run. These checks supersede earlier pre-CI statements in this file. Production service deployment, physical-device interop, legal/financial authority and independent security/financial audits remain open.


## v27 remaining-module integration follow-up (2026-11-30)

This section supersedes the earlier v27 paragraph that described all twelve modules as source-only. The two implementation registers have been updated together.

### Ten modules now have partial control-plane and Android-service adapters

- **SEC-01 DeviceRecovery:** a root-owner-signed, single-use recovery verifier is persisted server-side; the high-entropy code is shown only in a native Android dialog. Redemption provisions a new P-256 device identity and links it to the existing root. It does not export the old Android Keystore key, restore old group memberships or transfer root authority.
- **SEC-01 DeviceRevocation:** a root-signed global revocation snapshots current group peers, atomically revokes the enrolled device and queues per-recipient notices. Android verifies the owner signature before acknowledging. Notice polling/ACK is explicit; it is not a guaranteed background delivery service.
- **ISSUE-20 SybilResistance:** an owner-root registry binds separately enrolled P-256 device identities, applies a maximum of ten active identities including the root, and exposes authenticated group readiness. This is not proof of one physical human per identity.
- **ISSUE-23 ServiceOffersAndConsent:** provider-signed offer terms and consent receipts are stored; signed withdrawal blocks future offer allocation. A policy version is recorded as an acknowledgement, not a legal compliance certification.
- **ISSUE-23 RelaySplitAndGateway:** owner/manager-signed short-lived capacity leases are reserved atomically across multiple gateway identities with byte conservation and idempotent retry. The API explicitly returns `dataPlaneConfigured=false`: only the existing restricted single-gateway worker is deployed; independent multi-gateway workers, routing accountability and TUN/VPN integration remain open.
- **ISSUE-24 DualSignatureExchange:** buyer and provider signatures bind one order, amount and evidence digest. Both consents create pending debit/credit rows; consent alone never releases funds.
- **ISSUE-24 ReceiverPayloadAccounting:** the receiver signs usage bound to its authenticated gateway session; the server checks session bounds and observed downstream bytes. The receipt is immutable/idempotent and explicitly non-payable by itself; trusted payload-level delivery and order correlation remain open.
- **ISSUE-24 WalletSettlementReconciliation:** online bilateral ledger rows are exposed to both parties and only transition on a configured, signed internal indexer event for the matching order, amount, escrow program and mint at finalized commitment. Production escrow deployment, RPC trust and independent financial audits remain open.
- **ISSUE-26 EvidencePrivacyAndAppeal:** client-encrypted evidence ciphertext is digest-checked and stored with case-party/frozen-panel ACLs; signed access grants and party-signed appeals are accepted. The server does not decrypt evidence.
- **ISSUE-26 QuorumTimeoutAndReplacement:** arbitration cases bind named parties and a frozen odd role-based panel; immutable votes, quorum/timed-out rounds and owner/manager generation-CAS replacement are persisted. This remains a server-recorded vote, not independent arbitrator selection or a binding legal ruling.

### Two boundaries deliberately remain distinct

- **ISSUE-25 PendingConfirmedReversedLedger:** the online bilateral settlement service has a chain-finality-gated pending/confirmed/reversed ledger. The Android offline `MESH-LOCAL-UNIT` voucher ledger is not connected to that money ledger; it remains provisional, local and non-monetary, with no global disconnected-device double-spend prevention.
- **PAY-01 ClusterMintConfirmation:** the active wallet constructs native SOL Devnet transfers only and has no SPL-token instruction path. The mint allow-list remains reserved and is intentionally not applied to native SystemProgram transfers.

### Added validation cases and current acceptance boundary

Infrastructure regression coverage now includes root-owner linking and the ten-device cap, one-time recovery replay, global signed revocation and ACK, signed relay withdrawal, multi-gateway byte conservation and retry, expired-lease renewal, bilateral consent and matching finalized-event ledger transition, receiver attestation replay/alteration/overrun, case evidence ACLs, party appeal, arbitration timeout/replacement and migration idempotency.

The exact current branch head still requires its own CI result. Earlier exact-head checks on the prior source revision passed the web typecheck/production build and offline infrastructure validation; Android CI was cancelled as commits advanced. No APK/device, production gateway, deployed escrow, legal authority, physical-human Sybil oracle or independent security/financial audit is claimed by source wiring.

