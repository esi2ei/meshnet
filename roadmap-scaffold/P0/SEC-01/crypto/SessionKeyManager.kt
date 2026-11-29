package com.meshnet.app.roadmap


/** Adapter contract for a maintained, independently reviewed session protocol. No custom ratchet is embedded here. */
interface ReviewedSessionProtocol {
    fun establish(peerId: String, authenticatedIdentity: ByteArray): Boolean
    fun encrypt(peerId: String, plaintext: ByteArray, associatedData: ByteArray): ByteArray?
    fun decrypt(peerId: String, ciphertext: ByteArray, associatedData: ByteArray): ByteArray?
    fun rotate(peerId: String): Boolean
    fun forget(peerId: String)
}

class SessionKeyManager(private val protocol: ReviewedSessionProtocol?) {
    fun establish(peerId: String, identity: ByteArray): Boolean =
        protocol != null && RoadmapPrimitives.isIdentifier(peerId, 64) && identity.isNotEmpty() && protocol.establish(peerId, identity)
    fun encrypt(peerId: String, plaintext: ByteArray, aad: ByteArray): ByteArray? =
        protocol?.takeIf { RoadmapPrimitives.isIdentifier(peerId, 64) && plaintext.isNotEmpty() }?.encrypt(peerId, plaintext, aad)
    fun decrypt(peerId: String, ciphertext: ByteArray, aad: ByteArray): ByteArray? =
        protocol?.takeIf { RoadmapPrimitives.isIdentifier(peerId, 64) && ciphertext.isNotEmpty() }?.decrypt(peerId, ciphertext, aad)
    fun rotate(peerId: String): Boolean = protocol?.rotate(peerId) ?: false
    fun forget(peerId: String) { protocol?.forget(peerId) }
    val isConfigured: Boolean get() = protocol != null
}
