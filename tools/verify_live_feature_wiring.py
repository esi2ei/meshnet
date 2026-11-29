#!/usr/bin/env python3
"""Static source guards for roadmap features wired into live app entry points."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks = {
    "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt": [
        "requireActiveLocalMessageMember()",
        "GroupAclAndDirectAcl.allowed(",
        "MessageAction.SEND",
        "activeRouter.sendMessage(message)",
        "activeRouter.sendMessageTo(destinationNodeId, message)",
        "offlineWallet.recordOutgoing(voucher)",
        "fun exportPublicDeviceIdentity(passphrase: CharArray)",
        "DeviceExportAndRecovery(",
        "PassphraseAesGcmRecoveryBundleProtector()",
        "AuthorizedSearch.allowed(request)",
        "QuotaExpiryAndBackup.canStore(quota, incomingBytes, now)",
        "onAuthenticatedControlPayload = ::acceptAuthenticatedRouteAdvertisement",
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
        '.put("groupPolicyJournalStatus"',
    ],
    "src/components/PhoneWorkspace.tsx": [
        "offlineWalletBudget:",
        "setOfflineWalletBudget:",
        "native?.setOfflineWalletBudget(true",
        "native?.setOfflineWalletBudget(false",
        "publishGroupPolicyCommand:",
        "retryGroupPolicyCommand:",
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
for function_name, dispatch in (
    ("fun sendMessage(message: String): Boolean", "return activeRouter.sendMessage(message)"),
    ("fun sendDirectMessage(destinationNodeId: String, message: String): Boolean", "return activeRouter.sendMessageTo(destinationNodeId, message)"),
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

print(f"PASS: {assertions} live-feature source wiring assertions across {len(checks)} files")
