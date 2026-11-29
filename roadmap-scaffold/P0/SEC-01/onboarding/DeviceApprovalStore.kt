package com.meshnet.app.roadmap


enum class DeviceTrustState { PENDING, APPROVED, REVOKED }
data class DeviceApproval(val deviceId: String, val keyFingerprint: String, val state: DeviceTrustState, val approvedAt: Long?, val revokedAt: Long?, val generation: Long)
interface DeviceApprovalPersistence {
    fun get(deviceId: String): DeviceApproval?
    fun putIfGenerationMatches(record: DeviceApproval, expectedGeneration: Long?): Boolean
    fun delete(deviceId: String): Boolean = false
}
class DeviceApprovalStore(private val persistence: DeviceApprovalPersistence) {
    fun get(deviceId: String) = persistence.get(deviceId)
    fun approve(deviceId: String, fingerprint: String, ownerApproved: Boolean, now: Long): Boolean {
        if (!ownerApproved || !RoadmapPrimitives.isIdentifier(deviceId, 64) || !RoadmapPrimitives.isSha256(fingerprint)) return false
        val old = persistence.get(deviceId)
        if (old?.state == DeviceTrustState.REVOKED && old.keyFingerprint == fingerprint) return false
        val next = DeviceApproval(deviceId, fingerprint, DeviceTrustState.APPROVED, now, null, (old?.generation ?: 0) + 1)
        return persistence.putIfGenerationMatches(next, old?.generation)
    }

    /** Removes only the local group-approval cache after the control plane revokes membership.
     * This is deliberately not a device-global REVOKED state; a later owner re-approval may
     * approve the same key again. DeviceRevocation remains the separate device-wide protocol.
     */
    fun forgetAfterGroupRemoval(deviceId: String): Boolean =
        RoadmapPrimitives.isIdentifier(deviceId, 64) && persistence.delete(deviceId)
}
