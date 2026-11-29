package com.meshnet.app.roadmap

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayInputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-encrypts the public identity proof for portable export. The Android Keystore private
 * signing key is deliberately never serialized. Format: magic, version, KDF iterations, salt,
 * GCM nonce, ciphertext length, ciphertext+tag. Header fields are authenticated as AAD.
 */
class PassphraseAesGcmRecoveryBundleProtector(
    private val random: SecureRandom = SecureRandom(),
    private val iterations: Int = DEFAULT_ITERATIONS
) : RecoveryBundleProtector {
    override fun protect(canonicalBundle: ByteArray, passphrase: CharArray): ByteArray? = runCatching {
        require(canonicalBundle.isNotEmpty() && canonicalBundle.size <= MAX_BUNDLE_BYTES)
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH)
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)

        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val aad = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.write(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeInt(iterations)
            }
            bytes.toByteArray()
        }
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        val keyBytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(canonicalBundle)
            ByteArrayOutputStream().use { bytes ->
                DataOutputStream(bytes).use { out ->
                    out.write(aad)
                    out.writeInt(salt.size)
                    out.write(salt)
                    out.writeInt(nonce.size)
                    out.write(nonce)
                    out.writeInt(ciphertext.size)
                    out.write(ciphertext)
                }
                bytes.toByteArray()
            }
        } finally {
            keyBytes.fill(0)
        }
    }.getOrNull()

    /** Decrypts a previously exported public proof. Authentication failures return null. */
    fun unprotect(encryptedBundle: ByteArray, passphrase: CharArray): ByteArray? = runCatching {
        require(encryptedBundle.size in MIN_ENCODED_BYTES..MAX_ENCODED_BYTES)
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH)
        DataInputStream(ByteArrayInputStream(encryptedBundle)).use { input ->
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            require(magic.contentEquals(MAGIC))
            val version = input.readInt().also { require(it == FORMAT_VERSION) }
            val rounds = input.readInt().also { require(it in MIN_ITERATIONS..MAX_ITERATIONS) }
            val saltSize = input.readInt().also { require(it == SALT_BYTES) }
            val salt = ByteArray(saltSize).also(input::readFully)
            val nonceSize = input.readInt().also { require(it == NONCE_BYTES) }
            val nonce = ByteArray(nonceSize).also(input::readFully)
            val encryptedSize = input.readInt().also { require(it in 16..(MAX_BUNDLE_BYTES + 16)) }
            val ciphertext = ByteArray(encryptedSize).also(input::readFully)
            require(input.available() == 0)

            val aad = ByteArrayOutputStream().use { bytes ->
                DataOutputStream(bytes).use { out ->
                    out.write(magic)
                    out.writeInt(version)
                    out.writeInt(rounds)
                }
                bytes.toByteArray()
            }
            val spec = PBEKeySpec(passphrase, salt, rounds, KEY_BITS)
            val keyBytes = try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(aad)
                cipher.doFinal(ciphertext).also { require(it.isNotEmpty() && it.size <= MAX_BUNDLE_BYTES) }
            } finally {
                keyBytes.fill(0)
            }
        }
    }.getOrNull()

    companion object {
        private val MAGIC = "MNETPUB1".toByteArray(Charsets.US_ASCII)
        private const val FORMAT_VERSION = 1
        private const val DEFAULT_ITERATIONS = 310_000
        private const val MIN_ITERATIONS = 210_000
        private const val MAX_ITERATIONS = 600_000
        private const val SALT_BYTES = 16
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_BITS = 256
        private const val MIN_PASSPHRASE_LENGTH = 12
        private const val MAX_PASSPHRASE_LENGTH = 256
        private const val MAX_BUNDLE_BYTES = 32 * 1024
        private const val MIN_ENCODED_BYTES = 8 + 4 + 4 + 4 + SALT_BYTES + 4 + NONCE_BYTES + 4 + 16
        private const val MAX_ENCODED_BYTES = MIN_ENCODED_BYTES + MAX_BUNDLE_BYTES
    }
}
