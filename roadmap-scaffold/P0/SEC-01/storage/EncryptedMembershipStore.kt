package com.meshnet.app.roadmap


interface AuthenticatedBlobCipher { fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray?; fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray? }
interface AtomicBlobPersistence { fun read(key: String): ByteArray?; fun writeAtomically(key: String, value: ByteArray): Boolean; fun delete(key: String): Boolean; fun exists(key: String): Boolean = read(key) != null }

/** Marker: values are authenticated-encrypted and bound to a logical namespace before durable storage. */
interface EncryptedRoadmapBlobPersistence : AtomicBlobPersistence

class EncryptedMembershipStore(private val cipher: AuthenticatedBlobCipher?, private val persistence: AtomicBlobPersistence) {
    fun put(groupId: String, value: ByteArray): Boolean {
        if (cipher == null || !RoadmapPrimitives.isSha256(groupId) || value.isEmpty()) return false
        val encrypted = cipher.encrypt(value, "meshnet-membership-v1:$groupId".toByteArray()) ?: return false
        return persistence.writeAtomically(groupId, encrypted)
    }
    fun get(groupId: String): ByteArray? {
        if (cipher == null || !RoadmapPrimitives.isSha256(groupId)) return null
        val stored = persistence.read(groupId) ?: return null
        return cipher.decrypt(stored, "meshnet-membership-v1:$groupId".toByteArray())
    }
}
