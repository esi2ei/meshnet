package com.meshnet.app.roadmap

import com.meshnet.app.MeshQueueStore

/**
 * Android persistence adapter for roadmap modules. Values are encrypted before they reach
 * SQLite; the namespace is a one-way hash of the active group ID and is also bound as GCM AAD.
 * A corrupt ciphertext remains distinguishable from a missing row through [exists], allowing
 * higher-level stores to fail closed rather than treating corruption as first-run state.
 */
class SqliteRoadmapBlobPersistence(
    private val queue: MeshQueueStore,
    groupId: String,
    private val cipher: AuthenticatedBlobCipher
) : EncryptedRoadmapBlobPersistence {
    private val namespace: String

    init {
        require(RoadmapPrimitives.isSha256(groupId)) { "Invalid group namespace" }
        namespace = RoadmapPrimitives.sha256("meshnet-roadmap-namespace-v1\u0000$groupId".toByteArray())
    }

    override fun read(key: String): ByteArray? {
        if (!validKey(key)) return null
        val encrypted = runCatching { queue.readRoadmapBlob(namespace, key) }.getOrNull() ?: return null
        return runCatching { cipher.decrypt(encrypted, aad(key)) }.getOrNull()
    }

    override fun writeAtomically(key: String, value: ByteArray): Boolean {
        if (!validKey(key) || value.isEmpty() || value.size > MAX_PLAINTEXT_BYTES) return false
        val encrypted = runCatching { cipher.encrypt(value, aad(key)) }.getOrNull() ?: return false
        if (encrypted.isEmpty() || encrypted.size > MAX_ENCRYPTED_BYTES) return false
        return runCatching { queue.writeRoadmapBlobAtomically(namespace, key, encrypted) }.getOrDefault(false)
    }

    override fun delete(key: String): Boolean =
        validKey(key) && runCatching { queue.deleteRoadmapBlob(namespace, key) }.getOrDefault(false)

    override fun exists(key: String): Boolean {
        if (!validKey(key)) return false
        // A failed SQLite presence query is not proof that this blob is absent. Treat it as
        // present so the following read returns Corrupt/unreadable and callers fail closed.
        return runCatching { queue.hasRoadmapBlob(namespace, key) }.getOrElse { true }
    }

    /** Deletes only this group's roadmap state; does not touch v6 messages or other groups. */
    fun clearNamespace(): Boolean = runCatching { queue.clearRoadmapNamespace(namespace) }.getOrDefault(false)

    private fun aad(key: String): ByteArray =
        "meshnet-roadmap-sqlite-blob-v1\u0000$namespace\u0000$key".toByteArray(Charsets.UTF_8)

    private fun validKey(key: String): Boolean = key.matches(Regex("[A-Za-z0-9_-]{1,96}"))

    companion object {
        private const val MAX_PLAINTEXT_BYTES = 4 * 1024 * 1024 - 64
        private const val MAX_ENCRYPTED_BYTES = 4 * 1024 * 1024
    }
}
