package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PrivateContentEncryptionTest {
    private class TestRecipientProtector : RecipientContentKeyProtector {
        private val keys = mapOf(
            "recipient-a" to ByteArray(32) { (it + 1).toByte() },
            "recipient-b" to ByteArray(32) { (it + 33).toByte() }
        )

        override fun wrapContentKey(ownerId: String, recipientId: String, keyFingerprint: String, context: ByteArray, contentKey: ByteArray): ByteArray? {
            val master = keys[recipientId] ?: return null
            val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
            val encrypted = Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(master, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(context)
                doFinal(contentKey)
            }
            return nonce + encrypted
        }

        override fun unwrapContentKey(ownerId: String, recipientId: String, keyFingerprint: String, context: ByteArray, wrappedContentKey: ByteArray): ByteArray? {
            val master = keys[recipientId] ?: return null
            if (wrappedContentKey.size < 28) return null
            return runCatching {
                Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(master, "AES"), GCMParameterSpec(128, wrappedContentKey.copyOfRange(0, 12)))
                    updateAAD(context)
                    doFinal(wrappedContentKey.copyOfRange(12, wrappedContentKey.size))
                }
            }.getOrNull()
        }
    }

    private val group = "a".repeat(64)
    private val file = "d".repeat(64)
    private val owner = "owner-device-0001"
    private val a = PrivateContentRecipient("recipient-a", "b".repeat(64))
    private val b = PrivateContentRecipient("recipient-b", "c".repeat(64))

    @Test fun encryptsSeparateRecipientEnvelopesAndRoundTripsOnlyForTheBoundRecipient() {
        val encryption = PrivateContentEncryption(TestRecipientProtector(), SecureRandom())
        val clear = "private content for authorized peers".toByteArray()
        val envelopes = encryption.encryptForAuthorizedRecipients(clear, group, file, owner, listOf(b, a))
        assertNotNull(envelopes)
        assertEquals(listOf("recipient-a", "recipient-b"), envelopes!!.map { it.recipientId })
        assertFalse(envelopes[0].ciphertext.contentEquals(envelopes[1].ciphertext))
        assertArrayEquals(clear, encryption.decryptForRecipient(envelopes[0], a.recipientId, a.keyFingerprint))
        assertNull(encryption.decryptForRecipient(envelopes[0], b.recipientId, b.keyFingerprint))
        assertNull(encryption.decryptForRecipient(envelopes[0], a.recipientId, "d".repeat(64)))
    }

    @Test fun authenticatedMetadataAndCiphertextTamperingAreRejected() {
        val encryption = PrivateContentEncryption(TestRecipientProtector(), SecureRandom())
        val envelope = encryption.encryptForAuthorizedRecipients(
            "data".toByteArray(), group, file, owner, listOf(a)
        )!!.single()
        val tampered = envelope.copy(fileId = "e".repeat(64))
        assertNull(encryption.decryptForRecipient(tampered, a.recipientId, a.keyFingerprint))
        val altered = envelope.copy(ciphertext = envelope.ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
        assertNull(encryption.decryptForRecipient(altered, a.recipientId, a.keyFingerprint))
    }

    @Test fun rejectsDuplicateOrInvalidRecipientsBeforeCreatingAnyEnvelope() {
        val encryption = PrivateContentEncryption(TestRecipientProtector(), SecureRandom())
        val clear = byteArrayOf(1, 2, 3)
        assertNull(encryption.encryptForAuthorizedRecipients(clear, group, file, owner, listOf(a, a)))
        assertNull(encryption.encryptForAuthorizedRecipients(clear, group, file, owner, listOf(a.copy(keyFingerprint = "bad"))))
        assertNull(encryption.encryptForAuthorizedRecipients(clear, "bad", file, owner, listOf(a)))
    }

    @Test fun contentAndEnvelopeCodecRequireCanonicalSha256FileIds() {
        val encryption = PrivateContentEncryption(TestRecipientProtector(), SecureRandom())
        val clear = "content identity is immutable".toByteArray()
        assertNull(encryption.encryptForAuthorizedRecipients(clear, group, "not-a-sha256", owner, listOf(a)))
        val valid = encryption.encryptForAuthorizedRecipients(clear, group, file, owner, listOf(a))!!.single()
        assertNull(PrivateContentEnvelopeCodec.encode(valid.copy(fileId = "a".repeat(32))))
        assertNull(encryption.decryptForRecipient(valid.copy(fileId = "a".repeat(32)), a.recipientId, a.keyFingerprint))
    }

    @Test fun envelopeCodecRoundTripsAndRejectsTrailingOrMalformedBytes() {
        val encryption = PrivateContentEncryption(TestRecipientProtector(), SecureRandom())
        val envelope = encryption.encryptForAuthorizedRecipients(
            "portable envelope".toByteArray(), group, file, owner, listOf(a)
        )!!.single()
        val encoded = PrivateContentEnvelopeCodec.encode(envelope)
        assertNotNull(encoded)
        val decoded = PrivateContentEnvelopeCodec.decode(encoded!!)
        assertNotNull(decoded)
        assertArrayEquals(
            "portable envelope".toByteArray(),
            encryption.decryptForRecipient(decoded!!, a.recipientId, a.keyFingerprint)
        )
        assertNull(PrivateContentEnvelopeCodec.decode(encoded + byteArrayOf(0)))
        assertNull(PrivateContentEnvelopeCodec.decode(byteArrayOf(1, 2, 3)))
    }
}
