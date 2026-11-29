package com.meshnet.app.roadmap


data class StorageQuota(val ownerId: String, val maxBytes: Long, val usedBytes: Long, val expiresAt: Long)
object QuotaExpiryAndBackup {
    fun canStore(quota: StorageQuota, incomingBytes: Long, now: Long): Boolean = RoadmapPrimitives.isIdentifier(quota.ownerId,64) && quota.maxBytes >= 0 && quota.usedBytes >= 0 && incomingBytes > 0 && quota.expiresAt > now && incomingBytes <= quota.maxBytes - quota.usedBytes
    fun backupAllowed(encrypted: Boolean, userApproved: Boolean, includesPrivateKeys: Boolean) = encrypted && userApproved && !includesPrivateKeys
}
