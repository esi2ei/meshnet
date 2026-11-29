package com.meshnet.app.roadmap

import java.security.MessageDigest

/**
 * Bridges MeshNet's compact authenticated node ID to the fixed-width identity fields used by
 * the private-file grant contract. Callers must validate the public-key/node-ID binding first.
 */
object PrivateFileIdentityBinding {
    private val NODE_ID = Regex("[A-Za-z0-9_-]{20,32}")
    private val PUBLIC_KEY = Regex("[A-Za-z0-9_-]{80,256}")
    private val SHA256 = Regex("[a-f0-9]{64}")

    @JvmStatic
    fun stableIdForNodeId(nodeId: String): String {
        require(NODE_ID.matches(nodeId)) { "Invalid MeshNet node ID" }
        return sha256(nodeId.toByteArray(Charsets.UTF_8))
    }

    @JvmStatic
    fun keyFingerprintForPublicKey(publicKey: String): String {
        require(PUBLIC_KEY.matches(publicKey)) { "Invalid encoded MeshNet public key" }
        return sha256(publicKey.toByteArray(Charsets.UTF_8))
    }

    @JvmStatic
    fun isStableId(value: String): Boolean = SHA256.matches(value)

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
