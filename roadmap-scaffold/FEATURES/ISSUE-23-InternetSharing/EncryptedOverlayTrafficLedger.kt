package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant
import java.time.ZoneOffset

/**
 * Encrypted, group-scoped counters for accepted private-overlay packet payloads.
 * This is not a billable relay meter: it does not count public Internet gateway usage,
 * retransmitted fragments, transport overhead or payment-grade receiver attestations.
 */
data class OverlayTrafficUsage(
    val peerId: String,
    val sessionId: String,
    val bytesUp: Long,
    val bytesDown: Long,
    val sequence: Long,
    val updatedAt: Long
) {
    val totalBytes: Long? get() = runCatching { Math.addExact(bytesUp, bytesDown) }.getOrNull()
}

class EncryptedOverlayTrafficLedger(
    private val persistence: AtomicBlobPersistence,
    private val groupId: String,
    private val key: String = "overlay_traffic_meter_v1",
    private val maxRows: Int = 2048,
    private val retentionMs: Long = 30L * 24L * 60L * 60L * 1000L
) {
    private val lock = Any()

    init {
        require(RoadmapPrimitives.isSha256(groupId))
        require(key.matches(Regex("[A-Za-z0-9_-]{1,96}")))
        require(maxRows in 1..8192 && retentionMs in 86_400_000L..(365L * 86_400_000L))
    }

    /**
     * Records one logical packet after it entered the durable outbound queue or was delivered
     * to the receiver TUN. Retransmitted chunks are intentionally not counted again.
     */
    fun record(peerId: String, direction: MeteringDirection, payloadBytes: Long, now: Long): Boolean =
        synchronized(lock) {
            if (!RoadmapPrimitives.isIdentifier(peerId, 64) || payloadBytes <= 0L || now <= 0L) return@synchronized false
            val sessionId = sessionId(peerId, now)
            val loaded = readRowsLocked() ?: return@synchronized false
            val previousRow = loaded[sessionId]
            val previous = previousRow?.let {
                MeteringCounter(it.sessionId, it.bytesUp, it.bytesDown, it.sequence, it.updatedAt)
            }
            val next = ByteAccurateMetering.increment(previous, sessionId, direction, payloadBytes, now)
                ?: return@synchronized false
            val staged = LinkedHashMap(loaded)
            staged[sessionId] = OverlayTrafficUsage(
                peerId = peerId,
                sessionId = sessionId,
                bytesUp = next.bytesUp,
                bytesDown = next.bytesDown,
                sequence = next.sequence,
                updatedAt = next.updatedAt
            )
            val cutoff = if (now > retentionMs) now - retentionMs else 0L
            staged.entries.removeAll { (_, row) -> row.updatedAt in 1 until cutoff }
            while (staged.size > maxRows) {
                val oldest = staged.values.minByOrNull { it.updatedAt } ?: break
                staged.remove(oldest.sessionId)
            }
            val encoded = encodeRows(staged.values.toList()) ?: return@synchronized false
            persistence.writeAtomically(key, encoded)
        }

    fun snapshot(now: Long = System.currentTimeMillis(), limit: Int = 50): List<OverlayTrafficUsage>? =
        synchronized(lock) {
            if (now <= 0L || limit !in 1..200) return@synchronized null
            val rows = readRowsLocked() ?: return@synchronized null
            val cutoff = if (now > retentionMs) now - retentionMs else 0L
            rows.values.asSequence()
                .filter { it.updatedAt >= cutoff && it.updatedAt <= now + MAX_CLOCK_SKEW_MS }
                .sortedWith(compareByDescending<OverlayTrafficUsage> { it.updatedAt }.thenBy { it.peerId })
                .take(limit)
                .toList()
        }

    private fun sessionId(peerId: String, now: Long): String {
        val day = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().toString()
        return RoadmapPrimitives.sha256("meshnet-overlay-meter-v1\u0000$groupId\u0000$peerId\u0000$day".toByteArray(Charsets.UTF_8))
    }

    private fun readRowsLocked(): LinkedHashMap<String, OverlayTrafficUsage>? {
        val bytes = persistence.read(key)
        if (bytes == null) return if (persistence.exists(key)) null else linkedMapOf()
        return decodeRows(bytes)
    }

    private fun encodeRows(rows: List<OverlayTrafficUsage>): ByteArray? = runCatching {
        require(rows.size <= maxRows)
        require(rows.map { it.sessionId }.distinct().size == rows.size)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(MAGIC)
            data.writeShort(VERSION)
            data.writeInt(rows.size)
            rows.sortedBy { it.sessionId }.forEach { row ->
                writeString(data, row.peerId, 64)
                writeString(data, row.sessionId, 64)
                data.writeLong(row.bytesUp)
                data.writeLong(row.bytesDown)
                data.writeLong(row.sequence)
                data.writeLong(row.updatedAt)
            }
        }
        out.toByteArray().takeIf { it.size <= MAX_ENCODED_BYTES }
    }.getOrNull()

    private fun decodeRows(bytes: ByteArray): LinkedHashMap<String, OverlayTrafficUsage>? = runCatching {
        require(bytes.size in HEADER_BYTES..MAX_ENCODED_BYTES)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        require(input.readInt() == MAGIC && input.readUnsignedShort() == VERSION)
        val count = input.readInt().also { require(it in 0..maxRows) }
        val rows = linkedMapOf<String, OverlayTrafficUsage>()
        repeat(count) {
            val peer = readString(input, 64)
            val session = readString(input, 64)
            val up = input.readLong()
            val down = input.readLong()
            val sequence = input.readLong()
            val updated = input.readLong()
            require(RoadmapPrimitives.isIdentifier(peer, 64) && RoadmapPrimitives.isSha256(session))
            require(up >= 0L && down >= 0L && sequence > 0L && updated > 0L)
            require(Math.addExact(up, down) >= 0L)
            require(sessionId(peer, updated) == session) { "Traffic meter session identity mismatch" }
            require(rows.put(session, OverlayTrafficUsage(peer, session, up, down, sequence, updated)) == null)
        }
        require(input.available() == 0)
        rows
    }.getOrNull()

    private fun writeString(out: DataOutputStream, value: String, max: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..max)
        out.writeShort(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream, max: Int): String {
        val size = input.readUnsignedShort().also { require(it in 1..max && it <= input.available()) }
        val bytes = ByteArray(size).also(input::readFully)
        return bytes.toString(Charsets.UTF_8).also { require(it.toByteArray(Charsets.UTF_8).contentEquals(bytes)) }
    }

    companion object {
        private const val MAGIC = 0x4D4E544D
        private const val VERSION = 1
        private const val HEADER_BYTES = 10
        private const val MAX_ENCODED_BYTES = 512 * 1024
        private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
    }
}
