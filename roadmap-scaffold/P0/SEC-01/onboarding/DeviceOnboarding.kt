package com.meshnet.app.roadmap


data class EnrollmentRequest(val deviceId: String, val publicKey: ByteArray, val challenge: ByteArray, val requestedAt: Long)
fun interface OwnerApprovalVerifier { fun verify(request: EnrollmentRequest, ownerSignature: ByteArray): Boolean }
class DeviceOnboarding(private val approvals: DeviceApprovalStore, private val ownerVerifier: OwnerApprovalVerifier) {
    fun approve(request: EnrollmentRequest, ownerSignature: ByteArray, now: Long): Boolean {
        if (!RoadmapPrimitives.isIdentifier(request.deviceId, 64) || request.publicKey.isEmpty() || request.challenge.size < 16 ||
            request.requestedAt > now + 5 * 60_000L || now - request.requestedAt > 10 * 60_000L) return false
        if (!ownerVerifier.verify(request, ownerSignature)) return false
        val fingerprint = FingerprintVerification.fingerprint(request.publicKey) ?: return false
        return approvals.approve(request.deviceId, fingerprint, true, now)
    }
}
