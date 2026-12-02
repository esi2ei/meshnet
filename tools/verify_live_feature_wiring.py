#!/usr/bin/env python3
"""Static source guards for roadmap features wired into live app entry points."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks = {
    "mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt": [
        "fun createEphemeralFrame(",
        "fun authenticateEphemeralHandshake(",
        "frame.destination != nodeId",
        "frame.ttl != MeshFrame.MAX_TTL",
        "plaintext != expectedPayload",
        "identity == null || !MeshDeviceIdentity.verify(frame, plaintext)",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt": [
        "requireActiveLocalMessageMember()",
        "GroupAclAndDirectAcl.allowed(",
        "MessageAction.SEND",
        "activeRouter.sendMessage(message)",
        "activeRouter.sendMessageTo(destinationNodeId, message, notify = false)",
        "offlineWallet.recordOutgoing(voucher)",
        "fun exportPublicDeviceIdentity(passphrase: CharArray)",
        "DeviceExportAndRecovery(",
        "PassphraseAesGcmRecoveryBundleProtector()",
        "AuthorizedSearch.allowed(request)",
        "QuotaExpiryAndBackup.canStore(quota, incomingBytes, now)",
        "onAuthenticatedControlPayload = ::acceptAuthenticatedRouteAdvertisement",
        "private var wifiLanTransport: MeshWifiLanTransport? = null",
        "wifiLanTransport = MeshWifiLanTransport(",
        "router?.createEphemeralFrame(payload, destination = remoteNodeId, ttl = MeshFrame.MAX_TTL)",
        'router?.authenticateEphemeralHandshake(frame, "LAN/$peer", expectedPayload) == true',
        "MeshWifiLanPolicy.mayAdmitLanHandshake(member.status, keyBound)",
        '0 -> frame.kind == MeshFrame.KIND_EPHEMERAL && plaintext.startsWith("~GM2|")',
        "MeshWifiLanHandshake.REQUEST_PREFIX",
        "MeshWifiLanHandshake.RESPONSE_PREFIX",
        'router?.receive(payload, "LAN/$peer") == true',
        "wifiLanTransport?.sendToPeers(frame)",
        "wifiLanTransport?.sendToPeer(frame, address)",
        "wifiLanTransport?.stop()",
        "fun startLocalOnlyHotspot(onReady: (String, String) -> Unit)",
        "manager.startLocalOnlyHotspot(",
        "reservation.softApConfiguration",
        "MeshLocalHotspotPolicy.hasProtectedCredentials(credentials.first, credentials.second)",
        "fun stopLocalOnlyHotspot()",
        "private fun stopMesh() {\n        // A local-only hotspot owns an Android reservation independent of the mesh sockets.\n        // Release it on every normal/partial shutdown, including group switches and service stop.\n        stopLocalOnlyHotspot()",
        '"Wi-Fi LAN" -> "LAN"',
        "AuthenticatedRouteAdvertisementCodec.verify(activeMember.publicKey, route)",
        "authenticatedRouteControl?.accept(route, nodeId)",
        "RouteSequenceWatermarkStore",
        "RECEIVED_ROUTE_SEQUENCE_PREFIX",
        "override fun recordSequence(origin: String, destination: String, sequence: Long): Boolean",
        "routeRegistry.observeAuthenticatedPath(nodeId, route.path, ingressPeer)",
        "sendEphemeral(encoded)",
        "DataExportAndRecovery.allowed(",
        "ExportPolicy(",
        "fun publishGroupPolicyCommand(kindName: String, targetId: String, payload: String): Boolean",
        "SignedGroupPolicyCommand.create(",
        "groupPolicyJournal?.append(command)",
        "roadmapDeliveryRuntime?.broadcastPolicyCommand(command.encode())",
        "command.verify(outerOrigin, groupId)",
    ],
    "mobile/app/src/main/AndroidManifest.xml": [
        'android:name="android.permission.CHANGE_WIFI_STATE"',
        'android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE"',
        'android:name="android.permission.NEARBY_WIFI_DEVICES"',
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshLocalHotspotPolicy.kt": [
        "internal object MeshLocalHotspotPolicy",
        "ssid.isNotBlank() && passphrase.length in 8..63",
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshLocalHotspotPolicyTest.kt": [
        "acceptsOnlyNamedWpaProtectedHotspots",
        'assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", ""))',
        'assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", "1234567"))',
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshWifiLanTransport.kt": [
        "private val createHandshakeFrame: (String, String) -> ByteArray?",
        "private val authenticateHandshake: (String, ByteArray, String) -> Boolean",
        "pendingSockets.add(socket)",
        "val requestPayload = MeshWifiLanHandshake.REQUEST_PREFIX + nonceToken",
        "val handshake = createHandshakeFrame(remoteNodeId, requestPayload)",
        "SecureRandom().nextBytes(nonce)",
        "output.write(HANDSHAKE_MAGIC)",
        "challengeInput.readFully(nonce)",
        "val responsePayload = MeshWifiLanHandshake.RESPONSE_PREFIX + nonceToken",
        "writeFrame(socket, handshake)",
        "output.write(frame)",
        "if (!authenticateHandshake(address, frame, expectedPayload))",
        "if (!registerSocket(socket))",
        "if (outboundNodeId == null)",
        "val response = createHandshakeFrame(remoteNodeId, responseText)",
        "MeshWifiLanHandshake.REQUEST_PREFIX",
        "MeshWifiLanHandshake.RESPONSE_PREFIX",
        "writeFrame(socket, response)",
        "private fun writeFrame(socket: Socket, frame: ByteArray)",
        "private fun reservePendingSocket(socket: Socket)",
        "var pendingReserved = false",
        "if (!reservePendingSocket(socket))",
        "startReader(socket, remoteNodeId, responsePayload, pendingReserved = true)",
        "val requestPayload = MeshWifiLanHandshake.REQUEST_PREFIX + nonceToken",
        "val responsePayload = MeshWifiLanHandshake.RESPONSE_PREFIX + nonceToken",
        "private const val HANDSHAKE_NONCE_BYTES = 16",
        "SecureRandom().nextBytes(nonce)",
        "challengeInput.readFully(nonce)",
        "output.write(HANDSHAKE_MAGIC)",
        "sockets.size + pendingSockets.size < MeshSocketPolicy.MAX_ACTIVE_CONNECTIONS",
        "pending.forEach { socket -> runCatching { socket.close() } }",
        "fun mayAdmitLanHandshake(memberStatus: String?, keyBound: Boolean): Boolean",
        'memberStatus == "ACTIVE" && keyBound',
        "class MeshWifiLanTransport(",
        "Android NSD (DNS-SD/mDNS)",
        'private const val SERVICE_TYPE = "_meshnet._tcp."',
        "manager.registerService(advertisedService, NsdManager.PROTOCOL_DNS_SD, registration)",
        "manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)",
        "acquireMulticastLock()",
        'createMulticastLock("meshnet-wifi-lan-nsd")',
        "private fun releaseMulticastLock()",
        "releaseMulticastLock()",
        "manager.resolveService(discovered",
        "remoteAddress == null || !MeshWifiLanPolicy.isLocalAddress(remoteAddress)",
        "MeshWifiLanPolicy.shouldInitiateConnection(localNodeId, remoteNodeId)",
        "MeshWifiLanPolicy.canStartConnectionAttempt(running.get(), connecting.size)",
        "private val onPayload: (String, ByteArray) -> Boolean",
        "if (!onPayload(address, frame))",
        "socket.soTimeout = HANDSHAKE_TIMEOUT_MS",
        "socket.soTimeout = 0",
        "MeshWifiLanPolicy.isLocalAddress(host)",
        "MeshSocketPolicy.MAX_ACTIVE_CONNECTIONS",
        "MeshSocketPolicy.configure(socket)",
        "input.readInt()",
        "output.writeInt(frame.size)",
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshRouterReceiptTest.kt": [
        "lanHandshakeRequiresSignedTargetedEphemeralFrameAndAuthorizedMembership",
        "val wrongChallenge = sender.createEphemeralFrame(",
        "val response = receiver.createEphemeralFrame(responsePayload, destination = senderIdentity.nodeId, ttl = MeshFrame.MAX_TTL)",
        'assertFalse(nonMember.authenticateEphemeralHandshake(valid, "LAN/192.168.43.2", requestPayload))',
    ],
    "mobile/app/src/androidTest/java/com/meshnet/app/MeshWifiLanTransportTest.kt": [
        "onlyOneDeviceInitiatesTheSamePeerConnection",
        "doesNotConnectToItselfOrAnInvalidDiscoveryIdentity",
        "rejectsPublicAndLoopbackAddressesFromUntrustedDiscoveryRecords",
        "acceptsTheUrlSafeNodeIdAlphabetUsedByDeviceFingerprints",
        "lanHandshakeAdmissionRequiresAnActiveKeyBoundMember",
        "boundsConcurrentOutboundConnectionAttempts",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshOfflineWalletStore.kt": [
        "fun configureDailyBudget(",
        "fun budgetStatus(",
        "BudgetCapsAlertsAndRecovery.maySpend(",
        "putLong(KEY_SPENT_TODAY, nextSpent)",
        "KEY_BUDGET_ENABLED",
        "clockRollbackDetected",
        "private val BUDGET_LOCK = Any()",
        "synchronized(BUDGET_LOCK)",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MainActivity.kt": [
        '"offlineWalletBudget"',
        "fun setOfflineWalletBudget(",
        "offlineWalletStore.configureDailyBudget(",
        "fun exportPublicDeviceIdentity()",
        "promptPublicDeviceIdentityExport()",
        "REQUEST_EXPORT_DEVICE_IDENTITY",
        "fun publishGroupPolicyCommand(kind: String, targetId: String, payload: String): Boolean",
        "fun retryGroupPolicyCommand(commandId: String): Boolean",
        "fun startLocalOnlyHotspot()",
        "showLocalHotspotCredentials(ssid, passphrase)",
        "fun stopLocalOnlyHotspot()",
        '.put("groupPolicyJournalStatus"',
    ],
    "src/components/PhoneWorkspace.tsx": [
        "offlineWalletBudget:",
        "setOfflineWalletBudget:",
        "native?.setOfflineWalletBudget(true",
        "native?.setOfflineWalletBudget(false",
        "publishGroupPolicyCommand:",
        "retryGroupPolicyCommand:",
        "startLocalOnlyHotspot: () => void;",
        "stopLocalOnlyHotspot: () => void;",
        "native?.startLocalOnlyHotspot()",
        "native?.stopLocalOnlyHotspot()",
        "Start local-only hotspot",
        "A local-only hotspot lets nearby devices join this mesh without a router",
        "Signed group governance journal",
        "runtime.groupPolicyJournalStatus.rows.map",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-25-OfflineWallet/WalletBudgetPolicyTest.kt": [
        "spendingCannotCrossDailyCap",
        "alertUsesConfiguredPercentageWithoutOverflow",
        "invalidBudgetAndNonPositiveSpendFailClosed",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-18-DeviceTrust/DeviceExportAndRecoveryTest.kt": [
        "publicIdentityProofIsEncryptedAndAuthenticatesOnDecryption",
        "wrongPassphraseAndTamperedCiphertextFailClosed",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-17-MultiHopDiscovery/LoopAndAbuseTests.kt": [
        "signedRouteCodecRoundTripsAndBindsFingerprint",
        "malformedAndOverlongRouteAdvertisementIsRejected",
        "replayWatermarkSurvivesControlPlaneRestart",
        "failedReplayWatermarkCommitRejectsRoute",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshRouteRegistry.kt": [
        "authenticatedCandidates",
        "fun observeAuthenticatedPath(",
        "fun authenticatedPathsForAdvertisement(",
        "fun removePeer(peer: String)",
        "refreshAuthenticatedBest(destination)",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-20-PublicGovernance/SignedGroupPolicyCommand.kt": [
        "enum class GroupPolicyCommandKind",
        "MeshDeviceIdentity.verifyDetachedBytes",
        "V7TransferKind.POLICY",
        "fun verify(outerOrigin",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-20-PublicGovernance/SignedGroupPolicyJournal.kt": [
        "class SignedGroupPolicyJournal(",
        "persistence.writeAtomically(key, committed)",
        "duplicate.encode().contentEquals(encoded)",
    ],
    "roadmap-scaffold/FEATURES/ISSUE-18-DeviceTrust/PassphraseAesGcmRecoveryBundleProtector.kt": [
        "PBKDF2WithHmacSHA256",
        "AES/GCM/NoPadding",
        "GCMParameterSpec",
        "fun unprotect(",
    ],
    "infra/control-plane/server.py": [
        "def verify_detached_device_signature(",
        "def _redeem_recovery_grant(",
        "def _revoke_owned_device(",
        "def _sybil_readiness(",
        "def _create_relay_offer(",
        "def _allocate_gateway_capacity(",
        "def _record_settlement_consent(",
        "def _record_receiver_usage(",
        "def _create_dispute_evidence(",
        "def _replace_arbitration_round(",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MeshControlPlaneClient.kt": [
        "fun sybilReadiness(groupId: String)",
        "fun createDeviceRecoveryGrant(",
        "fun redeemDeviceRecovery(",
        "fun revokeOwnedDevice(",
        "fun createRelayOffer(",
        "fun publishGatewayCapacity(",
        "fun recordSettlementConsent(",
        "fun recordReceiverUsage(",
        "fun createDisputeEvidence(",
        "fun replaceArbitrationRound(",
    ],
    "mobile/app/src/main/java/com/meshnet/app/MainActivity.kt": [
        "private fun requireNativeConfirmation(",
        "fun createDeviceRecoveryCode(): String = requireNativeConfirmation(",
        "fun approveOwnedDevice(deviceId: String, fingerprint: String): String = requireNativeConfirmation(",
        "fun revokeOwnedDevice(deviceId: String): String = requireNativeConfirmation(",
        "fun createSignedRelayOffer(maxBytes: Long, legalPolicyVersion: String): String = requireNativeConfirmation(",
        "fun recordBilateralSettlementConsent(",
        "fun submitSignedDisputeAppeal(",
    ],
}
contents = {}
assertions = 0
for relative, needles in checks.items():
    path = ROOT / relative
    if not path.is_file():
        raise SystemExit(f"FAIL: missing live integration source: {relative}")
    content = path.read_text(encoding="utf-8")
    contents[relative] = content
    missing = [needle for needle in needles if needle not in content]
    if missing:
        raise SystemExit(f"FAIL: {relative} is missing live wiring: {missing}")
    assertions += len(needles)

service = contents["mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt"]
for token in (
    "fun sybilReadinessJson()",
    "fun createDeviceRecoveryCode()",
    "fun redeemDeviceRecoveryCode(",
    "fun revokeOwnedDevice(",
    "fun pendingDeviceRevocationsJson()",
    "fun createSignedRelayOffer(",
    "fun publishSignedGatewayCapacity(",
    "fun recordBilateralSettlementConsent(",
    "fun recordSignedReceiverUsage(",
    "fun uploadEncryptedDisputeEvidence(",
    "fun submitSignedDisputeAppeal(",
    "fun replaceTimedOutArbitrationRound(",
):
    if token not in service:
        raise SystemExit(f"FAIL: Android service does not expose {token}")
    assertions += 1

activity = contents["mobile/app/src/main/java/com/meshnet/app/MainActivity.kt"]
recovery_start = activity.index("fun createDeviceRecoveryCode(): String")
recovery_end = activity.find("\n        @JavascriptInterface", recovery_start)
recovery_body = activity[recovery_start:recovery_end if recovery_end >= 0 else len(activity)]
if "requireNativeConfirmation(" not in recovery_body or 'put("code"' in recovery_body:
    raise SystemExit("FAIL: one-time recovery secret must be displayed only by native UI, never returned to WebView")
assertions += 2

bridge = contents["src/components/PhoneWorkspace.tsx"]
for heading in (
    "Root-device identity, recovery and global revocation",
    "Signed relay offers and multi-gateway capacity",
    "Bilateral settlement and chain-finalized wallet reconciliation",
    "Private dispute evidence, appeals and arbitration rounds",
):
    if heading not in bridge:
        raise SystemExit(f"FAIL: dashboard is missing roadmap workflow: {heading}")
    assertions += 1

service = contents["mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt"]
for function_name, dispatch in (
    ("fun sendMessage(message: String): Boolean", "return activeRouter.sendMessage(message)"),
    ("fun sendDirectMessage(destinationNodeId: String, message: String): Boolean", "activeRouter.sendMessageTo(destinationNodeId, message, notify = false)"),
):
    body_start = service.index(function_name)
    body_end = service.find("\n    fun ", body_start + len(function_name))
    body = service[body_start: body_end if body_end >= 0 else len(service)]
    acl_pos = body.find("GroupAclAndDirectAcl.allowed(")
    dispatch_pos = body.find(dispatch)
    if acl_pos < 0 or dispatch_pos < 0 or acl_pos >= dispatch_pos:
        raise SystemExit(f"FAIL: ACL is not evaluated before dispatch in {function_name}")
    assertions += 1

payment_start = service.index("fun sendOfflinePayment(recipientAddress: String, amountMinor: Long): Boolean")
payment_end = service.find("\n    @Synchronized", payment_start + 10)
payment_body = service[payment_start: payment_end if payment_end >= 0 else len(service)]
record_pos = payment_body.find("offlineWallet.recordOutgoing(voucher)")
radio_pos = payment_body.find("sendOfflineWalletEnvelope(")
if record_pos < 0 or radio_pos < 0 or record_pos >= radio_pos:
    raise SystemExit("FAIL: signed voucher budget/journal commit must precede radio enqueue")
assertions += 1

route_body_start = service.index("private fun acceptAuthenticatedRouteAdvertisement(")
route_body_end = service.find("\n    /**", route_body_start + 10)
route_body = service[route_body_start:route_body_end if route_body_end >= 0 else len(service)]
route_order = [route_body.find(token) for token in (
    "store.roster(groupId)", "verifyPublicKeyBinding(member.publicKey, outerOrigin)",
    "AuthenticatedRouteAdvertisementCodec.verify(member.publicKey, route)",
    "authenticatedRouteControl?.accept(route, nodeId)",
    "routeRegistry.observeAuthenticatedPath(nodeId, route.path, ingressPeer)"
)]
if any(position < 0 for position in route_order) or route_order != sorted(route_order):
    raise SystemExit("FAIL: route advertisements must pass active-roster key binding, signature, replay policy and registry in order")
assertions += 1

wallet = contents["mobile/app/src/main/java/com/meshnet/app/MeshOfflineWalletStore.kt"]
record_start = wallet.index("fun recordOutgoing(payload: String)")
record_end = wallet.find("\n    /**", record_start + 10)
record_body = wallet[record_start: record_end if record_end >= 0 else len(wallet)]
if record_body.find("BudgetCapsAlertsAndRecovery.maySpend(") > record_body.find("preferences.edit()"):
    raise SystemExit("FAIL: wallet cap check must happen before outgoing voucher persistence")
assertions += 1

route_codec = (ROOT / "roadmap-scaffold/FEATURES/ISSUE-17-MultiHopDiscovery/AuthenticatedRouteAdvertisementCodec.kt").read_text(encoding="utf-8")
if "path.size !in 2..8" not in route_codec or "MeshDeviceIdentity.verifyDetachedBytes" not in route_codec:
    raise SystemExit("FAIL: route advertisement codec must bound path length and verify device signatures")
assertions += 2

library = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshOfflineLibrary.kt").read_text(encoding="utf-8")
for method, commit in (("fun publish(", "temp.renameTo(dest)"), ("fun completeDownload(", "input.copyTo(output")):
    start = library.index(method)
    end = library.find("\n    fun ", start + len(method))
    body = library[start:end if end >= 0 else len(library)]
    quota_pos = body.find("requireQuota(")
    commit_pos = body.find(commit)
    if quota_pos < 0 or commit_pos < 0 or quota_pos > commit_pos:
        raise SystemExit(f"FAIL: storage quota is not enforced before commit in {method}")
    assertions += 1

backend = contents["infra/control-plane/server.py"]
if ('"required_recipients_json"' not in backend or
        'required_recipients = json.loads(event["required_recipients_json"])' not in backend or
        '"complete": bool(required_recipients) and pending == 0' not in backend):
    raise SystemExit("FAIL: revocation status must use the immutable recipient snapshot and fail closed on missing delivery rows")
if "'NO_RECIPIENTS'" not in bridge or "no peer ACK was expected" not in bridge:
    raise SystemExit("FAIL: dashboard must distinguish revocations with no required peer recipients")

control_client = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshControlPlaneClient.kt").read_text(encoding="utf-8")
for relative, content, token in (
    ("MeshControlPlaneClient.kt", control_client, "fun ownedDeviceRevocations()"),
    ("MeshForegroundService.kt", service, "fun ownedDeviceRevocationsJson()"),
    ("MainActivity.kt", activity, "fun ownedDeviceRevocations(): String"),
    ("PhoneWorkspace.tsx", bridge, "Refresh global revocation status"),
):
    if token not in content:
        raise SystemExit(f"FAIL: owner-visible revocation ACK status is not wired in {relative}")
    assertions += 1

print(f"PASS: {assertions} live-feature source wiring assertions across {len(checks)} files")
