package com.meshnet.app.roadmap


enum class DeviceTrustState { PENDING, APPROVED, REVOKED }
data class DeviceApproval(val deviceId: String, val keyFingerprint: String, val state: DeviceTrustState, val approvedAt: Long?, val revokedAt: Long?, val generation: Long)
interface DeviceApprovalPersistence { fun get(deviceId: String): DeviceApproval?; fun putIfGenerationMatches(record: DeviceApproval, expectedGeneration: Long?): Boolean }
class DeviceApprovalStore(private val persistence: DeviceApprovalPersistence) {
    fun get(deviceId: String) = persistence.get(deviceId)
    fun approve(deviceId: String, fingerprint: String, ownerApproved: Boolean, now: Long): Boolean {
        if (!ownerApproved || !RoadmapPrimitives.isIdentifier(deviceId, 64) || !RoadmapPrimitives.isSha256(fingerprint)) return false
        val old = persistence.get(deviceId)
        if (old?.state == DeviceTrustState.REVOKED && old.keyFingerprint == fingerprint) return false
        val next = DeviceApproval(deviceId, fingerprint, DeviceTrustState.APPROVED, now, null, (old?.generation ?: 0) + 1)
        return persistence.putIfGenerationMatches(next, old?.generation)
    }

    /**
     * Mirrors a group revocation that has already succeeded at the owner-authorized control plane.
     * This updates only the local cache; it does not replace the signed per-recipient revocation
     * outbox managed by DeviceRevocation.
     */
    fun applyExternallyVerifiedRevocation(deviceId: String, now: Long): Boolean {
        if (!RoadmapPrimitives.isIdentifier(deviceId, 64) || now <= 0L) return false
        val old = persistence.get(deviceId) ?: return false
        if (old.state == DeviceTrustState.REVOKED) return true
        if (old.state != DeviceTrustState.APPROVED || old.generation == Long.MAX_VALUE) return false
        val revoked = old.copy(
            state = DeviceTrustState.REVOKED,
            revokedAt = now,
            generation = old.generation + 1
        )
        return persistence.putIfGenerationMatches(revoked, old.generation)
    }
}
