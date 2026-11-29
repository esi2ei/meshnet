package com.meshnet.app.roadmap


data class GroupKeyEnvelope(val groupId: String, val epoch: Long, val recipientId: String, val recipientKeyFingerprint: String, val ciphertext: ByteArray)
fun interface GroupKeyEnvelopeCipher { fun wrap(recipientId: String, recipientPublicKey: ByteArray, groupKey: ByteArray, context: ByteArray): ByteArray? }

class GroupKeyDistribution(private val cipher: GroupKeyEnvelopeCipher?) {
    fun distribute(groupId: String, epoch: Long, recipientId: String, fingerprint: String, publicKey: ByteArray, groupKey: ByteArray): GroupKeyEnvelope? {
        if (cipher == null || !RoadmapPrimitives.isSha256(groupId) || epoch <= 0 || !RoadmapPrimitives.isIdentifier(recipientId, 64) ||
            !RoadmapPrimitives.isSha256(fingerprint) || publicKey.isEmpty() || groupKey.size != 32) return null
        val context = "$groupId\u0000$epoch\u0000$recipientId\u0000$fingerprint".toByteArray()
        val wrapped = cipher.wrap(recipientId, publicKey, groupKey, context) ?: return null
        if (wrapped.isEmpty()) return null
        return GroupKeyEnvelope(groupId, epoch, recipientId, fingerprint, wrapped)
    }
}
