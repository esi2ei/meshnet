package com.meshnet.app.roadmap


import java.security.SecureRandom
import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.util.Base64

/** Recovery grants re-enrollment only; it never serializes or exports an Android Keystore private key. */
data class RecoveryVerifier(val salt: ByteArray, val derivedHash: ByteArray, val iterations: Int)
class DeviceRecovery(private val random: SecureRandom = SecureRandom()) {
    fun createOneTimeCode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    fun verifier(code: String, salt: ByteArray = ByteArray(16).also(random::nextBytes)): RecoveryVerifier {
        require(code.length >= 32 && salt.size >= 16)
        val iterations = 210_000
        return RecoveryVerifier(salt.copyOf(), derive(code, salt, iterations), iterations)
    }
    fun verify(code: String, verifier: RecoveryVerifier): Boolean = runCatching {
        if (code.length < 32 || verifier.iterations !in 210_000..2_000_000 || verifier.salt.size < 16 || verifier.derivedHash.size != 32) return false
        MessageDigest.isEqual(derive(code, verifier.salt, verifier.iterations), verifier.derivedHash)
    }.getOrDefault(false)
    private fun derive(code: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, iterations, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
}
