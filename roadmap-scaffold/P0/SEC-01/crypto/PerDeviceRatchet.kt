package com.meshnet.app.roadmap


/** Thin policy wrapper; ratchet state and cryptographic steps belong to the approved protocol provider. */
class PerDeviceRatchet(private val sessions: SessionKeyManager) {
    fun encrypt(peerId: String, plaintext: ByteArray, context: ByteArray): ByteArray? = sessions.encrypt(peerId, plaintext, context)
    fun decrypt(peerId: String, ciphertext: ByteArray, context: ByteArray): ByteArray? = sessions.decrypt(peerId, ciphertext, context)
    fun advance(peerId: String): Boolean = sessions.rotate(peerId)
}
