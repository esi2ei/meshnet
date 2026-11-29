package com.meshnet.app.roadmap


class EncryptedMembershipDatabase(private val keys: KeystoreBackedDatabaseKey, private val cipherFactory: (javax.crypto.SecretKey) -> AuthenticatedBlobCipher?, private val blobs: AtomicBlobPersistence) {
    fun write(groupId: String, plaintext: ByteArray): Boolean {
        val key = keys.requireKey("meshnet-membership-db") ?: return false
        val cipher = cipherFactory(key) ?: return false
        val encrypted = cipher.encrypt(plaintext, groupId.toByteArray()) ?: return false
        return RoadmapPrimitives.isSha256(groupId) && blobs.writeAtomically(groupId, encrypted)
    }
    fun read(groupId: String): ByteArray? {
        if (!RoadmapPrimitives.isSha256(groupId)) return null
        val key = keys.requireKey("meshnet-membership-db") ?: return null
        val cipher = cipherFactory(key) ?: return null
        return blobs.read(groupId)?.let { cipher.decrypt(it, groupId.toByteArray()) }
    }
}
