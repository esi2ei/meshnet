package com.meshnet.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts all Olm/Megolm pickles and group session keys at rest with AES-256-GCM.
 * The AES key is generated and retained by Android Keystore; records live in noBackupFilesDir.
 * A missing/invalidated key with existing records is fatal and never silently re-created.
 */
internal class MeshE2eeVault(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "meshnet-e2ee-vault").apply {
        if (!exists() && !mkdirs()) throw IllegalStateException("Cannot create E2EE vault")
        if (!isDirectory) throw IllegalStateException("E2EE vault path is not a directory")
    }

    @Synchronized
    fun read(recordId: String): String? {
        val target = AtomicFile(fileFor(recordId))
        // openRead() performs AtomicFile's backup recovery. Checking baseFile.exists() first
        // would silently treat a recoverable .bak as missing cryptographic state after a crash.
        val raw = try {
            target.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        require(raw.size in (MAGIC.size + IV_BYTES + TAG_BYTES)..MAX_RECORD_BYTES) { "Invalid encrypted E2EE record size" }
        require(raw.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "Unknown E2EE vault format" }
        val iv = raw.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val ciphertext = raw.copyOfRange(MAGIC.size + IV_BYTES, raw.size)
        val clear = try {
            cipher(Cipher.DECRYPT_MODE, keyForExistingRecord(), iv, recordId).doFinal(ciphertext)
        } catch (failure: AEADBadTagException) {
            throw IllegalStateException("E2EE vault authentication failed; refusing to reset cryptographic state", failure)
        }
        return clear.toString(Charsets.UTF_8)
    }

    @Synchronized
    fun write(recordId: String, value: String) {
        require(value.toByteArray(Charsets.UTF_8).size <= MAX_RECORD_BYTES) { "E2EE record exceeds size limit" }
        val key = keyForWrite()
        val encryptor = Cipher.getInstance(TRANSFORMATION)
        encryptor.init(Cipher.ENCRYPT_MODE, key)
        encryptor.updateAAD(aad(recordId))
        val encrypted = encryptor.doFinal(value.toByteArray(Charsets.UTF_8))
        val bytes = MAGIC + encryptor.iv + encrypted
        val target = AtomicFile(fileFor(recordId))
        var stream: FileOutputStream? = null
        try {
            stream = target.startWrite()
            stream.write(bytes)
            stream.fd.sync()
            target.finishWrite(stream)
        } catch (failure: Throwable) {
            if (stream != null) target.failWrite(stream)
            throw failure
        }
    }

    @Synchronized
    fun delete(recordId: String) {
        AtomicFile(fileFor(recordId)).delete()
    }

    /**
     * Destructively forgets the single encrypted state record and its device Keystore key.
     * Callers must stop and join every coordinator task before invoking this operation.
     */
    @Synchronized
    fun clearAll() {
        val stateFile = fileFor(STATE_RECORD_ID)
        AtomicFile(stateFile).delete()
        check(!stateFile.exists() &&
            !File(stateFile.path + ".bak").exists() &&
            !File(stateFile.path + ".new").exists()) {
            "Could not delete the encrypted E2EE state record and AtomicFile recovery copies"
        }

        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) {
            store.deleteEntry(KEY_ALIAS)
            check(!store.containsAlias(KEY_ALIAS)) { "Could not delete the E2EE Keystore key" }
        }
    }

    @Synchronized
    fun hasPersistedStateArtifacts(): Boolean {
        val stateFile = fileFor(STATE_RECORD_ID)
        return stateFile.exists() || File(stateFile.path + ".bak").exists() ||
            File(stateFile.path + ".new").exists()
    }

    private fun fileFor(recordId: String): File {
        require(recordId.matches(Regex("[A-Za-z0-9_.:-]{1,180}"))) { "Invalid E2EE vault record identifier" }
        val safe = java.security.MessageDigest.getInstance("SHA-256")
            .digest(recordId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(root, "$safe.record")
    }

    private fun keyForExistingRecord(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val entry = store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            ?: throw IllegalStateException("E2EE Keystore key is missing; recovery is required")
        return entry.secretKey
    }

    private fun keyForWrite(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        if (root.listFiles()?.any { it.isFile && it.extension == "record" } == true) {
            throw IllegalStateException("E2EE records exist but the Keystore key is missing")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun cipher(mode: Int, key: SecretKey, iv: ByteArray, recordId: String): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(aad(recordId))
        }

    private fun aad(recordId: String): ByteArray = "$FORMAT|$recordId".toByteArray(Charsets.UTF_8)

    private companion object {
        const val STATE_RECORD_ID = "meshnet-cryptographic-state-v1"
        const val KEY_ALIAS = "meshnet-e2ee-vault-aes256gcm-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT = "meshnet-e2ee-vault-v1"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        const val MAX_RECORD_BYTES = 8 * 1024 * 1024
        val MAGIC = byteArrayOf('M'.code.toByte(), 'N'.code.toByte(), 'E'.code.toByte(), 'E'.code.toByte(), 1)
    }
}
