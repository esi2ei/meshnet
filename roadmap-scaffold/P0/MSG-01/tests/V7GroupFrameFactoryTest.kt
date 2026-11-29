package com.meshnet.app.roadmap

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class V7GroupFrameFactoryTest {
    private class TestCipher : V7GroupPayloadCipher {
        private val key = SecretKeySpec(ByteArray(32) { (it * 3 + 7).toByte() }, "AES")
        override fun encrypt(nonce: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray? = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce)); updateAAD(associatedData); doFinal(plaintext)
            }
        }.getOrNull()
        override fun decrypt(nonce: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray? = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce)); updateAAD(associatedData); doFinal(ciphertext)
            }
        }.getOrNull()
    }

    private fun digestBytes(bytes: ByteArray): ByteArray = RoadmapPrimitives.sha256(bytes)
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun frameRoundTripsAndPayloadDecryptsWithTheExactAad() {
        val now = System.currentTimeMillis()
        val cipher = TestCipher()
        val signer = V7FrameSigner { _, transcript -> digestBytes(transcript) }
        val factory = V7GroupFrameFactory(signer, cipher, SecureRandom()) { now }
        val payload = "MeshNet v7 encrypted body".toByteArray()
        val frame = requireNotNull(factory.create(
            "message_001", RoadmapPrimitives.sha256("group".toByteArray()), "origin_01", "A".repeat(90),
            RoadmapPrimitives.sha256("snapshot".toByteArray()), payload, now + 60_000
        ))
        val decoded = ProtocolV7Frame.decode(frame.encode(now), now)
        assertEquals(frame.messageId, decoded.messageId)
        assertArrayEquals(payload, V7GroupFrameDecryptor(cipher).decrypt(decoded))
    }

    @Test fun relayChangesRouteNonceAndCiphertextButPreservesOriginSignature() {
        val now = System.currentTimeMillis()
        val cipher = TestCipher()
        val factory = V7GroupFrameFactory(V7FrameSigner { _, t -> digestBytes(t) }, cipher, SecureRandom()) { now }
        val payload = "relay-safe".toByteArray()
        val frame = requireNotNull(factory.create(
            "message_002", RoadmapPrimitives.sha256("group".toByteArray()), "origin_01", "B".repeat(90),
            RoadmapPrimitives.sha256("snapshot".toByteArray()), payload, now + 60_000
        ))
        val relayed = requireNotNull(V7GroupFrameRelayer(cipher, V7OriginVerifier { f -> f.signature.contentEquals(digestBytes(f.signatureTranscript())) }, SecureRandom()) { now }.relay(frame, "relay_01"))
        assertEquals(7, relayed.ttl)
        assertEquals(listOf("origin_01", "relay_01"), relayed.hops)
        assertFalse(frame.nonce.contentEquals(relayed.nonce))
        assertFalse(frame.ciphertext.contentEquals(relayed.ciphertext))
        assertArrayEquals(frame.signature, relayed.signature)
        assertArrayEquals(frame.signatureTranscript(), relayed.signatureTranscript())
        assertArrayEquals(payload, V7GroupFrameDecryptor(cipher).decrypt(relayed))
    }

    @Test fun ciphertextIsNotItsOwnAadButRouteMetadataIsAuthenticated() {
        val now = System.currentTimeMillis()
        val cipher = TestCipher()
        val frame = requireNotNull(V7GroupFrameFactory(V7FrameSigner { _, t -> digestBytes(t) }, cipher) { now }.create(
            "message_003", RoadmapPrimitives.sha256("group".toByteArray()), "origin_01", "C".repeat(90),
            RoadmapPrimitives.sha256("snapshot".toByteArray()), "aad".toByteArray(), now + 60_000
        ))
        assertArrayEquals(frame.associatedData(), frame.copy(ciphertext = ByteArray(frame.ciphertext.size) { 1 }).associatedData())
        assertFalse(frame.associatedData().contentEquals(frame.copy(ttl = 7, hops = listOf("origin_01", "relay_02"), nonce = ByteArray(12) { 9 }).associatedData()))
    }

    @Test fun relayerRejectsLoopsAndTamperedCiphertext() {
        val now = System.currentTimeMillis()
        val cipher = TestCipher()
        val frame = requireNotNull(V7GroupFrameFactory(V7FrameSigner { _, t -> digestBytes(t) }, cipher) { now }.create(
            "message_004", RoadmapPrimitives.sha256("group".toByteArray()), "origin_01", "D".repeat(90),
            RoadmapPrimitives.sha256("snapshot".toByteArray()), "safe".toByteArray(), now + 60_000
        ))
        val relayer = V7GroupFrameRelayer(cipher, V7OriginVerifier { f -> f.signature.contentEquals(digestBytes(f.signatureTranscript())) }) { now }
        assertNull(relayer.relay(frame, "origin_01"))
        val tampered = frame.copy(ciphertext = frame.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertNull(relayer.relay(tampered, "relay_01"))
    }
}
