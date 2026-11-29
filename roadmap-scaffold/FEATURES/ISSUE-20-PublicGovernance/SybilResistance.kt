package com.meshnet.app.roadmap


fun interface OwnerDeviceApprovalVerifier {
    fun verify(ownerId: String, deviceFingerprint: String, approvalRecord: ByteArray): Boolean
}

object SybilResistance {
    /** A caller-provided fingerprint set cannot establish owner approval. */
    @Deprecated("Use eligibleIdentitiesVerified with an owner-signed approval verifier")
    fun eligibleIdentities(deviceFingerprints: Set<String>, ownerApproved: Set<String>, maxDevicesPerOwner: Int): Boolean = false

    fun eligibleIdentitiesVerified(
        ownerId: String,
        deviceFingerprints: Set<String>,
        approvals: Map<String, ByteArray>,
        maxDevicesPerOwner: Int,
        verifier: OwnerDeviceApprovalVerifier
    ): Boolean {
        if (!RoadmapPrimitives.isIdentifier(ownerId, 64) || maxDevicesPerOwner !in 1..10 ||
            deviceFingerprints.isEmpty() || deviceFingerprints.size > maxDevicesPerOwner ||
            deviceFingerprints.any { !RoadmapPrimitives.isSha256(it) } ||
            approvals.keys != deviceFingerprints) return false
        return deviceFingerprints.all { fingerprint ->
            val approval = approvals[fingerprint] ?: return@all false
            approval.size in 1..4096 && runCatching {
                verifier.verify(ownerId, fingerprint, approval)
            }.getOrDefault(false)
        }
    }
}
