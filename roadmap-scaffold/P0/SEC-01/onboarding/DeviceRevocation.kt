package com.meshnet.app.roadmap

interface AtomicDeviceRevocationPersistence : DeviceApprovalPersistence {
    /** Approval revocation plus a signed per-recipient revocation event commit in one transaction. */
    fun revokeAndEnqueue(record: DeviceApproval, expectedGeneration: Long, requiredRecipients: Set<String>): Boolean
}

class DeviceRevocation(private val persistence: AtomicDeviceRevocationPersistence) {
    fun revoke(deviceId: String, now: Long, requiredRecipients: Set<String>): Boolean {
        val current = persistence.get(deviceId) ?: return false
        if (current.state != DeviceTrustState.APPROVED || now <= 0 || requiredRecipients.isEmpty() ||
            requiredRecipients.size > 256 || requiredRecipients.any { !RoadmapPrimitives.isIdentifier(it,64) }) return false
        val revoked = current.copy(state = DeviceTrustState.REVOKED, revokedAt = now, generation = current.generation + 1)
        return persistence.revokeAndEnqueue(revoked, current.generation, requiredRecipients)
    }
}
