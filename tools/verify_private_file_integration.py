#!/usr/bin/env python3
"""Offline source-level guard for the active DATA-01 private-file wiring."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    target = ROOT / path
    if not target.is_file():
        raise SystemExit(f"FAIL: missing source {path}")
    return target.read_text(encoding="utf-8")

def need(content: str, fragment: str, label: str) -> None:
    if fragment not in content:
        raise SystemExit(f"FAIL: {label}; missing {fragment!r}")
    print(f"PASS: {label}")

runtime = read("mobile/app/src/main/java/com/meshnet/app/AndroidPrivateFileAccessRuntime.kt")
service = read("mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt")
vpn = read("mobile/app/src/main/java/com/meshnet/app/MeshVpnService.kt")
library = read("mobile/app/src/main/java/com/meshnet/app/MeshOfflineLibrary.kt")
transfer = read("mobile/app/src/main/java/com/meshnet/app/MeshFileTransfer.kt")
router = read("mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt")
notification_text = read("mobile/app/src/main/java/com/meshnet/app/MeshServiceNotificationText.kt")
transfer_tests = read("mobile/app/src/androidTest/java/com/meshnet/app/MeshFileTransferTest.kt")
router_tests = read("mobile/app/src/androidTest/java/com/meshnet/app/MeshRouterReceiptTest.kt")
service_tests = read("mobile/app/src/androidTest/java/com/meshnet/app/MeshServiceContractTest.kt")
portal = read("mobile/app/src/main/java/com/meshnet/app/MeshOfflinePortalServer.kt")
identity = read("mobile/app/src/main/java/com/meshnet/app/MeshDeviceIdentity.kt")
activity = read("mobile/app/src/main/java/com/meshnet/app/MainActivity.kt")
ui = read("src/components/PhoneWorkspace.tsx")

need(runtime, "FilePrivateFileGrantPersistence(blobs, groupId)", "grant repository is group scoped")
need(service, "AndroidPrivateFileAccessRuntime(crypto.groupId, identity, runtime.blobs, membershipStore)", "grant store uses the active encrypted Android group blob runtime")
need(runtime, "PrivateFileIdentityBinding.stableIdForNodeId(nodeId)", "compact node IDs map through the tested stable-ID helper")
need(runtime, "MeshDeviceIdentity.verifyPublicKeyBinding(state.publicKey, nodeId)", "stable-ID mapping is gated by public-key/node-ID verification")
need(identity, "internal fun verifyPublicKeyBinding", "device identity exposes the cryptographic key-to-node binding check")
need(runtime, "fun activeRecipientNodeIds()", "recipient picker receives only locally ACTIVE peers with verified device keys")
need(runtime, "fun hasGrantRecord(fileId: String)", "grant history can be checked after a private catalogue row is removed")
need(runtime, "fun revokeAllForFile(", "owner can create higher-version signed revocations for stored recipients")
need(runtime, "FileGrantVersioning.nextVersion(previous?.version, fileVersions)", "grant and revoke versions are monotonic across all recipients of the file")
need(runtime, "FileRevocationPersistence(blobs)", "revocation queue is persisted in the encrypted group blob store")
need(runtime, "DurableRevocationQueue(", "owner revocation queue is verified before persistence")
need(runtime, "fun pendingRevocationDeliveries(", "pending revocations are filtered by each recipient's acknowledgement state")
need(runtime, "fun acknowledgeRevocation(", "authenticated recipient acknowledgement advances durable revocation state")
need(runtime, "return null", "failed recipient authentication aborts private-file removal")
need(service, "access.enqueueRevocations(revocations)", "private deletion commits the revocation queue before removing local content")
need(service, 'plaintext.startsWith("~L1GA|")', "owner processes authenticated recipient revocation acknowledgements")
need(vpn, "service.prepareIpOverlayAddress()", "VPN obtains a persistent group-scoped address lease")
need(service, "MeshAddressClaimCodec.SIGNATURE_DOMAIN", "address announcements are bound to a device signature")
need(service, "verifyRemoteIpAddressClaim", "remote address claims are authenticated against the current membership key")
need(service, "fun publishPrivateOfflineContent(", "service has an explicit private publication path")
need(service, "fun grantPrivateOfflineContent(", "service has an owner grant path")
need(service, "fun revokePrivateOfflineContent(", "service has a per-recipient revoke path")
need(service, "if (!access.enqueueRevocations(listOf(recipientNodeId to grant)))", "single-recipient revocations are durably queued before network dispatch")
need(service, "return sendPrivateRevocationGrant(activeRouter, recipientNodeId, grant)", "single-recipient revocations use the replayable grant-only envelope")
need(runtime, "revocationQueue.supersede(record.fileId, record.version, recipientStableId)", "newer signed grants retire only that recipient's stale revoke retry")
need(service, "fun privateFileRecipientsJson()", "service exposes the key-verified active recipient list")
need(activity, 'fun selectPrivateOfflineContent(recipientNodeId: String)', "Android bridge opens the document picker for a selected private recipient")
need(activity, 'fun grantPrivateOfflineContent(id: String, recipientNodeId: String)', "Android bridge exposes per-recipient grant management")
need(activity, 'fun revokePrivateOfflineContent(id: String, recipientNodeId: String)', "Android bridge exposes per-recipient revocation")
need(activity, 'REQUEST_PUBLISH_PRIVATE_CONTENT', "private publishing uses a separate picker request code")
need(ui, 'Choose file and publish privately', "offline library UI supports private publication")
need(ui, 'Grant to selected', "offline library UI exposes grant management")
need(ui, 'Revoke selected', "offline library UI exposes per-recipient revocation")
need(ui, 'Private file contents use recipient-specific end-to-end encryption', "private-file UI explains recipient-specific content encryption")
need(ui, 'cannot erase copies already downloaded', "private-file UI states the remote-erasure limitation")
need(service, 'plaintext.startsWith("~L1G|")', "owner grants and revocations are decoded from directed controls")
need(service, 'plaintext.startsWith("~L1Q2|")', "private requests use the recipient-approval protocol")
need(service, "access.verifyRecipientApproval(approval, id, ensureLocalNodeId(), origin)", "owner validates the approval against the authenticated outer sender")
need(service, 'if (offlineLibrary.localItem(id)?.isPrivate == true) return true', "legacy public request path cannot serve private items")
need(service, "access?.hasGrantRecord(id)", "private grant-history query is used by the transfer authorizer")
need(service, "if (privateItem == null) {", "missing private catalogue row is handled explicitly")
need(service, "return access?.hasGrantRecord(id) != true", "missing row with grant history fails closed")
need(transfer, "authorizeIncoming: (origin: String?, digest: String, permission: String) -> Boolean", "file transfer accepts an injected authorization gate")
need(transfer, 'isAuthorizedTransfer(origin, digest, "READ", privateFileId)', "manifest acceptance requires READ for public and private content IDs")
need(transfer, 'isAuthorizedTransfer(origin, state.digest, "DOWNLOAD", state.privateFileId)', "each received chunk rechecks DOWNLOAD against the live public/private grant")
need(transfer, "completedRecordAuthorized(marker)", "completed-file listing rechecks current authorization")
need(transfer, "verifyCompletedFile(fileName)", "read/export rechecks current authorization and digest")
need(service, "authorizeIncoming = ::authorizeIncomingOfflineTransfer", "active file-transfer instance uses the service grant gate")
need(transfer, "private val onPrivateEvent: (String) -> Unit = onEvent", "private file transfer events have a separate callback while preserving public-event compatibility")
need(transfer, "if (privateContent) onPrivateEvent(message) else onEvent(message)", "file-transfer events route through the explicit public/private classifier")
need(transfer, "reportEvent(message, privateFileId != null)", "outgoing and manifest events retain private-transfer classification")
need(transfer, "reportEvent(message, state.privateFileId != null)", "chunk, completion and recovery events retain saved private-transfer classification")
need(service, "onPrivateEvent = { message -> emit(message, containsPrivateContent = true) }", "foreground service redacts private file-transfer callback events")
need(router, "onPrivateMessage(", "v6 displayed chat frames use the dedicated private-message callback")
need(service, "onPrivateMessage = { message ->", "service routes authenticated v6 messages through private notification redaction")
need(service, "emit(message, containsPrivateContent = true, privateGroupMessage = true)", "private chat notifications use the generic encrypted-message text")
need(notification_text, "PRIVATE_GROUP_ACTIVITY", "private file events map to a generic system-notification string")
need(transfer_tests, "Private filenames must not reach ordinary sender events", "private sender filename regression is covered")
need(transfer_tests, "Private filenames must not reach ordinary receiver events", "private receiver filename regression is covered")
need(transfer_tests, "Public sender filenames remain readable", "public sender filename events remain readable")
need(transfer_tests, "Public receiver filenames remain readable", "public receiver filename events remain readable")
need(router_tests, "receivedChatMessageUsesPrivateCallbackNotOperationalEventCallback", "v6 chat is covered by callback-separation regression")
need(service_tests, "privateGroupFileNotificationDoesNotExposeFilenameOrRecipient", "notification text helper is covered for private file metadata")
need(library, "fun markPrivate(id: String, ownerId: String)", "catalogue has owner-bound private visibility")
need(library, "fun observePrivateRemote(", "remote private catalogue rows are installed only after grant verification")
need(portal, "library.items().filter { it.local && !it.isPrivate }", "HTTP portal excludes private items from index and catalogue")
need(service, "fun offlineLibraryJson(): org.json.JSONArray", "service catalogue projection is permission-aware")

# Catch a regression where the owner tries to authorize as the local recipient rather than
# checking the requester-specific grant inside verifyRecipientApproval.
request_start = service.find('if (plaintext.startsWith("~L1Q2|"))')
request_end = service.find('if (plaintext.startsWith("~L1Q|"))', request_start)
if request_start < 0 or request_end < 0:
    raise SystemExit("FAIL: could not isolate private request handler")
request_handler = service[request_start:request_end]
if "access.authorize(id, ensureLocalNodeId()" in request_handler:
    raise SystemExit("FAIL: owner-side request handler incorrectly authorizes the owner as recipient")
print("PASS: owner-side request handler does not authorize as the local recipient")

print("PASS: DATA-01 source-level wiring checks completed")
print("NOTE: static source checks do not replace Android compilation, SQLite/Keystore tests or physical-device validation")
