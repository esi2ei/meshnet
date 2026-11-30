package com.meshnet.app

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated group encryption for the first native transport prototype.
 * The same high-entropy passphrase must be exchanged out-of-band on every participating device.
 * This is not a substitute for per-peer Signal sessions or forward secrecy.
 */
class MeshCrypto(passphrase: CharArray) {
    private val key: SecretKeySpec
    /** Stable, domain-separated identifier for the derived group key; never reveals the passphrase. */
    val groupId: String

    init {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) { "Use an out-of-band passphrase of at least $MIN_PASSPHRASE_LENGTH characters" }
        val spec = PBEKeySpec(passphrase, SALT, 210_000, 256)
        val bytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            passphrase.fill('\u0000')
        }
        key = SecretKeySpec(bytes, "AES")
        val groupMaterial = key.encoded
        groupId = try {
            MessageDigest.getInstance("SHA-256")
                .digest("meshnet-group-id-v1|".toByteArray(Charsets.UTF_8) + groupMaterial)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } finally {
            groupMaterial.fill(0)
            bytes.fill(0)
        }
    }

    fun encrypt(plainText: String, aad: ByteArray): Pair<String, String> {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(nonce, Base64.NO_WRAP) to
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    /** v7 prototype byte API. It deliberately reuses the shared group key and does NOT add E2EE ratchets or FS. */
    fun encryptBytes(plain: ByteArray, nonce: ByteArray, aad: ByteArray): ByteArray {
        require(plain.isNotEmpty() && plain.size <= MAX_BINARY_PLAINTEXT)
        require(nonce.size == NONCE_BYTES && aad.size <= MAX_AAD_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain)
    }

    fun decryptBytes(nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        require(nonce.size == NONCE_BYTES && ciphertext.size in (17..MAX_BINARY_CIPHERTEXT_BYTES) && aad.size <= MAX_AAD_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext).also { require(it.isNotEmpty() && it.size <= MAX_BINARY_PLAINTEXT) }
    }

    fun decrypt(nonce: String, ciphertext: String, aad: ByteArray): String {
        val nonceBytes = Base64.decode(nonce, Base64.NO_WRAP)
        require(nonceBytes.size == NONCE_BYTES) { "Invalid AES-GCM nonce length" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonceBytes))
        cipher.updateAAD(aad)
        return cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }

    companion object {
        const val MIN_PASSPHRASE_LENGTH = 24
        private val random = SecureRandom()
        private val SALT = "MeshNet-native-group-v1".toByteArray(Charsets.UTF_8)
        private const val NONCE_BYTES = 12
        private const val MAX_BINARY_PLAINTEXT = 48 * 1024
        private const val MAX_BINARY_CIPHERTEXT_BYTES = MAX_BINARY_PLAINTEXT + 16
        private const val MAX_AAD_BYTES = 4096
    }
}
