package com.meshnet.app.roadmap


import java.security.MessageDigest

object FingerprintVerification {
    fun fingerprint(publicKey: ByteArray): String? = if (publicKey.isEmpty() || publicKey.size > 4096) null else RoadmapPrimitives.sha256(publicKey)
    fun matches(expected: String, receivedKey: ByteArray): Boolean {
        val actual = fingerprint(receivedKey) ?: return false
        return RoadmapPrimitives.constantTimeEquals(expected.toByteArray(), actual.toByteArray())
    }
}
