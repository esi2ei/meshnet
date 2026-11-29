package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class DeviceExportAndRecoveryTest {
    @Test fun publicIdentityProofIsEncryptedAndAuthenticatesOnDecryption() {
        val protector = PassphraseAesGcmRecoveryBundleProtector(iterations = 210_000)
        val passphrase = "strong-export-passphrase".toCharArray()
        val bundle = DeviceExportAndRecovery(protector)
        val publicKey = ByteArray(91) { (it + 1).toByte() }
        val unsigned = bundle.canonicalUnsigned("device_123", publicKey, 1_000L)
        assertNotNull(unsigned)
        val encrypted = bundle.exportPublicRecoveryBundle("device_123", publicKey, ByteArray(70) { 7 }, passphrase, 1_000L)
        assertNotNull(encrypted)
        assertFalse(encrypted!!.toList() == unsigned!!.toList())
        assertArrayEquals(bundle.exportPublicRecoveryBundle("device_123", publicKey, ByteArray(70) { 7 }, "strong-export-passphrase".toCharArray(), 1_000L)
            ?.let { protector.unprotect(it, "strong-export-passphrase".toCharArray()) }, protector.unprotect(encrypted, "strong-export-passphrase".toCharArray()))
    }

    @Test fun wrongPassphraseAndTamperedCiphertextFailClosed() {
        val protector = PassphraseAesGcmRecoveryBundleProtector(iterations = 210_000)
        val encrypted = protector.protect("signed public identity".toByteArray(), "strong-export-passphrase".toCharArray())!!
        assertNull(protector.unprotect(encrypted, "incorrect-passphrase".toCharArray()))
        val tampered = encrypted.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertNull(protector.unprotect(tampered, "strong-export-passphrase".toCharArray()))
    }

    @Test fun privateKeyMaterialIsNotPartOfUnsignedIdentityProof() {
        val bundle = DeviceExportAndRecovery(PassphraseAesGcmRecoveryBundleProtector(iterations = 210_000))
        val publicKey = ByteArray(91) { (it + 1).toByte() }
        val unsigned = bundle.canonicalUnsigned("device_123", publicKey, 1_000L)!!
        assertTrue(unsigned.isNotEmpty())
        assertFalse(unsigned.toString(Charsets.ISO_8859_1).contains("PRIVATE KEY"))
    }
}
