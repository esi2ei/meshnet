package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Bounded, versioned and group-scoped grant persistence. The supplied AtomicBlobPersistence
 * must itself be encrypted with an Android Keystore-protected key before production use.
 */
class FilePrivateFileGrantPersistence(
    private val blobs: AtomicBlobPersistence,
    private val groupId: String,
    private val maxEntries: Int = MAX_ENTRIES
) : PrivateFileGrantPersistence {
    private data class Key(val fileId: String, val ownerId: String, val recipientId: String)
    private val lock = Any()
    private val storeKey = "$STORE_PREFIX-$groupId"

    init {
        require(RoadmapPrimitives.isSha256(groupId)) { "Invalid private-file grant group" }
        require(maxEntries in 1..MAX_ENTRIES) { "Invalid private-file grant capacity" }
    }

    override fun putIfNewer(grant: FileAccessGrant): Boolean = synchronized(lock) {
        if (grant.groupId != groupId || !PrivateFileAuthorization.hasValidShape(grant)) return false
        val rows = readRows() ?: if (!blobs.exists(storeKey)) linkedMapOf() else return false
        val key = Key(grant.fileId, grant.ownerId, grant.recipientId)
        val old = rows[key]
        if (old != null && grant.version <= old.version) return false
        if (old == null && rows.size >= maxEntries) return false
        rows[key] = grant.immutableCopy()
        blobs.writeAtomically(storeKey, encode(rows))
    }

    override fun get(fileId: String, ownerId: String, recipientId: String): FileAccessGrant? = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(fileId) || !RoadmapPrimitives.isSha256(ownerId) ||
            !RoadmapPrimitives.isSha256(recipientId)) return null
        val rows = readRows() ?: return null
        rows[Key(fileId, ownerId, recipientId)]?.immutableCopy()
    }

    fun listForFile(fileId: String): List<FileAccessGrant> = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(fileId)) return emptyList()
        readRows()?.values?.filter { it.fileId == fileId }?.map { it.immutableCopy() } ?: emptyList()
    }

    private fun readRows(): LinkedHashMap<Key, FileAccessGrant>? {
        val raw = blobs.read(storeKey) ?: return null
        return runCatching {
            val input = DataInputStream(ByteArrayInputStream(raw))
            require(input.readInt() == MAGIC && input.readInt() == FORMAT_VERSION)
            require(readText(input, 64) == groupId)
            val count = input.readInt()
            require(count in 0..maxEntries)
            val rows = linkedMapOf<Key, FileAccessGrant>()
            repeat(count) {
                val fileId = readText(input, 64)
                val storedGroupId = readText(input, 64)
                val ownerId = readText(input, 64)
                val recipientId = readText(input, 64)
                val fingerprint = readText(input, 64)
                val issuedAt = input.readLong()
                val expiresAt = input.readLong()
                val version = input.readLong()
                val revoked = input.readBoolean()
                val mask = input.readInt()
                require(mask > 0 && mask and ALLOWED_PERMISSION_MASK.inv() == 0)
                val permissions = FilePermission.values().filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
                val signatureLength = input.readInt()
                require(signatureLength in 1..PrivateFileAuthorization.MAX_SIGNATURE_BYTES && signatureLength <= input.available())
                val signature = ByteArray(signatureLength).also(input::readFully)
                val grant = FileAccessGrant(
                    fileId, storedGroupId, ownerId, recipientId, fingerprint,
                    permissions, issuedAt, expiresAt, version, revoked, signature
                )
                require(storedGroupId == groupId && PrivateFileAuthorization.hasValidShape(grant))
                val key = Key(fileId, ownerId, recipientId)
                require(rows.put(key, grant) == null)
            }
            require(input.available() == 0)
            rows
        }.getOrNull()
    }

    private fun encode(rows: Map<Key, FileAccessGrant>): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(FORMAT_VERSION)
            writeText(data, groupId, 64)
            data.writeInt(rows.size)
            rows.toSortedMap(compareBy<Key>({ it.fileId }, { it.ownerId }, { it.recipientId })).values.forEach { grant ->
                writeText(data, grant.fileId, 64)
                writeText(data, grant.groupId, 64)
                writeText(data, grant.ownerId, 64)
                writeText(data, grant.recipientId, 64)
                writeText(data, grant.recipientKeyFingerprint, 64)
                data.writeLong(grant.issuedAt)
                data.writeLong(grant.expiresAt)
                data.writeLong(grant.version)
                data.writeBoolean(grant.revoked)
                val mask = grant.permissions.fold(0) { result, permission -> result or (1 shl permission.ordinal) }
                data.writeInt(mask)
                RoadmapPrimitives.writeLengthPrefixed(data, grant.signature, PrivateFileAuthorization.MAX_SIGNATURE_BYTES)
            }
        }
        return output.toByteArray()
    }

    private fun writeText(output: DataOutputStream, value: String, maxBytes: Int) =
        RoadmapPrimitives.writeLengthPrefixed(output, value.toByteArray(Charsets.UTF_8), maxBytes)

    private fun readText(input: DataInputStream, maxBytes: Int): String {
        val length = input.readInt()
        require(length in 1..maxBytes && length <= input.available())
        return ByteArray(length).also(input::readFully).toString(Charsets.UTF_8)
    }

    companion object {
        private const val STORE_PREFIX = "private-file-grants"
        private const val MAGIC = 0x4D4E5047
        private const val FORMAT_VERSION = 1
        private const val MAX_ENTRIES = 512
        private val ALLOWED_PERMISSION_MASK = (1 shl FilePermission.values().size) - 1
    }
}
