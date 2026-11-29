package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Atomic metadata persistence with per-recipient acknowledgement and supersession tracking. */
class FileRevocationPersistence(
    private val blobs: AtomicBlobPersistence,
    private val maxRows: Int = MAX_ROWS
) : RevocationPersistence {
    init { require(maxRows in 1..MAX_ROWS) }

    private data class Row(
        val record: FileRevocation,
        val acknowledged: Set<String>,
        val superseded: Set<String> = emptySet()
    )

    private val lock = Any()

    override fun insertIfNewer(record: FileRevocation): Boolean = synchronized(lock) {
        if (!valid(record)) return false
        val rows = readRows() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return false
        val generations = rows.values.filter { it.record.fileId == record.fileId }
        val newestVersion = generations.maxOfOrNull { it.record.version } ?: 0L
        if (record.version < newestVersion) return false

        if (record.version == newestVersion) {
            val old = rows[rowKey(record.fileId, record.version)] ?: return false
            // A retry after a crash is idempotent but must not reset acknowledgements. A
            // different signed payload at the same generation is equivocation and is rejected.
            return sameRecord(old.record, record)
        }

        // Drop only completed older generations for this file. Keep the newest high-water
        // record forever (within the bounded queue) so old signed revocations cannot replay.
        pruneCompletedOlderGenerations(rows, record.fileId, record.version)
        if (rows.size >= maxRows) return false
        rows[rowKey(record.fileId, record.version)] = Row(
            record.copy(requiredRecipients = record.requiredRecipients.toSet(), signature = record.signature.copyOf()),
            emptySet(),
            emptySet()
        )
        blobs.writeAtomically(STORE_KEY, encode(rows))
    }

    override fun find(fileId: String): FileRevocation? = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(fileId, 96)) return null
        val rows = readRows() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return null
        rows.values.filter { it.record.fileId == fileId }.maxByOrNull { it.record.version }
            ?.record?.let(::immutableCopy)
    }

    override fun pending(limit: Int): List<FileRevocation> = synchronized(lock) {
        if (limit !in 1..maxRows) return emptyList()
        val rows = readRows() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return emptyList()
        rows.values.filter { !isComplete(it) }
            .sortedWith(compareBy<Row>({ it.record.createdAt }, { it.record.fileId }, { it.record.version }))
            .take(limit)
            .map { immutableCopy(it.record) }
    }

    override fun pendingForRecipient(peerId: String, limit: Int): List<FileRevocation> = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(peerId, 64) || limit !in 1..maxRows) return emptyList()
        val rows = readRows() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return emptyList()
        rows.values.filter {
            peerId in it.record.requiredRecipients && peerId !in it.acknowledged && peerId !in it.superseded
        }.sortedWith(compareBy<Row>({ it.record.createdAt }, { it.record.fileId }, { it.record.version }))
            .take(limit)
            .map { immutableCopy(it.record) }
    }

    override fun markAcknowledged(fileId: String, version: Long, peerId: String): Boolean = synchronized(lock) {
        val rows = readRows() ?: return false
        val key = rowKey(fileId, version)
        val row = rows[key] ?: return false
        if (peerId !in row.record.requiredRecipients || peerId in row.superseded) return false
        val updated = row.copy(acknowledged = row.acknowledged + peerId)
        if (updated == row) return true
        rows[key] = updated
        blobs.writeAtomically(STORE_KEY, encode(rows))
    }

    override fun markSuperseded(fileId: String, version: Long, peerId: String): Boolean = synchronized(lock) {
        val rows = readRows() ?: return false
        val key = rowKey(fileId, version)
        val row = rows[key] ?: return false
        if (peerId !in row.record.requiredRecipients || peerId in row.acknowledged) return false
        val updated = row.copy(superseded = row.superseded + peerId)
        if (updated == row) return true
        rows[key] = updated
        blobs.writeAtomically(STORE_KEY, encode(rows))
    }

    private fun pruneCompletedOlderGenerations(rows: MutableMap<String, Row>, fileId: String, incomingVersion: Long) {
        val removable = rows.filter { (_, row) ->
            row.record.fileId == fileId && row.record.version < incomingVersion && isComplete(row)
        }.keys
        removable.forEach(rows::remove)
    }

    private fun isComplete(row: Row): Boolean =
        (row.acknowledged + row.superseded).containsAll(row.record.requiredRecipients)

    private fun valid(record: FileRevocation): Boolean =
        RoadmapPrimitives.isIdentifier(record.fileId, 96) &&
            RoadmapPrimitives.isIdentifier(record.ownerId, 64) &&
            RoadmapPrimitives.isSha256(record.ownerKeyFingerprint) &&
            record.version > 0 && record.createdAt > 0 &&
            record.requiredRecipients.isNotEmpty() && record.requiredRecipients.size <= MAX_RECIPIENTS &&
            record.requiredRecipients.all { RoadmapPrimitives.isIdentifier(it, 64) } &&
            record.signature.isNotEmpty() && record.signature.size <= MAX_SIGNATURE

    private fun sameRecord(a: FileRevocation, b: FileRevocation): Boolean =
        a.fileId == b.fileId && a.ownerId == b.ownerId &&
            a.ownerKeyFingerprint == b.ownerKeyFingerprint && a.version == b.version &&
            a.createdAt == b.createdAt && a.requiredRecipients == b.requiredRecipients &&
            a.signature.contentEquals(b.signature)

    private fun immutableCopy(record: FileRevocation) = record.copy(
        requiredRecipients = record.requiredRecipients.toSet(),
        signature = record.signature.copyOf()
    )

    private fun readRows(): LinkedHashMap<String, Row>? {
        val raw = blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val input = DataInputStream(ByteArrayInputStream(raw))
            require(input.readInt() == MAGIC)
            val formatVersion = input.readInt()
            require(formatVersion in 1..VERSION)
            val count = input.readInt(); require(count in 0..maxRows)
            val rows = linkedMapOf<String, Row>()
            repeat(count) {
                val fileId = readText(input, 96)
                val ownerId = readText(input, 64)
                val fingerprint = readText(input, 64)
                val version = input.readLong()
                val createdAt = input.readLong()
                val recipientCount = input.readInt(); require(recipientCount in 1..MAX_RECIPIENTS)
                val recipients = List(recipientCount) { readText(input, 64) }.toSet()
                require(recipients.size == recipientCount && recipients.all { RoadmapPrimitives.isIdentifier(it, 64) })
                val signatureLength = input.readInt(); require(signatureLength in 1..MAX_SIGNATURE && signatureLength <= input.available())
                val signature = ByteArray(signatureLength).also(input::readFully)
                val ackCount = input.readInt(); require(ackCount in 0..recipientCount)
                val acknowledged = List(ackCount) { readText(input, 64) }.toSet()
                require(acknowledged.size == ackCount && recipients.containsAll(acknowledged))
                val superseded = if (formatVersion >= 2) {
                    val countSuperseded = input.readInt(); require(countSuperseded in 0..recipientCount)
                    List(countSuperseded) { readText(input, 64) }.toSet().also {
                        require(it.size == countSuperseded && recipients.containsAll(it) && it.intersect(acknowledged).isEmpty())
                    }
                } else emptySet()
                val record = FileRevocation(fileId, ownerId, fingerprint, version, createdAt, recipients, signature)
                require(valid(record))
                val key = rowKey(fileId, version)
                require(rows.put(key, Row(record, acknowledged, superseded)) == null)
            }
            require(input.available() == 0)
            rows
        }.getOrNull()
    }

    private fun encode(rows: Map<String, Row>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(VERSION)
            output.writeInt(rows.size)
            rows.toSortedMap().values.forEach { row ->
                val record = row.record
                listOf(record.fileId, record.ownerId, record.ownerKeyFingerprint).forEach {
                    RoadmapPrimitives.writeLengthPrefixed(output, it.toByteArray(Charsets.UTF_8), 96)
                }
                output.writeLong(record.version)
                output.writeLong(record.createdAt)
                output.writeInt(record.requiredRecipients.size)
                record.requiredRecipients.sorted().forEach {
                    RoadmapPrimitives.writeLengthPrefixed(output, it.toByteArray(Charsets.UTF_8), 64)
                }
                RoadmapPrimitives.writeLengthPrefixed(output, record.signature, MAX_SIGNATURE)
                output.writeInt(row.acknowledged.size)
                row.acknowledged.sorted().forEach {
                    RoadmapPrimitives.writeLengthPrefixed(output, it.toByteArray(Charsets.UTF_8), 64)
                }
                output.writeInt(row.superseded.size)
                row.superseded.sorted().forEach {
                    RoadmapPrimitives.writeLengthPrefixed(output, it.toByteArray(Charsets.UTF_8), 64)
                }
            }
        }
        return out.toByteArray()
    }

    private fun rowKey(fileId: String, version: Long): String = "$fileId\u0000$version"

    private fun readText(input: DataInputStream, max: Int): String {
        val size = input.readInt()
        require(size in 1..max && size <= input.available())
        return ByteArray(size).also(input::readFully).toString(Charsets.UTF_8)
    }

    companion object {
        private const val STORE_KEY = "file-revocation-queue"
        private const val MAGIC = 0x4D4E4652
        private const val VERSION = 3
        private const val MAX_ROWS = 4096
        private const val MAX_RECIPIENTS = 256
        private const val MAX_SIGNATURE = 128
    }
}
