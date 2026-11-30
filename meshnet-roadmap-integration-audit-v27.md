# MeshNet v27 — remaining module integration audit

**Date:** 2026-11-30  
**Branch:** `feat/connect-remaining-roadmap-modules-v27`  
**Base:** `main` at `180001e6e4a806e1a07d0ec3c58cd2ca5379a133`  
**Mode:** post-merge source audit reconciled with exact-head CI for PR #51. PR #51 merged to main as `d423e462f782fdc7d02348a1321a9c3d0f5da412`.

## Executive result

The v26 register listed 32 modules as source-only. The v27 review separates actual runtime wiring from modules deliberately replaced by stronger active adapters:

| Disposition | Count | Meaning |
|---|---:|---|
| Active wired / adapter / experimental / release-gated | **77/104** | Called by an active Android/runtime path or represented by an active production adapter |
| Superseded by active runtime | **15/104** | Do not instantiate a second source of truth; active SQLite/Keystore, router/receiver or vodozemac path already owns the responsibility |
| Genuinely unconnected | **12/104** | Requires owner authority, external infrastructure, legally enforceable consent, audited settlement or globally trusted state |

This is a source-composition measure, not a feature-completion percentage, security certification or release-readiness score.

The root and nested roadmap registers now contain **241 unique work-product rows**, while all **151/151** original roadmap slots remain present. The workspace index now records 151 Kotlin files, including 55 Kotlin test sources. No roadmap slot was removed.

## Two new active Android connections

### Offline-wallet spend reconciliation

`MeshOfflineWalletStore.recordOutgoing` now adapts the persisted outgoing voucher journal plus the candidate voucher into the `DoubleSpendReconciliation` module before commit.

The adapter checks the exact canonical bytes covered by each sender ECDSA signature, validates that the embedded public key maps to the sender wallet address, compares persisted row metadata with the signed payload, and rejects duplicate nonce or conflicting amount/recipient/asset claims. A test source covers tampered persisted metadata; a roadmap test source covers conflicting destinations and identical local replay classification.

**Boundary:** this detects inconsistency and replay inside one device's local journal. It cannot detect the same offline voucher being spent on another disconnected device, create a global balance, or turn the project's local demonstration units into money.

### Owner-approved device trust cache

After the active group owner successfully adds an already-enrolled device through the signed control plane, `MeshForegroundService` obtains that member's public P-256 key from the authenticated group member endpoint. `AndroidDeviceTrustRuntime` creates a fresh group-bound approval request and requires a current-owner P-256 signature every time, including when the same device and key were previously cached. `DeviceOnboarding` verifies the signature before persistence. The local cache stores fingerprint, state, timestamps and generation; it does **not** retain signature bytes as a durable audit artifact.

After a successful owner-authorized group removal, the service clears only the matching local group-approval cache record.

**Boundary:** the control plane remains authoritative for group membership. The local cache is not replicated, is not a human/account identity registry, and does not provide global Sybil resistance. Clearing a group approval is not device-global revocation. The signed remote device-revocation outbox/ACK protocol and account recovery ceremony remain open.

### Supporting API and regression coverage

The authenticated `GET /v1/groups/{groupId}/members` response now includes the enrolled public key for each ACTIVE group member. The route already requires ACTIVE group membership; the infrastructure regression test checks key bindings and outsider denial. Android instrumentation source covers local approval creation, invalid key binding and group-cache clearing.

## Fifteen modules intentionally superseded

The following 15 source modules are marked `SUPERSEDED_BY_ACTIVE_RUNTIME`, not "unconnected":

- Persistence: `P0/CORE/PersistenceAdapters.kt`, `P1/DATA-01/storage/EncryptedMembershipDatabase.kt`, `P1/DATA-01/storage/EncryptedReceiptDatabase.kt`, `P1/DATA-01/storage/KeystoreBackedDatabaseKey.kt`.
- Message/receipt transaction: `P0/MSG-01/protocol/ReplayProtection.kt`, `P0/MSG-01/receiver/FileDurableReplayStore.kt`, `P0/MSG-01/receiver/FileReceiptStateStore.kt`, `P0/MSG-01/receiver/ReceiptPersistence.kt`.
- Protocol and storage security: `P0/SEC-01/crypto/DowngradeReplayGuard.kt`, `P0/SEC-01/crypto/GroupKeyDistribution.kt`, `P0/SEC-01/crypto/GroupKeyRotation.kt`, `P0/SEC-01/crypto/PerDeviceRatchet.kt`, `P0/SEC-01/crypto/SessionKeyManager.kt`, `P0/SEC-01/storage/EncryptedDeliveryStore.kt`, `P0/SEC-01/storage/EncryptedMembershipStore.kt`.

Creating parallel instances would fork SQLite transaction ownership, replay state, membership/receipt progress, key authority or E2EE session state. The active runtime adapters are the implementation boundary.

## Twelve genuine external blockers

These 12 modules remain source-only because the required authority or external system does not exist in the current repository/runtime:

1. `P0/SEC-01/onboarding/DeviceRecovery.kt` — owner-controlled recovery ceremony, durable verifier lifecycle and revocation policy.
2. `P0/SEC-01/onboarding/DeviceRevocation.kt` — device-global owner authority and signed recipient revocation/ACK delivery.
3. `FEATURES/ISSUE-20-PublicGovernance/SybilResistance.kt` — owner-approved identity registry and enforceable per-owner device cap.
4. `FEATURES/ISSUE-23-InternetSharing/RelaySplitAndGateway.kt` — deployed multi-gateway scheduler, route accountability and TUN/VPN upstream integration.
5. `FEATURES/ISSUE-23-InternetSharing/ServiceOffersAndConsent.kt` — provider catalogue, enforceable consent withdrawal and legal-policy acceptance.
6. `FEATURES/ISSUE-24-FairSettlement/DualSignatureExchange.kt` — audited escrow and durable counterparty settlement authority.
7. `FEATURES/ISSUE-24-FairSettlement/ReceiverPayloadAccounting.kt` — trusted receiver attestation tied to a deployed relay session and order.
8. `FEATURES/ISSUE-24-FairSettlement/WalletSettlementReconciliation.kt` — complete finalized debit/credit ledger for both counterparties; current indexer query is read-only.
9. `FEATURES/ISSUE-25-OfflineWallet/PendingConfirmedReversedLedger.kt` — authoritative chain or clearing-house finality proof; local vouchers remain non-monetary.
10. `FEATURES/ISSUE-26-Arbitration/EvidencePrivacyAndAppeal.kt` — private evidence vault and verified case-party/moderator ACL.
11. `FEATURES/ISSUE-26-Arbitration/QuorumTimeoutAndReplacement.kt` — replicated arbitration round protocol, trusted voter registry and binding decision authority.
12. `P1/PAY-01/wallet/ClusterMintConfirmation.kt` — only applicable if an SPL-token instruction path is added; it must not be applied to the existing native SOL path.

These cannot be truthfully closed by wiring a callback to an absent server, fabricating an owner/arbiter/receiver identity, or claiming local offline state is globally authoritative.

## Validation status — exact merged PR head

PR #51 was merged into `main` at `d423e462f782fdc7d02348a1321a9c3d0f5da412`; its exact-head CI passed web typecheck/production build, offline infrastructure/roadmap validation, native E2EE Rust tests (6/6), focused Android API 36 instrumentation (236/236), APK signature/checksum and both `arm64-v8a`/`x86_64` native artifact checks. Later, test-only PR #57 was merged into `main` as `db5c472decd73fe0dfe6e842010a58a296ae3972`. Its exact-head CI passed the full API 36 emulator instrumentation suite (435/435; zero failures/skips), Node 22 typecheck/Vite build, offline infrastructure validation, APK signature/checksum, Rust E2EE tests (6/6) and native ABI checks. This updates the earlier 'full suite not run' boundary for emulator CI only; physical-device acceptance and independent cryptographic review remain open.

Physical-device interoperability, owner recovery/revocation acceptance, production multi-gateway deployment, chain/financial finality, legal authority and independent security/financial audits remain open.


## v27 follow-up: remaining-module adapter work (2026-11-30)

This section supersedes the preceding "Twelve genuine external blockers" source-only classification. The root and nested status registers now report the same state.

**Ten modules now have partial server/control-plane and Android-service/UI adapters:** DeviceRecovery, DeviceRevocation, SybilResistance, ServiceOffersAndConsent, RelaySplitAndGateway, DualSignatureExchange, ReceiverPayloadAccounting, WalletSettlementReconciliation, EvidencePrivacyAndAppeal and QuorumTimeoutAndReplacement. The new infrastructure integration tests exercise the API/storage contracts and the Android bridge exposes native-confirmed workflows.

**Two items are intentionally not represented as completed product functions:**
- PendingConfirmedReversedLedger: the new online bilateral settlement ledger is finality-gated, but the offline local-unit voucher ledger remains separate and non-monetary.
- ClusterMintConfirmation: not applicable to the active native SOL Devnet transfer path; there is no SPL-token instruction path to protect yet.

Important boundaries remain: root registration is not proof of physical-human uniqueness; recovery does not export or replace the lost root Keystore key or restore group memberships; revocation delivery requires peers to poll and ACK; relay allocation is control-plane capacity reservation only and has no deployed multi-gateway data plane; receiver attestation is not payable on its own; bilateral consent is not payment; chain finality depends on the configured program/mint/indexer; evidence remains client-encrypted; and arbitration outcomes are not independent or legally binding.

**Current validation:** the latest source additions include retry/idempotency and expired-capacity renewal tests. Exact-head CI is running on the current Draft PR; do not infer Android instrumentation success from the earlier source revision whose Android job was cancelled. Production deployment, physical-device testing, external legal/security/financial authority and audits remain acceptance gates.

## Post-v27 mainline delta — PR #60 (2026-11-30)

PR #60 was squash-merged into `main` as `6555b75f213d5664967b3720fe354d83b1734119` after a clean rebase on the then-current main. Its candidate head was `f8835b7aef135fb46b22aba2162d3e201b887867`; the change touched 24 files across Android Kotlin, React UI, instrumentation tests, source verifiers and the UI/UX audit. The module-disposition counts above have **not** been re-scored by this merge and must not be interpreted as product-completion percentages.

The merge adds bounded WebView renderer/load recovery; eight-destination responsive Settings and OS permission navigation; native/browser runtime-status contract checks; truthful local wallet-handoff feedback; lazy native-store initialization after foreground promotion; group-credential transition rollback; E2EE vault generation fencing and stale-coordinator rejection; and replay-marker persistence before fresh v6 ACK/relay. The existing offline-first queue remains the durable transport path. Optional online integrations, group E2EE and experimental v7 delivery remain gated/opt-in.

**Exact-head verification:** MeshNet CI #577 passed Node 22 dependency installation, TypeScript typecheck and Vite production build; offline infrastructure/security/roadmap validation; Android debug APK assembly, signature/checksum verification and the API 36 `:app:connectedDebugAndroidTest` task. Native E2EE #257 passed 6 Rust tests and Android native-library/ABI checks. These results update the previous pending/cancelled validation note above for this exact candidate only.

**Still unverified:** physical-phone launcher/WebView recovery, permission and TalkBack/visual walkthrough, BLE/GATT and Wi-Fi Aware/Direct multi-device interoperability, OEM background/process-death behavior, MWA wallet approval and actual Devnet confirmation, and independent cryptographic review. The original force-close stack trace was not available. No hardware, production, or audit acceptance is claimed.


## Post-v27 mainline delta — PR #61 group evidence retention (2026-11-30)

PR #61 was squash-merged into `main` as `4f7372462461afb1d93482747b7f684d4d7d4786`; exact candidate `ec3221166aa6647321a6387ea8c6373af5289ecb` changes the active v7 outbox cleanup predicate and adds three Android SQLite retention regressions. Only fully delivered `COMPLETE` records and `CANCELLED` records cancelled before dispatch are automatically removed after 90 days. Expired messages (including partial deliveries) and quarantined records retain the outbox row, immutable recipient snapshot, and signed receipt events; no export/restore UX is claimed.

Exact-head CI #581 passed Node 22, offline infrastructure/roadmap validation, debug APK assembly/signature/checksum and API 36 instrumentation (**448 passed, 0 failed, 0 skipped**). Native E2EE #260 passed Rust tests and Android native-library/ABI checks. Main native E2EE #261 passed post-merge; main CI #583 is the post-merge CI recheck.

The actual service v7 path uses `AndroidGroupDeliveryRuntime` and the `v7_group_*` tables in `meshnet-outbox.db` (2,000 messages, 512 recipients per snapshot, 100,000 total recipient rows). The separate `MeshGroupDeliveryLedger` / `delivery_*` helper remains in source with 6,000 snapshots, 250,000 recipient rows and 250,000 receipt-event limits, but the current `MeshForegroundService` does not instantiate it. This distinction supersedes any earlier blanket statement that the active v7 runtime uses the legacy `delivery_*` ledger limits.

Still open: authenticated export/restore and retention UX, capacity warnings and explicit deletion; physical multi-device disconnect/restart/replay/reconnect acceptance; device/OEM radio validation; E2EE architecture review (v7 still uses a shared group key); independent cryptographic review. No production or physical-device acceptance is claimed.
