package com.meshnet.app.roadmap

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream


data class DeviceRecoveryBundle(val deviceId: String, val publicKey: ByteArray, val keyFingerprint: String, val createdAt: Long, val expiresAt: Long, val ownerSignature: ByteArray)
fun interface RecoveryBundleProtector { fun protect(canonicalBundle: ByteArray, passphrase: CharArray): ByteArray? }

/** Export contains a signed public identity proof only; private Keystore key material is excluded. */
class DeviceExportAndRecovery(private val protector: RecoveryBundleProtector) {
    fun canonicalUnsigned(deviceId: String, publicKey: ByteArray, now: Long): ByteArray? {
        if (!RoadmapPrimitives.isIdentifier(deviceId, 64) || publicKey.isEmpty() || publicKey.size > 4096 || now <= 0L) return null
        val fingerprint = FingerprintVerification.fingerprint(publicKey) ?: return null
        val expiresAt = runCatching { Math.addExact(now, 24L * 60L * 60L * 1000L) }.getOrNull() ?: return null
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(1)
                writeField(out, deviceId.toByteArray(Charsets.UTF_8), 64)
                writeField(out, fingerprint.toByteArray(Charsets.US_ASCII), 64)
                out.writeLong(now)
                out.writeLong(expiresAt)
                writeField(out, publicKey, 4096)
            }
            bytes.toByteArray()
        }
    }

    fun exportPublicRecoveryBundle(deviceId: String, publicKey: ByteArray, ownerSignature: ByteArray, passphrase: CharArray, now: Long): ByteArray? {
        if (ownerSignature.size !in 64..80 || passphrase.size !in 12..256) return null
        val unsigned = canonicalUnsigned(deviceId, publicKey, now) ?: return null
        val bundle = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(unsigned.size)
                out.write(unsigned)
                writeField(out, ownerSignature, 128)
            }
            bytes.toByteArray()
        }
        return protector.protect(bundle, passphrase)
    }

    private fun writeField(out: DataOutputStream, value: ByteArray, maxBytes: Int) {
        require(value.isNotEmpty() && value.size <= maxBytes)
        out.writeInt(value.size)
        out.write(value)
    }
}
