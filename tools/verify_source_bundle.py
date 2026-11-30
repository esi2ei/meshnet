#!/usr/bin/env python3
"""Network-free structural validation for a MeshNet source checkout."""
from __future__ import annotations

import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
required = [
    "mobile/app/src/main/AndroidManifest.xml",
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshQueueStore.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshGroupDeliveryLedger.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshGroupMembershipStore.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshMembershipSyncProtocol.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGroupDeliveryLedgerTest.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGroupMembershipStoreTest.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshMembershipSyncProtocolTest.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshIpPacketRouterTest.kt",
    "mobile/settings.gradle.kts",
    "mobile/build.gradle.kts",
    "mobile/app/build.gradle.kts",
    "mobile/gradle/wrapper/gradle-wrapper.properties",
    "package.json",
    "docs/DEVELOPMENT_ROADMAP.md",
    "docs/GROUP_DELIVERY_PROTOCOL.md",
    "docs/PROTOCOL_V7_DESIGN.md",
    "docs/SECURITY_THREAT_MODEL.md",
    "solana/programs/meshnet-escrow/src/lib.rs",
    "roadmap-scaffold/P0/MSG-01/tests/GroupDeliveryProgressProjectionTest.kt",
    "roadmap-scaffold/P1/QA-01/tests/OfflineJvmHarness.md",
    "roadmap-scaffold/ORIGINAL_151_SLOT_BASELINE.csv",
    "mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshVpnDiagnostics.kt",
    "mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridgeInboxGate.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGlobalBridgeInboxGateTest.kt",
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshDnsWireTest.kt",
    "tools/verify_vpn_dns_policy.py",
    "tools/test_v23_focused_regressions.sh",
    "tools/test_v24_revocation_regressions.sh",
    "roadmap-scaffold/P1/NET-01/address/AuthenticatedAddressClaim.kt",
    "roadmap-scaffold/P1/NET-01/tests/AuthenticatedAddressClaimTest.kt",
    "roadmap-scaffold/P1/DATA-01/files/FileGrantVersioning.kt",
    "roadmap-scaffold/P1/DATA-01/tests/FileGrantVersioningTest.kt",
    "roadmap-scaffold/P1/NET-03/tests/EncryptedIpRetryQueueTest.kt",
    "roadmap-scaffold/P1/NET-03/README.md",
    "roadmap-scaffold/P1/NET-03/queue/EncryptedIpRetryQueue.kt",
    "roadmap-scaffold/P1/DATA-01/PrivateFileGrantIntegrationContract.md",
    "roadmap-scaffold/P1/DATA-01/integration/PrivateFileGrantLiveWiringAudit.md",
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileIdentityBinding.kt",
    "roadmap-scaffold/P1/DATA-01/tests/PrivateFileIdentityBindingTest.kt",
    "mobile/app/src/main/java/com/meshnet/app/AndroidPrivateFileAccessRuntime.kt",
    "tools/verify_private_file_integration.py",
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileAuthorization.kt",
    "roadmap-scaffold/P1/DATA-01/files/RecipientApprovalPolicy.kt",
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileGrantPersistence.kt",
    "roadmap-scaffold/P1/DATA-01/files/FileRevocationPersistence.kt",
    "roadmap-scaffold/P1/DATA-01/files/DurableRevocationQueue.kt",
    "roadmap-scaffold/P1/DATA-01/tests/UnauthorizedPrivateFileAccessTest.kt",
    "roadmap-scaffold/P1/DATA-01/tests/RecipientApprovalPolicyTest.kt",
    "tools/run_roadmap_jvm_tests.sh",
    "tools/verify_roadmap_sql.py",
]
missing = [item for item in required if not (ROOT / item).is_file()]
for item in required:
    print(f"{'OK      ' if (ROOT / item).is_file() else 'MISSING '} {item}")

for relative, phrases in {
    "docs/PROTOCOL_V7_DESIGN.md": ["Status:** experimental source prototype", "No implicit v7-to-v6 downgrade", "no receipt is sent before durable message persistence"],
    "docs/SECURITY_THREAT_MODEL.md": ["working draft", "not an independent security audit", "No generic v6 ACK retires a broadcast or group snapshot"],
}.items():
    content = (ROOT / relative).read_text(encoding="utf-8") if (ROOT / relative).is_file() else ""
    for phrase in phrases:
        if phrase not in content:
            missing.append(f"missing design safeguard: {phrase} in {relative}")
            print(f"MISSING  design safeguard: {phrase}")
        else:
            print(f"OK       design safeguard: {phrase}")

for item in ("package.json", "tsconfig.json", "metadata.json"):
    path = ROOT / item
    if path.exists():
        try:
            json.loads(path.read_text(encoding="utf-8"))
            print(f"OK       valid JSON: {item}")
        except Exception as exc:
            missing.append(f"invalid JSON: {item}: {exc}")
            print(f"INVALID  JSON: {item}: {exc}")

for path in sorted((ROOT / "mobile/app/src/main").rglob("*.xml")):
    try:
        ET.parse(path)
        print(f"OK       valid XML: {path.relative_to(ROOT)}")
    except Exception as exc:
        missing.append(f"invalid XML: {path}: {exc}")
        print(f"INVALID  XML: {path.relative_to(ROOT)}: {exc}")

kotlin = list((ROOT / "mobile/app/src/main/java").rglob("*.kt"))
tests = list((ROOT / "mobile/app/src/androidTest").rglob("*.kt"))
print(f"INFO     Kotlin source files: {len(kotlin)}")
print(f"INFO     Android instrumentation test files: {len(tests)}")

# Guard roadmap-critical membership invariants in the offline source snapshot.
source_checks = {
    "roadmap-scaffold/P1/DATA-01/files/FileGrantVersioning.kt": [
        ("fun nextVersion", "file-wide grant version allocator is explicit"),
        ("Long.MAX_VALUE", "grant version overflow fails closed"),
    ],
    "roadmap-scaffold/P1/NET-01/address/AuthenticatedAddressClaim.kt": [
        ("MAX_LEASE_MS", "signed address claims have a bounded lease lifetime"),
        ("verifier.verify(claim)", "address claim signature must be verified before acceptance"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshGroupMembershipStore.kt": [
        ("DATABASE_VERSION = 3", "membership database schema v3"),
        ("PRIMARY KEY(group_id, peer_id, remote_store_id)", "group-scoped sync cursor key"),
        ("membership_sync_cursors_quarantine", "legacy cursor quarantine"),
        ("fun clearGroup(groupId: String)", "per-group membership cleanup"),
        ("fun clearAll()", "full membership cleanup"),
        ("newStoreId()", "store identity rotation after reset"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshMembershipSyncProtocol.kt": [
        ("store.syncCursor(groupId, origin, remoteStoreId)", "group-scoped cursor reads"),
        ("store.advanceSyncCursor(groupId, origin, page.storeId, page.nextCursor)", "group-scoped cursor commits"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshMembershipSyncProtocolTest.kt": [
        ("versionTwoUnscopedCursorIsQuarantinedAndDoesNotSkipGroupHistory", "v2 cursor migration regression test"),
        ("peerCursorIsIsolatedByGroupAndNeverMovesBackward", "cross-group cursor isolation regression test"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGroupMembershipStoreTest.kt": [
        ("clearGroupRemovesOnlyThatGroupsEventsAndSyncCursors", "per-group cleanup regression test"),
        ("clearAllRemovesMembershipHistoryAndRotatesStoreIdentity", "credential-forget regression test"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshIpPacketRouterTest.kt": [
        ("rejectsTruncatedDnsUdpPayloadsWithoutForwardingOrDelivering", "truncated DNS/UDP regression test"),
        ("conflictingDuplicateFragmentDiscardsItsAssembly", "conflicting fragment regression test"),
        ("expiresIncompleteIpPacketAssembliesUsingMonotonicClock", "incomplete fragment expiry regression test"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshVpnDiagnostics.kt": [
        ("internal fun isMatchingDnsResponse", "VPN DNS response validation extracted into JVM-testable helper"),
        ("internal object MeshDnsWire", "DNS wire validation shared by runtime and tests"),
        ("internal class MeshVpnPacketDropReporter", "VPN packet-drop diagnostics extracted into JVM-testable helper"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshVpnService.kt": [
        ("NET_CAPABILITY_VALIDATED", "VPN DNS upstream requires a validated network"),
        ("isPrivateDnsActive", "VPN DNS refuses to bypass Android Private DNS"),
        ("DnsFallbackPolicy.mayTryTcp(outcome)", "bounded DNS TCP fallback follows the recorded retry policy"),
        ("isCurrentDnsBinding(connectivity, physicalNetwork, dnsServer, capturedGeneration)", "DNS UDP/TCP responses recheck the same network, resolver and captured generation"),
        ("networkGenerationTracker.isCurrent(capturedGeneration)", "DNS responses fail closed after a network generation change"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridgeInboxGate.kt": [
        ("dispatch()", "global bridge dispatch precedes replay marker commit"),
        ("if (!persisted) return Result.RETRY_LATER", "global bridge does not ACK a frame without durable replay marker"),
        ("acknowledge()", "global bridge acknowledgement follows durable state"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGlobalBridgeInboxGateTest.kt": [
        ("doesNotAcknowledgeWhenSeenMarkerCannotBeCommitted", "global bridge marker failure is retried"),
        ("duplicateOnlyAcknowledgesWithoutRedispatch", "global bridge deduplication avoids redispatch"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshDnsWireTest.kt": [
        ("validatesDnsTransactionIdFlagsAndExactQuestion", "DNS response exact question regression test"),
        ("dnsTcpFallbackIsOnlyForTimeoutOrTruncation", "DNS retry policy regression test"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshQueueStore.kt": [
        ("if (hasGroupSnapshot) return 0", "generic ACK cannot retire a snapshotted group message"),
        ("decoded.destination == null ||", "queued broadcast cannot be retired by directed ACK"),
        ("decoded.destination != receiptOrigin", "ACK deletion rechecks authenticated destination origin"),
        ("fun acknowledge(messageId: String, receiptOrigin: String)", "ACK deletion API requires authenticated origin"),
        ("fun receiptMatches(messageId: String, receiptOrigin: String): Boolean", "receipt verifier uses durable message context"),
        ("if (hasGroupSnapshot) return false", "group snapshot blocks generic ACK authorization"),
        ("decoded.destination != destination) return", "destination marker must match existing directed frame"),
        ("existingDestination != null && existingDestination != destination", "conflicting destination markers are not overwritten"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt": [
        ("private val acknowledge: (String, String) -> Int", "router passes authenticated ACK origin to storage"),
        ("acknowledge(target, frame.origin)", "router binds ack deletion to signer origin"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshQueueStoreTest.kt": [
        ("staleDirectedTargetCannotAuthorizeOrRetireQueuedBroadcast", "stale directed-target regression test"),
        ("queuedDirectedFrameStillRequiresItsExactDestination", "directed ACK compatibility regression test"),
        ("SQLite deletion boundary independently rechecks the authenticated ACK origin", "storage-level ACK origin regression assertion"),
        ('acknowledge(directed.id, "attacker_ack_guard")', "wrong-origin ACK deletion negative test"),
        ("conflictingDestinationMarkerIsNotSilentlyReplaced", "conflicting target marker regression test"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshRouterReceiptTest.kt": [
        ("sqliteBoundaryRejectsWrongAckOriginEvenWhenRouterValidatorIsPermissive", "SQLite independently enforces ACK origin even if router validator is permissive"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshGroupDeliveryLedgerTest.kt": [
        ("genericDirectedAckCannotRetireGroupSnapshotEvenWithStaleTargetMarker", "group snapshot ACK isolation regression test"),
        ("signedReceiptPredatingItsMessageSnapshotCannotAdvanceDelivery", "receipt chronology regression test"),
        ("snapshotWithTimestampBeyondFutureSkewIsRejected", "future-skew snapshot regression test"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshOfflinePortalServer.kt": [
        ("library.items().filter { it.local && !it.isPrivate }", "unauthenticated HTTP portal excludes private files"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshOfflineLibrary.kt": [
        ("fun markPrivate(id: String, ownerId: String)", "content catalogue supports explicit private visibility"),
        ("fun observePrivateRemote(", "catalogue accepts only owner-bound private advertisement metadata"),
        ("data class Revocation", "durable offline-library tombstone model"),
        ("fun recordRemoteRevocation", "versioned remote revocation handler"),
        ("fun localRevocations", "persistent tombstone replay API"),
        ("fun clearLocalRevocations", "new local publication clears stale owner tombstones"),
        ("fun completeDownload(id:String,received:File):Boolean", "download promotion verifies and commits content-addressed file"),
        ("internal class MeshOfflineLibrary(", "library constructor is explicit and group-scoped"),
        ("groupId: String,", "library requires an explicit group identity"),
        ("groups/${namespaceFor(groupId)}", "group-scoped catalogue and blob namespace"),
        ("if (!validateRemoteAdvertisement(origin, id, size, now)) return false", "stale remote advertisements are ignored without parser failure"),
        ("fun clearAllNamespaces(context: Context)", "credential forgetting removes retained group namespaces"),
        ("private inline fun <T> mutateAndPersist(change: () -> T): T", "catalogue mutations roll back on AtomicFile failure"),
        ("MAX_REVOCATIONS_PER_ORIGIN=128", "per-owner tombstone bound"),
        ("REVOCATION_TTL_MS=8L*24L*60L*60L*1000L", "revocation window exceeds remote ad TTL"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/AndroidPrivateFileAccessRuntime.kt": [
        ("FilePrivateFileGrantPersistence(blobs, groupId)", "active Android adapter uses bounded group-scoped grant persistence"),
        ("fun revokeAllForFile(", "removing a private file generates signed per-recipient revocations"),
        ("fun hasGrantRecord(fileId: String)", "private transfer history survives private catalogue row removal"),
        ("PrivateFileIdentityBinding.stableIdForNodeId(nodeId)", "compact device IDs use the tested stable identity mapping"),
        ("MeshDeviceIdentity.verifyPublicKeyBinding(state.publicKey, nodeId)", "stable identity mapping requires verified P-256 key binding"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshFileTransfer.kt": [
        ("authorizeIncoming: (origin: String?, digest: String, permission: String) -> Boolean", "file transfer accepts a source-bound authorization gate"),
        ('isAuthorizedTransfer(origin, digest, "READ", privateFileId)', "file manifest and read/export paths re-check READ grants for public and private IDs"),
        ('isAuthorizedTransfer(origin, state.digest, "DOWNLOAD", state.privateFileId)', "each incoming chunk re-checks DOWNLOAD for public and private IDs"),
        ("completedRecordAuthorized(marker)", "completed file listing checks current authorization"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt": [
        ("fun publishPrivateOfflineContent(", "active service can publish a file as private to a selected member"),
        ("fun grantPrivateOfflineContent(", "active service can issue a recipient grant"),
        ("fun revokePrivateOfflineContent(", "active service can revoke one recipient grant"),
        ("access.verifyRecipientApproval(approval, id, ensureLocalNodeId(), origin)", "owner request handler verifies recipient consent against the authenticated sender"),
        ("access?.hasGrantRecord(id) != true", "removed private catalogue rows do not fall through as public content"),
        ("authorizeIncoming = ::authorizeIncomingOfflineTransfer", "active transfer pipeline receives the private-file authorizer"),
        ("clearAllMembershipData()", "credential-forget membership cleanup"),
        ("membershipStore.clearGroup(previousGroupId)", "group-switch membership cleanup is scoped to the prior group"),
        ("membershipStore.clearAll()", "group-switch cleanup removes unscoped legacy membership when no old group identity is available"),
        ("membershipStore.merge(membershipBackup)", "group-switch restores the verified membership snapshot after a failed transition"),
        ("secretStore.save(stored)", "group-switch restores the prior group credential after a failed transition"),
        ("Could not fail closed after credential rollback failure", "group-switch clears old-key ciphertext if credential rollback itself fails"),
        ("Group switch failed; previous credentials and membership were restored where possible", "group-switch aborts service startup after compensating rollback"),
        ("plaintext.startsWith(\"~V7C1|\")", "v7 chunks intercepted before chat dispatch"),
        ("val allowData = isExperimentalGroupDeliveryEnabled() && senderReady", "v7 receive requires explicit local opt-in and a fresh signed peer lease"),
        ("v7OptIn = optedIn", "capability projection reflects the persisted per-group opt-in"),
        ("SignedGroupPolicyJournal(runtime.blobs, expectedGroupId = crypto.groupId)", "governance journal is bound to the unlocked group namespace"),
        ("featurePreferencesCleared", "credential forgetting clears experimental group-delivery opt-in settings"),
        ("fun setExperimentalGroupDeliveryEnabled(enabled: Boolean): Boolean", "v7 opt-in is persisted per group through the service"),
        ("runtime.sendGroupMessage(", "v7 sender uses immutable snapshots, capability checks and durable group outbox"),
        ("no v6 downgrade was attempted", "v7 sender fails closed rather than silently downgrading"),
        ("publishCapabilityPreview(force = true)", "signed capability preview broadcast on connection"),
        ("onCapabilityAnnouncement = ::acceptCapabilityPreview", "runtime capability callback is connected"),
        ("private fun acceptCapabilityPreview(", "capability acceptance uses active roster"),
        ("~L1A2|", "versioned offline-library advertisement control"),
        ("~L1R2B|", "bounded versioned revocation batch control"),
        ("handleOfflineLibraryPayload(origin, plaintext)", "ephemeral versioned library control dispatch"),
        ("MeshOfflineLibrary(this, crypto.groupId, quotaGuard", "service activates the namespace for the unlocked group"),
        ("savedGroupId ?: MeshOfflineLibrary.UNASSIGNED_GROUP_ID", "service restores only the namespace selected by saved credentials"),
        ("MeshOfflineLibrary.clearAllNamespaces(this)", "credential forgetting clears every group namespace"),
        ("offlineLibrary = MeshOfflineLibrary(this, MeshOfflineLibrary.UNASSIGNED_GROUP_ID)", "group switch detaches the previous group's library"),
        ("fun groupCapabilityStatusJson(): org.json.JSONObject", "service exposes capability diagnostics"),
        ("CAPABILITY_INVENTORY_CACHE_MS = 5_000L", "capability diagnostics are cached"),
        ("fun groupDeliveryProgressStatusJson(limit: Int = 20)", "service exposes durable per-recipient group delivery evidence and read availability"),
        ("fun cancelGroupDeliveryMessage(messageId: String): Boolean", "service exposes bounded group message cancellation"),
        ("retryQueueStore = groupRuntime.vpnRetryQueue", "production VPN requires group-scoped encrypted retry persistence"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshOfflineLibraryTest.kt": [
        ("localRevocationSurvivesRestartAndIsAvailableForReplay", "persistent local revocation regression test"),
        ("versionedRevocationCannotDeleteARepublishedGeneration", "republish generation isolation test"),
        ("legacyAdvertisementsCannotResurrectARevokedGenerationButNewRevisionCan", "legacy tombstone suppression test"),
        ("remoteVersionedRevocationSurvivesRestartAndSuppressesStaleAdvertisement", "remote tombstone persistence test"),
        ("groupNamespacesDoNotShareCataloguesOrBlobs", "cross-group offline-library isolation test"),
        ("staleVersionedAdvertisementIsIgnoredWithoutThrowing", "stale v2 advertisements are rejected without throwing"),
        ("forgettingCredentialsClearsAllGroupNamespaces", "credential forgetting removes group library data"),
        ("failedCatalogueCommitRollsBackMemoryAndRemovesUnindexedPublishedBlob", "failed publication commit rolls back and removes orphan blob"),
        ("failedPendingStateCommitRestoresThePreviousCatalogueState", "failed pending-state commit rolls back state"),
        ("failedDownloadPromotionRestoresRemotePendingStateAndRemovesBlob", "failed download promotion restores remote state and removes orphan blob"),
    ],
    "roadmap-scaffold/P0/CORE/AndroidGroupDeliveryRuntime.kt": [
        ("versions = if (enableV7) setOf(6, 7) else setOf(6)", "capability preview advertises v7 only after explicit local opt-in"),
        ("GroupCapabilityInventory(capabilityLeases)", "runtime exposes a read-only capability inventory"),
        ("V7TransferKind.CAPABILITY", "capability preview has its own transfer kind"),
        ("allowDataTransfers: Boolean = false", "v7 application data gate defaults off"),
        ("if (!allowDataTransfers) return true", "disabled v7 group packet/receipt payloads are consumed without chat fallback"),
        ("V7TransferKind.POLICY -> policyCommandHandler?.invoke(outerOrigin, transfer.bytes)", "signed policy commands can be authenticated separately from the opted-in app data plane"),
        ("capabilityAnnouncementHandler = onCapabilityAnnouncement", "capability callback is installed"),
    ],
    "roadmap-scaffold/FEATURES/ISSUE-20-PublicGovernance/SignedGroupPolicyCommand.kt": [
        ("enum class GroupPolicyCommandKind", "group governance commands have a closed type set"),
        ("MeshDeviceIdentity.verifyDetachedBytes", "group governance commands require device signatures"),
        ("V7TransferKind.POLICY", "group governance commands use bounded authenticated transfer chunks"),
    ],
    "roadmap-scaffold/FEATURES/ISSUE-20-PublicGovernance/SignedGroupPolicyJournal.kt": [
        ("persistence.writeAtomically(key, committed)", "governance journal commits append-only encrypted records atomically"),
        ("duplicate.encode().contentEquals(encoded)", "governance command IDs are idempotent and reject equivocation"),
        ("expectedGroupId == null || command.groupId == expectedGroupId", "governance journal rejects cross-group record injection"),
        ("command.verifySignature(command.actorId, command.groupId)", "governance journal validates signatures before appending"),
    ],
    "roadmap-scaffold/P0/MSG-01/protocol/V7CapabilityAnnouncement.kt": [
        ("meshnet-capability-announcement-v7", "capability announcement uses a domain-separated signature"),
        ("expiresAt - issuedAt <= MAX_LEASE_MS", "capability lease lifetime is bounded"),
        ("verifier.verify(memberId, publicKey, DOMAIN", "capability signature is verified"),
    ],
    "roadmap-scaffold/P0/MSG-01/protocol/FileCapabilityLeaseStore.kt": [
        ("lease.issuedAt <= previous.issuedAt", "older capability announcement replay is rejected"),
        ("rows.entries.removeIf { it.value.expiresAt <= now }", "expired capability leases are pruned"),
        ("override fun inspect(groupId: String", "expired lease diagnostics use a separate read-only inspection API"),
    ],
    "roadmap-scaffold/P0/MSG-01/ui/GroupDeliveryState.kt": [
        ("val allReady = v7OptIn && members.isNotEmpty() && members.all", "capability inventory requires explicit opt-in and every ACTIVE recipient ready"),
        ("class GroupCapabilityInventory(", "group capability inventory projection exists"),
    ],
    "roadmap-scaffold/P0/MSG-01/tests/CapabilityAndDowngradeTest.kt": [
        ("inventorySeparatesUnknownV6ExpiredAndNeverEnablesDataPlane", "capability inventory state regression coverage"),
        ("completeSignedV7LeaseRequiresExplicitOptInAndCanEnableDataPlane", "v7 transfer enablement requires local opt-in and complete signed peer profile"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MainActivity.kt": [
        ('.put("groupCapabilityStatus"', "native bridge exposes capability diagnostic projection"),
        ('.put("groupDeliveryProgressStatus"', "native bridge exposes SQLite group delivery progress and availability"),
        ("fun cancelGroupDeliveryMessage(messageId: String): Boolean", "WebView bridge exposes bounded cancellation"),
    ],
    "src/components/PhoneWorkspace.tsx": [
        ("Group protocol compatibility", "dashboard exposes group compatibility inventory"),
        ("shared group key", "dashboard discloses v7 is not per-device end-to-end encryption"),
        ("Rebroadcast is best-effort", "governance dashboard discloses policy record delivery is not acknowledged"),
        ("v7 gated", "dashboard clearly reports the v7 transport gate"),
        ("setExperimentalGroupDeliveryEnabled", "dashboard exposes explicit per-group v7 opt-in"),
        ("Group delivery evidence", "dashboard renders persisted per-member receipt progress"),
        ("Delivery evidence is unavailable", "dashboard does not confuse storage errors with empty delivery history"),
        ("delivery.state === 'QUEUED' && delivery.attempts === 0", "dashboard only offers cancellation before dispatch"),
        ("Missing receipts are unconfirmed", "dashboard does not infer offline status from missing receipts"),
    ],
    "roadmap-scaffold/P0/MSG-01/protocol/CapabilityNegotiation.kt": [
        ("if (lease.issuedAt <= 0L) return State.V6_ONLY", "legacy capability cache cannot authorize v7"),
        ("lease.expiresAt - lease.issuedAt > MAX_LEASE_MS", "capability lease freshness and lifetime are bounded"),
    ],
    "roadmap-scaffold/P0/MSG-01/tests/V7CapabilityAnnouncementTest.kt": [
        ("signedPreviewRoundTripsAndCannotClaimV7Readiness", "preview cannot claim v7 readiness"),
        ("capabilityLeaseRejectsOlderAnnouncementReplay", "capability lease replay regression test"),
        ("capabilityChunksReassembleAndMalformedKindIsRejected", "capability chunk codec regression test"),
    ],
    "roadmap-scaffold/P0/MSG-01/sender/SqliteAtomicGroupOutbox.kt": [
        ("override fun deliveryProgress(groupId: String, limit: Int)", "SQLite projects per-member delivery evidence"),
        ("attempts = 0 AND expires_at > ?", "cancellation is limited to not-yet-dispatched messages"),
        ("GroupDeliveryState.DELIVERED_TO_SNAPSHOT", "only complete recorded recipient set is labelled delivered"),
        ("STATUS_QUARANTINED -> GroupDeliveryState.FAILED", "corrupt sender records are not presented as delivery"),
    ],
    "roadmap-scaffold/P0/MSG-01/tests/SqliteGroupOutboxTest.kt": [
        ("cancelBeforeDispatchIsTerminalAndNeverReportedAsDelivered", "pre-dispatch cancellation test"),
        ("cancellationCannotRaceAnAlreadyClaimedDispatch", "cancel/dispatch race test"),
        ("val partial = outbox.deliveryProgress(groupId).single()", "partial receipt progress projection test"),
    ],
    "roadmap-scaffold/P0/MSG-01/tests/GroupDeliveryProgressProjectionTest.kt": [
        ("unconfirmedRecipientsAreNotDescribedAsOfflineOrDelivered", "unconfirmed members are not falsely labelled offline or delivered"),
        ("progressModelRejectsImpossibleCounters", "impossible receipt counters are rejected"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileIdentityBinding.kt": [
        ("fun stableIdForNodeId(nodeId: String)", "compact MeshNet node IDs map deterministically to 64-hex stable IDs"),
        ("fun keyFingerprintForPublicKey(publicKey: String)", "encoded public-key fingerprints are separate from node IDs"),
    ],
    "roadmap-scaffold/P1/DATA-01/tests/PrivateFileIdentityBindingTest.kt": [
        ("stableNodeIdentityIsDeterministicAndFixedWidth", "stable identity mapping regression test"),
        ("encodedPublicKeyFingerprintIsDeterministicAndDistinct", "device key fingerprint regression test"),
        ("malformedIdentityInputsAreRejected", "malformed identity rejection regression test"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileAuthorization.kt": [
        ("meshnet-private-file-grant-v1", "private-file grants use a domain-separated signed payload"),
        ("grant.revoked || !verifyGrant(grant)", "revoked or forged file grants fail closed"),
        ("grant.recipientKeyFingerprint == recipientKeyFingerprint", "private grant is bound to the exact recipient device key"),
        ("class PrivateFileGrantRepository", "owner-signed grants are validated before persistence and use"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/RecipientApprovalPolicy.kt": [
        ("meshnet-recipient-file-approval-v1", "recipient approvals use a separate signed domain"),
        ("verifier.verify(approval.recipientId", "recipient approval is verified using the recipient identity"),
        ("MAX_APPROVAL_LIFETIME_MS", "recipient approval validity is bounded"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/PrivateFileGrantPersistence.kt": [
        ("class FilePrivateFileGrantPersistence", "versioned private-file grant persistence exists"),
        ("$STORE_PREFIX-$groupId", "grant blobs use a distinct namespace for each group"),
        ("require(count in 0..maxEntries)", "grant store read is bounded and fail closed"),
        ("if (old == null && rows.size >= maxEntries) return false", "grant store enforces configured capacity"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/FileRevocationPersistence.kt": [
        ("if (rows.size >= maxRows) return false", "durable revocation rows cannot exceed configured capacity"),
    ],
    "roadmap-scaffold/P1/DATA-01/files/DurableRevocationQueue.kt": [
        ("init { require(maxBatch in 1..128) }", "revocation delivery batches are bounded"),
        ("snapshot.signature.size > MAX_SIGNATURE_BYTES", "revocation signatures are bounded before verification and persistence"),
    ],
    "roadmap-scaffold/P1/NET-03/queue/EncryptedIpRetryQueue.kt": [
        ("interface DurableIpRetryStore", "durable VPN retry store contract exists"),
        ("class GroupScopedEncryptedIpRetryStore", "VPN retry state uses the encrypted group-scoped blob adapter"),
        ("MAX_PENDING_PACKETS = 32", "VPN retry queue capacity is bounded"),
        ("MAX_PENDING_AGE_MS = 15_000L", "VPN retry queue age is bounded"),
        ("MAX_ENCODED_BYTES = 64 * 1024", "aggregate VPN retry blob size is bounded"),
        ("invalid_blob", "corrupt VPN retry state fails closed"),
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt": [
        ("private val retryQueueStore: DurableIpRetryStore? = null", "router accepts injected durable retry storage"),
        ("retryQueueStore?.let", "router restores durable packets at start"),
        ("persistPendingPackets(pendingPackets.values + pending, now)", "initial packet is committed before network dispatch"),
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshIpPacketRouterTest.kt": [
        ("encryptedRetryQueueRestoresAfterRouterRestartAndCommitsAckRemoval", "router process-restart recovery test source exists"),
    ],
    "roadmap-scaffold/P1/NET-03/tests/EncryptedIpRetryQueueTest.kt": [
        ("corruptBlobFailsClosedInsteadOfBecomingAnEmptyQueue", "retry queue corruption test"),
        ("expiredPacketsArePrunedAndTheCleanSnapshotIsCommitted", "expired retry cleanup is persisted"),
    ],
    "roadmap-scaffold/P1/QA-01/tests/OfflineJvmHarness.md": [
        ("Pure JVM roadmap tests: 109 passed, 0 failed", "offline JVM harness has recorded scoped v17 test evidence"),
        ("compile-only shims", "test shim limitations are documented"),
        ("not an Android Gradle build", "Android build boundary is explicit"),
    ],
}
for relative, checks in source_checks.items():
    path = ROOT / relative
    content = path.read_text(encoding="utf-8") if path.is_file() else ""
    for snippet, description in checks:
        if snippet not in content:
            missing.append(f"missing invariant: {description} in {relative}")
            print(f"MISSING  invariant: {description}")
        else:
            print(f"OK       invariant: {description}")

# Every library instance must be bound to an explicit group identity. A legacy one-argument
# construction would reintroduce cross-group catalogue/blob sharing.
for source_path in sorted((ROOT / "mobile/app/src").rglob("*.kt")):
    source_text = source_path.read_text(encoding="utf-8")
    if re.search(r"MeshOfflineLibrary\(\s*(?:this|context)\s*\)", source_text):
        missing.append(f"unscoped MeshOfflineLibrary constructor in {source_path.relative_to(ROOT)}")
        print(f"MISSING  invariant: scoped library constructor in {source_path.relative_to(ROOT)}")
    elif "MeshOfflineLibrary(" in source_text:
        print(f"OK       invariant: explicit library group selection in {source_path.relative_to(ROOT)}")

# Missing binary/toolchain artifacts are reported, never synthesized.
optional = [
    "mobile/gradle/wrapper/gradle-wrapper.jar",
    "mobile/gradlew",
    "mobile/gradlew.bat",
    "package-lock.json",
    "solana/Cargo.lock",
]
for item in optional:
    print(f"{'PRESENT ' if (ROOT / item).exists() else 'ABSENT  '} {item}")

import subprocess
integration_check = subprocess.run([sys.executable, str(ROOT / "tools/verify_private_file_integration.py")], cwd=ROOT)
if integration_check.returncode != 0:
    missing.append("private-file active source integration check failed")

if missing:
    print(f"FAIL: {len(missing)} required source/configuration problem(s).")
    sys.exit(1)
print("PASS: required source structure and text-based configuration checks passed.")
print("NOTE: this is not a compiler, Android SDK, dependency-cache, or device-test result.")
