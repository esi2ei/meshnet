package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Standard AES-256-GCM envelope; the non-exportable key must come from AndroidKeyStore in production. */
class AesGcmAuthenticatedBlobCipher(private val key: SecretKey, private val random: SecureRandom = SecureRandom()) : AuthenticatedBlobCipher {
    override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray? = runCatching {
        require(plain.isNotEmpty() && plain.size <= MAX_PLAINTEXT && associatedData.size <= MAX_AAD)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        val ciphertext = cipher.doFinal(plain)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d -> d.writeInt(MAGIC); d.writeByte(VERSION); d.write(nonce); RoadmapPrimitives.writeLengthPrefixed(d, ciphertext, MAX_PLAINTEXT + TAG_BYTES) }
        out.toByteArray()
    }.getOrNull()

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray? = runCatching {
        require(ciphertext.size in (HEADER_BYTES + TAG_BYTES + 1)..(MAX_PLAINTEXT + HEADER_BYTES + TAG_BYTES + 4) && associatedData.size <= MAX_AAD)
        val input = DataInputStream(ByteArrayInputStream(ciphertext))
        require(input.readInt() == MAGIC && input.readUnsignedByte() == VERSION)
        val nonce = ByteArray(NONCE_BYTES).also(input::readFully)
        val size = input.readInt()
        require(size in (TAG_BYTES + 1)..(MAX_PLAINTEXT + TAG_BYTES) && size == input.available())
        val encrypted = ByteArray(size).also(input::readFully)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        cipher.doFinal(encrypted).also { require(it.isNotEmpty() && it.size <= MAX_PLAINTEXT) }
    }.getOrNull()

    companion object {
        private const val MAGIC = 0x4D4E4131
        private const val VERSION = 1
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = 16
        private const val HEADER_BYTES = 4 + 1 + NONCE_BYTES + 4
        private const val MAX_PLAINTEXT = 1_048_576
        private const val MAX_AAD = 4096
    }
}
