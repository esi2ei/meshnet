package com.meshnet.app.roadmap


class EncryptedDeliveryStore(private val cipher: AuthenticatedBlobCipher?, private val persistence: AtomicBlobPersistence) {
    fun put(messageId: String, value: ByteArray): Boolean {
        if (cipher == null || !RoadmapPrimitives.isIdentifier(messageId, 64) || value.isEmpty()) return false
        val encrypted = cipher.encrypt(value, "meshnet-delivery-v1:$messageId".toByteArray()) ?: return false
        return persistence.writeAtomically(messageId, encrypted)
    }
    fun get(messageId: String): ByteArray? {
        if (cipher == null || !RoadmapPrimitives.isIdentifier(messageId, 64)) return null
        return persistence.read(messageId)?.let { cipher.decrypt(it, "meshnet-delivery-v1:$messageId".toByteArray()) }
    }
}
