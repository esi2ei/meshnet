package com.meshnet.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class MeshE2eeVaultTest {
    @Test
    fun encryptedRecordRoundTripsWithoutWritingPlaintextToDisk() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = MeshE2eeVault(context)
        val recordId = "instrumented-vault-roundtrip-01"
        val plaintext = "olm-pickle-secret-material-${System.nanoTime()}"
        try {
            vault.write(recordId, plaintext)

            val stored = recordFile(context, recordId).readBytes()
            assertFalse(
                "E2EE vault files must not contain the original plaintext",
                String(stored, Charsets.ISO_8859_1).contains(plaintext)
            )
            assertEquals(plaintext, vault.read(recordId))
        } finally {
            vault.delete(recordId)
        }
    }

    @Test
    fun authenticatedEncryptionRejectsModifiedCiphertext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = MeshE2eeVault(context)
        val recordId = "instrumented-vault-tamper-01"
        try {
            vault.write(recordId, "group-session-secret-${System.nanoTime()}")
            val file = recordFile(context, recordId)
            val corrupted = file.readBytes()
            corrupted[corrupted.lastIndex] = (corrupted.last().toInt() xor 0x01).toByte()
            file.writeBytes(corrupted)

            val failure = runCatching { vault.read(recordId) }.exceptionOrNull()
            assertTrue("AES-GCM authentication must reject modified ciphertext", failure is IllegalStateException)
        } finally {
            vault.delete(recordId)
        }
    }

    @Test
    fun authenticatedEncryptionBindsCiphertextToItsRecordIdentifier() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = MeshE2eeVault(context)
        val originalId = "instrumented-vault-aad-source-01"
        val substitutedId = "instrumented-vault-aad-target-01"
        try {
            vault.write(originalId, "device-session-secret-${System.nanoTime()}")
            recordFile(context, originalId).copyTo(recordFile(context, substitutedId), overwrite = true)

            val failure = runCatching { vault.read(substitutedId) }.exceptionOrNull()
            assertTrue("Ciphertext copied under a different record ID must fail authentication", failure is IllegalStateException)
        } finally {
            vault.delete(originalId)
            vault.delete(substitutedId)
        }
    }

    @Test
    fun credentialRemovalDeletesEncryptedStateAndFencesStaleCoordinators() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = MeshE2eeStateStore(context)
        try {
            first.write("olm-account", "private-account-pickle-${System.nanoTime()}")
            first.write("megolm-session", "private-group-ratchet-${System.nanoTime()}")
            assertTrue(first.read("olm-account") != null)

            first.clearAll()

            assertEquals(null, first.read("olm-account"))
            assertEquals(null, first.read("megolm-session"))
            assertTrue(
                "A coordinator created before Forget must not recreate vault state after a later opt-in",
                runCatching { first.write("late-old-session", "must-not-return") }.isFailure
            )

            val fresh = MeshE2eeStateStore(context)
            fresh.activateAfterExplicitOptIn()
            fresh.write("new-olm-account", "new-session-after-explicit-opt-in")
            assertEquals("new-session-after-explicit-opt-in", fresh.read("new-olm-account"))
            fresh.activateAfterExplicitOptIn()
            assertEquals(
                "Repeated explicit opt-in must not destroy an already active E2EE account",
                "new-session-after-explicit-opt-in",
                fresh.read("new-olm-account")
            )
            assertTrue(
                "An older coordinator must not lift a newer generation's fence",
                runCatching { first.activateAfterExplicitOptIn() }.isFailure
            )
            assertTrue(
                "The old generation must remain fenced even after a new device opt-in",
                runCatching { first.write("late-old-session", "must-not-return") }.isFailure
            )

            fresh.clearAll()
            assertTrue(
                "A coordinator that performed Forget must not reactivate itself",
                runCatching { fresh.activateAfterExplicitOptIn() }.isFailure
            )
            val reactivated = MeshE2eeStateStore(context)
            reactivated.activateAfterExplicitOptIn()
            reactivated.write("reactivated-olm-account", "new-session-after-second-explicit-opt-in")
            assertEquals(
                "A newly created coordinator may initialize the next empty generation",
                "new-session-after-second-explicit-opt-in",
                reactivated.read("reactivated-olm-account")
            )
        } finally {
            // Leave no test state or Keystore material behind for other instrumentation tests.
            runCatching { MeshE2eeStateStore(context).clearAll() }
            runCatching { MeshE2eeStateStore(context).activateAfterExplicitOptIn() }
        }
    }

    private fun recordFile(context: Context, recordId: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(recordId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(context.noBackupFilesDir, "meshnet-e2ee-vault"), "$hash.record")
    }
}
