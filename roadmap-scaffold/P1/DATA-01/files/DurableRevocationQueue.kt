package com.meshnet.app.roadmap

data class FileRevocation(
    val fileId: String,
    val ownerId: String,
    val ownerKeyFingerprint: String,
    val version: Long,
    val createdAt: Long,
    val requiredRecipients: Set<String>,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = buildString {
        append("meshnet-file-revocation-v1\n").append(fileId).append('\n').append(ownerId).append('\n')
            .append(ownerKeyFingerprint).append('\n').append(version).append('\n').append(createdAt).append('\n')
        requiredRecipients.sorted().forEach { append(it).append('\n') }
    }.toByteArray(Charsets.UTF_8)
}

fun interface FileRevocationVerifier { fun verify(record: FileRevocation): Boolean }

interface RevocationPersistence {
    fun insertIfNewer(record: FileRevocation): Boolean
    fun pending(limit: Int): List<FileRevocation>
    /** Returns the newest persisted generation, including a fully acknowledged row. */
    fun find(fileId: String): FileRevocation? = pending(128).filter { it.fileId == fileId }.maxByOrNull { it.version }
    /** Returns only rows still awaiting this authenticated recipient. */
    fun pendingForRecipient(peerId: String, limit: Int): List<FileRevocation> =
        pending(limit).filter { peerId in it.requiredRecipients }
    fun markAcknowledged(fileId: String, version: Long, peerId: String): Boolean
    /** A later owner-signed grant/revocation may retire an older retry obligation for one peer. */
    fun markSuperseded(fileId: String, version: Long, peerId: String): Boolean = false
}

class DurableRevocationQueue(
    private val store: RevocationPersistence,
    private val verifier: FileRevocationVerifier,
    private val maxBatch: Int = 128
) {
    init { require(maxBatch in 1..128) }

    fun enqueue(record: FileRevocation): Boolean {
        val snapshot = immutableCopy(record)
        if (!RoadmapPrimitives.isIdentifier(snapshot.fileId, 96) ||
            !RoadmapPrimitives.isIdentifier(snapshot.ownerId, 64) ||
            !RoadmapPrimitives.isSha256(snapshot.ownerKeyFingerprint) ||
            snapshot.version <= 0 || snapshot.createdAt <= 0 ||
            snapshot.requiredRecipients.isEmpty() || snapshot.requiredRecipients.size > 256 ||
            snapshot.requiredRecipients.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            snapshot.signature.isEmpty() || snapshot.signature.size > MAX_SIGNATURE_BYTES
        ) return false
        return runCatching { verifier.verify(snapshot) && store.insertIfNewer(snapshot) }.getOrDefault(false)
    }

    fun find(fileId: String): FileRevocation? =
        if (!RoadmapPrimitives.isIdentifier(fileId, 96)) null
        else runCatching { store.find(fileId)?.let(::immutableCopy) }.getOrNull()

    fun nextBatch(limit: Int): List<FileRevocation> =
        if (limit !in 1..maxBatch) emptyList()
        else runCatching { store.pending(limit).take(maxBatch).map(::immutableCopy) }.getOrDefault(emptyList())

    fun nextBatchForRecipient(authenticatedPeer: String, limit: Int): List<FileRevocation> =
        if (!RoadmapPrimitives.isIdentifier(authenticatedPeer, 64) || limit !in 1..maxBatch) emptyList()
        else runCatching {
            store.pendingForRecipient(authenticatedPeer, limit).take(maxBatch).map(::immutableCopy)
        }.getOrDefault(emptyList())

    fun acknowledge(fileId: String, version: Long, authenticatedPeer: String): Boolean =
        RoadmapPrimitives.isIdentifier(fileId, 96) && RoadmapPrimitives.isIdentifier(authenticatedPeer, 64) &&
            version > 0 && runCatching { store.markAcknowledged(fileId, version, authenticatedPeer) }.getOrDefault(false)

    fun supersede(fileId: String, version: Long, recipientId: String): Boolean =
        RoadmapPrimitives.isIdentifier(fileId, 96) && RoadmapPrimitives.isIdentifier(recipientId, 64) &&
            version > 0 && runCatching { store.markSuperseded(fileId, version, recipientId) }.getOrDefault(false)

    private fun immutableCopy(record: FileRevocation) = record.copy(
        requiredRecipients = record.requiredRecipients.toSet(),
        signature = record.signature.copyOf()
    )

    companion object { private const val MAX_SIGNATURE_BYTES = 128 }
}
