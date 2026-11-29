package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

object IpRetryQueuePolicy {
    const val MAX_PENDING_PACKETS = 32
    const val MAX_PENDING_AGE_MS = 15_000L
    const val MAX_ATTEMPTS = 4
    const val MAX_PACKET_BYTES = 1_500
    const val FRAGMENT_BYTES = 64
    const val MAX_RETRY_DELAY_MS = 1_600L
    const val MAX_FRAGMENTS = (MAX_PACKET_BYTES + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES
}

/** Persisted representation uses wall-clock timestamps; the live router converts them to monotonic deadlines. */
data class PersistedIpRetryPacket(
    val id: String,
    val targetNodeId: String,
    val fragments: List<String>,
    val createdAtWallMillis: Long,
    val attempts: Int,
    val nextAttemptAtWallMillis: Long
)

sealed class IpRetryQueueLoadResult {
    data class Loaded(val packets: List<PersistedIpRetryPacket>, val expiredPackets: Int) : IpRetryQueueLoadResult()
    data class Corrupt(val reasonCode: String) : IpRetryQueueLoadResult()
}

interface DurableIpRetryStore {
    fun load(nowWallMillis: Long): IpRetryQueueLoadResult
    fun save(packets: List<PersistedIpRetryPacket>, nowWallMillis: Long): Boolean
}

/**
 * Bounded, group-scoped IP retry queue. The required persistence is a marker type that promises
 * authenticated encryption and namespace binding; production supplies SqliteRoadmapBlobPersistence,
 * which encrypts each blob with the current group's Android Keystore key before it reaches SQLite.
 *
 * This store does not decide whether VPN consent is active. The caller must instantiate the router
 * only after the user has granted VPN consent and the authenticated mesh service is running.
 */
class GroupScopedEncryptedIpRetryStore(
    private val persistence: EncryptedRoadmapBlobPersistence
) : DurableIpRetryStore {
    @Synchronized
    override fun load(nowWallMillis: Long): IpRetryQueueLoadResult {
        if (nowWallMillis <= 0L) return IpRetryQueueLoadResult.Corrupt("invalid_clock")
        if (!persistence.exists(BLOB_KEY)) return IpRetryQueueLoadResult.Loaded(emptyList(), 0)
        val encoded = persistence.read(BLOB_KEY) ?: return IpRetryQueueLoadResult.Corrupt("unreadable_blob")
        val decoded = decode(encoded, nowWallMillis) ?: return IpRetryQueueLoadResult.Corrupt("invalid_blob")
        val expired = decoded.count { nowWallMillis - it.createdAtWallMillis > MAX_PENDING_AGE_MS }
        val live = decoded.filter { nowWallMillis - it.createdAtWallMillis <= MAX_PENDING_AGE_MS }
        if (expired > 0 && !save(live, nowWallMillis)) {
            return IpRetryQueueLoadResult.Corrupt("expired_cleanup_failed")
        }
        return IpRetryQueueLoadResult.Loaded(live, expired)
    }

    @Synchronized
    override fun save(packets: List<PersistedIpRetryPacket>, nowWallMillis: Long): Boolean {
        if (nowWallMillis <= 0L || packets.size > MAX_PENDING_PACKETS) return false
        if (packets.map { it.id }.distinct().size != packets.size) return false
        if (packets.any { !isStructurallyValid(it, nowWallMillis) }) return false
        // Expired rows are terminal and are omitted from the next committed snapshot.
        val live = packets.filter { nowWallMillis - it.createdAtWallMillis <= MAX_PENDING_AGE_MS }
        val encoded = encode(live) ?: return false
        return persistence.writeAtomically(BLOB_KEY, encoded)
    }

    private fun isStructurallyValid(packet: PersistedIpRetryPacket, now: Long): Boolean {
        if (!packet.id.matches(PACKET_ID) || !packet.targetNodeId.matches(NODE_ID)) return false
        if (packet.createdAtWallMillis <= 0L || packet.createdAtWallMillis > now) return false
        if (packet.attempts !in 1..MAX_ATTEMPTS) return false
        if (packet.nextAttemptAtWallMillis < packet.createdAtWallMillis) return false
        if (packet.nextAttemptAtWallMillis - packet.createdAtWallMillis > MAX_PENDING_AGE_MS + MAX_RETRY_DELAY_MS) return false
        if (packet.fragments.size !in 1..MAX_FRAGMENTS) return false
        var totalBytes = 0
        val count = packet.fragments.size
        packet.fragments.forEachIndexed { index, fragment ->
            val prefix = "~IP1P|${packet.id}|$index|$count|"
            if (!fragment.startsWith(prefix) || fragment.length > MAX_FRAGMENT_TEXT_CHARS) return false
            val encoded = fragment.substring(prefix.length)
            if (!encoded.matches(BASE64_URL)) return false
            val bytes = runCatching { Base64.getUrlDecoder().decode(encoded) }.getOrNull() ?: return false
            if (bytes.isEmpty() || bytes.size > FRAGMENT_BYTES) return false
            if (Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) != encoded) return false
            totalBytes += bytes.size
            if (totalBytes > MAX_PACKET_BYTES) return false
        }
        return totalBytes in 1..MAX_PACKET_BYTES
    }

    private fun encode(packets: List<PersistedIpRetryPacket>): ByteArray? = runCatching {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeShort(VERSION)
            output.writeShort(packets.size)
            packets.forEach { packet ->
                writeText(output, packet.id, MAX_ID_CHARS)
                writeText(output, packet.targetNodeId, MAX_NODE_ID_CHARS)
                output.writeLong(packet.createdAtWallMillis)
                output.writeInt(packet.attempts)
                output.writeLong(packet.nextAttemptAtWallMillis)
                output.writeShort(packet.fragments.size)
                packet.fragments.forEach { writeText(output, it, MAX_FRAGMENT_TEXT_CHARS) }
            }
        }
        bytes.toByteArray().takeIf { it.size in 8..MAX_ENCODED_BYTES }
    }.getOrNull()

    private fun decode(encoded: ByteArray, now: Long): List<PersistedIpRetryPacket>? = runCatching {
        require(encoded.size in 8..MAX_ENCODED_BYTES)
        DataInputStream(ByteArrayInputStream(encoded)).use { input ->
            require(input.readInt() == MAGIC)
            require(input.readUnsignedShort() == VERSION)
            val count = input.readUnsignedShort()
            require(count <= MAX_PENDING_PACKETS)
            val rows = ArrayList<PersistedIpRetryPacket>(count)
            repeat(count) {
                val id = readText(input, MAX_ID_CHARS)
                val target = readText(input, MAX_NODE_ID_CHARS)
                val created = input.readLong()
                val attempts = input.readInt()
                val nextAttempt = input.readLong()
                val fragmentCount = input.readUnsignedShort()
                require(fragmentCount in 1..MAX_FRAGMENTS)
                val fragments = List(fragmentCount) { readText(input, MAX_FRAGMENT_TEXT_CHARS) }
                val row = PersistedIpRetryPacket(id, target, fragments, created, attempts, nextAttempt)
                require(isStructurallyValid(row, now))
                rows += row
            }
            require(input.available() == 0)
            require(rows.map { it.id }.distinct().size == rows.size)
            rows
        }
    }.getOrNull()

    private fun writeText(output: DataOutputStream, value: String, maxChars: Int) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(value.isNotEmpty() && value.length <= maxChars && bytes.size <= maxChars * 4)
        output.writeShort(bytes.size)
        output.write(bytes)
    }

    private fun readText(input: DataInputStream, maxChars: Int): String {
        val size = input.readUnsignedShort()
        require(size in 1..maxChars * 4)
        val bytes = ByteArray(size)
        input.readFully(bytes)
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val value = decoder.decode(ByteBuffer.wrap(bytes)).toString()
        require(value.length <= maxChars)
        return value
    }

    companion object {
        private const val BLOB_KEY = "vpn-retry-queue-v1"
        private const val MAGIC = 0x4D4E4951 // MNIQ
        private const val VERSION = 1
        const val MAX_PENDING_PACKETS = IpRetryQueuePolicy.MAX_PENDING_PACKETS
        const val MAX_PENDING_AGE_MS = IpRetryQueuePolicy.MAX_PENDING_AGE_MS
        private const val MAX_RETRY_DELAY_MS = IpRetryQueuePolicy.MAX_RETRY_DELAY_MS
        private const val MAX_ATTEMPTS = IpRetryQueuePolicy.MAX_ATTEMPTS
        private const val MAX_PACKET_BYTES = IpRetryQueuePolicy.MAX_PACKET_BYTES
        private const val FRAGMENT_BYTES = IpRetryQueuePolicy.FRAGMENT_BYTES
        private const val MAX_FRAGMENTS = IpRetryQueuePolicy.MAX_FRAGMENTS
        private const val MAX_ID_CHARS = 20
        private const val MAX_NODE_ID_CHARS = 32
        private const val MAX_FRAGMENT_TEXT_CHARS = 128
        private const val MAX_ENCODED_BYTES = 64 * 1024
        private val PACKET_ID = Regex("[A-Za-z0-9_-]{12,20}")
        private val NODE_ID = Regex("[A-Za-z0-9_-]{16,32}")
        private val BASE64_URL = Regex("[A-Za-z0-9_-]+")
    }
}
