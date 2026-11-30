package com.meshnet.app

import android.util.Base64
import com.meshnet.app.roadmap.DurableIpRetryStore
import com.meshnet.app.roadmap.IpRetryQueueLoadResult
import com.meshnet.app.roadmap.IpCompletedPacketsLoadResult
import com.meshnet.app.roadmap.PersistedIpCompletedPacket
import com.meshnet.app.roadmap.IpRetryQueuePolicy
import com.meshnet.app.roadmap.PacketBounds
import com.meshnet.app.roadmap.AuthenticatedAddressClaim
import com.meshnet.app.roadmap.AddressConflictResolver
import com.meshnet.app.roadmap.FragmentRecord
import com.meshnet.app.roadmap.FragmentAssemblyPolicy
import com.meshnet.app.roadmap.PersistedIpRetryPacket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal object MeshIpAddress {
    fun forNodeId(nodeId: String): String {
        require(nodeId.matches(Regex("[A-Za-z0-9_-]{16,32}"))) { "Invalid mesh node identity" }
        val digest = MessageDigest.getInstance("SHA-256").digest(nodeId.toByteArray(Charsets.UTF_8))
        val rawHost = (((digest[0].toInt() and 0xff) shl 14) or
            ((digest[1].toInt() and 0xff) shl 6) or
            ((digest[2].toInt() and 0xff) ushr 2)) and 0x3fffff
        val host = if (rawHost <= 1) rawHost + 2 else rawHost
        return "100.${64 + ((host ushr 16) and 0x3f)}.${(host ushr 8) and 0xff}.${host and 0xff}"
    }

    fun isOverlayAddress(address: String): Boolean {
        val bytes = parse(address) ?: return false
        return (bytes[0].toInt() and 0xff) == 100 && (bytes[1].toInt() and 0xff) in 64..127
    }

    fun toIpv4Long(address: String): Long? {
        val bytes = parse(address) ?: return null
        if (!isOverlayAddress(address)) return null
        return bytes.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xffL) }
    }

    fun fromIpv4Long(value: Long): String? {
        if (value !in 0x64400001L..0x647ffffeL) return null
        return listOf(24, 16, 8, 0).joinToString(".") { shift -> ((value ushr shift) and 0xff).toString() }
    }

    /**
     * Selects a stable first candidate in CGNAT space and probes around active leases.
     * The selected lease is persisted and authenticated by the owner; peers never infer
     * another device's assignment from its node ID.
     */
    fun selectAvailableGroupAddress(groupId: String, nodeId: String, occupied: Set<Long>): String? {
        if (!groupId.matches(Regex("[a-f0-9]{64}")) ||
            !nodeId.matches(Regex("[A-Za-z0-9_-]{16,32}"))) return null
        val material = "meshnet-ipv4-lease-v1\n$groupId\n$nodeId".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(material)
        val start = (((digest[0].toLong() and 0xff) shl 14) or
            ((digest[1].toLong() and 0xff) shl 6) or
            ((digest[2].toLong() and 0xff) ushr 2)) % MAX_CGNAT_USABLE_HOSTS
        // With N occupied addresses, at most N+1 consecutive probes are required
        // to find a free one (unless the whole /10 space is exhausted). This avoids a
        // multi-million iteration worst case on a crowded or corrupted lease view.
        if (occupied.size.toLong() >= MAX_CGNAT_USABLE_HOSTS) return null
        for (probe in 0L..occupied.size.toLong()) {
            val host = ((start + probe) % MAX_CGNAT_USABLE_HOSTS) + 1L
            val candidate = CGNAT_BASE + host
            if (candidate !in occupied) return fromIpv4Long(candidate)
        }
        return null
    }

    private const val CGNAT_BASE = 0x64400000L // 100.64.0.0/10
    private const val MAX_CGNAT_USABLE_HOSTS = 0x3ffffeL // Skip network and final edge addresses.

    fun dnsNameForNodeId(nodeId: String): String {
        val bytes = Base64.decode(nodeId, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(bytes.size == 16)
        val canonical = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(canonical == nodeId) { "Node ID is not a canonical device-key fingerprint" }
        val label = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "node-$label.mesh"
    }

    fun nodeIdFromDnsName(name: String): String? {
        val label = name.lowercase().removeSuffix(".mesh").removePrefix("node-")
        if (!label.matches(Regex("[a-f0-9]{32}"))) return null
        val bytes = ByteArray(16) { index -> label.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun parse(address: String): ByteArray? {
        val parts = address.split('.')
        if (parts.size != 4) return null
        // Accept only canonical dotted-decimal octets. Signs, whitespace and leading
        // zeroes create alternate textual forms that are interpreted inconsistently by
        // some network APIs and must not be accepted at trust boundaries.
        if (parts.any { part ->
                part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' } ||
                    (part.length > 1 && part[0] == '0')
            }) return null
        val values = parts.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        return ByteArray(4) { values[it].toByte() }
    }

    fun format(bytes: ByteArray, offset: Int = 0): String {
        if (offset < 0 || offset + 4 > bytes.size) return ""
        return (0..3).joinToString(".") { (bytes[offset + it].toInt() and 0xff).toString() }
    }
}

internal enum class MeshIpPacketSendResult {
    ACCEPTED,
    QUEUE_FULL,
    REJECTED,
    CANCELLED
}

internal enum class MeshIpPacketQueueWaitResult {
    AVAILABLE,
    TIMED_OUT,
    CANCELLED
}

/**
 * Pins one TUN packet's admission/retry lifecycle to the router active when that packet
 * was read. A group switch cancels the session; a queued packet can never fall through
 * to a newly attached group's router on retry.
 */
internal class MeshIpPacketAdmissionSession(
    private val router: MeshIpPacketRouter,
    private val isCurrent: () -> Boolean
) {
    fun send(packet: ByteArray): MeshIpPacketSendResult =
        if (isCurrent()) router.sendWithResult(packet) else MeshIpPacketSendResult.CANCELLED

    fun awaitCapacity(
        timeoutMillis: Long,
        shouldContinue: () -> Boolean
    ): MeshIpPacketQueueWaitResult =
        router.awaitPendingQueueCapacity(timeoutMillis) {
            shouldContinue() && isCurrent()
        }
}

internal enum class MeshIpPacketQueueWaitResult {
    AVAILABLE,
    TIMED_OUT,
    CANCELLED
}

/**
 * Split-tunnel IPv4 overlay for node-to-node traffic in 100.64.0.0/10.
 * Each IP packet is fragmented into bounded signed ephemeral MeshNet frames.
 */
internal class MeshIpPacketRouter(
    private val localNodeId: String,
    val localIp: String,
    private val sendToNode: (String, String) -> Boolean,
    private val resolveName: (String) -> String? = { null },
    private val forwardDnsQuery: (ByteArray) -> ByteArray? = { null },
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onTransportStatus: (String) -> Unit = {},
    private val retryQueueStore: DurableIpRetryStore? = null,
    private val wallClockMillis: () -> Long = System::currentTimeMillis,
    private val localAddressAnnouncement: (() -> String)? = null,
    private val verifyRemoteAddressClaim: (claimedGroupId: String, origin: String, address: String, generation: Long, issuedAt: Long, expiresAt: Long, keyFingerprint: String, signature: String) -> Boolean = { _, _, _, _, _, _, _, _ -> false },
    private val onRemoteAddressClaim: (origin: String, address: String, generation: Long, expiresAt: Long) -> Boolean = { _, _, _, _ -> true },
    /** Counts one logical overlay packet after durable queue acceptance or successful TUN delivery. */
    private val recordOverlayTraffic: (peerId: String, direction: String, payloadBytes: Long) -> Unit = { _, _, _ -> },
    private val deliverPacket: (ByteArray) -> Boolean
) {
    private data class Assembly(
        val count: Int,
        val parts: Array<ByteArray?>,
        var bytes: Int,
        val createdAt: Long,
        val expiresAt: Long
    )
    private data class NodeAddressRecord(
        val nodeId: String,
        val lastSeenAt: Long,
        val generation: Long,
        val authenticatedClaim: AuthenticatedAddressClaim?
    )
    private data class PendingPacket(
        val id: String,
        val targetNodeId: String,
        val fragments: List<String>,
        val createdAt: Long, // monotonic clock, reconstructed from persisted wall-clock age
        val createdAtWallMillis: Long,
        val attempts: Int,
        val nextAttemptAt: Long // monotonic deadline
    )
    private val nodesByIp = linkedMapOf<String, NodeAddressRecord>()
    // Remote collisions expire with their claims; our own address conflict remains fail-closed.
    private val conflicts = linkedMapOf<String, Long>()
    private val assemblies = linkedMapOf<String, Assembly>()
    // Outbound packets are kept in a bounded retry window. The production Android composition
    // persists this map through the current group's encrypted SQLite blob; tests may opt into memory-only mode.
    private val pendingPackets = linkedMapOf<String, PendingPacket>()
    // Recent receive IDs persist across process death to suppress sender retries after a lost ACK.
    private val completedPackets = linkedMapOf<String, Long>()
    private val completedAckAt = linkedMapOf<String, Long>()
    // Failed writes remain suppressed in memory but are never acknowledged until persisted.
    private val uncommittedCompletedPackets = linkedSetOf<String>()
    private val random = SecureRandom()
    private val pendingCapacityLock = ReentrantLock()
    private val pendingCapacityChanged = pendingCapacityLock.newCondition()
    private var pendingCapacityGeneration = 0L

    init {
        require(localNodeId.matches(Regex("[A-Za-z0-9_-]{16,32}")))
        require(MeshIpAddress.isOverlayAddress(localIp)) { "Mesh IP must be inside the CGNAT overlay range" }
        retryQueueStore?.let { durableStore ->
            val wallNow = wallClockMillis()
            val monotonicNow = nowMillis()
            require(wallNow > 0L) { "Wall clock unavailable for durable VPN retry recovery" }
            when (val loaded = durableStore.load(wallNow)) {
                is IpRetryQueueLoadResult.Corrupt -> throw IllegalStateException(
                    "Encrypted VPN retry queue rejected (${loaded.reasonCode}); refusing to resume stale packets"
                )
                is IpRetryQueueLoadResult.Loaded -> {
                    require(loaded.packets.size <= MAX_PENDING_PACKETS)
                    loaded.packets.forEach { saved ->
                        val age = wallNow - saved.createdAtWallMillis
                        require(age in 0L..MAX_PENDING_AGE_MS) { "Persisted VPN retry packet has invalid age" }
                        val remainingDelay = (saved.nextAttemptAtWallMillis - wallNow).coerceAtLeast(0L)
                        pendingPackets[saved.id] = PendingPacket(
                            id = saved.id, targetNodeId = saved.targetNodeId, fragments = saved.fragments,
                            createdAt = monotonicNow - age, createdAtWallMillis = saved.createdAtWallMillis,
                            attempts = saved.attempts, nextAttemptAt = monotonicNow + remainingDelay
                        )
                    }
                    if (loaded.expiredPackets > 0) onTransportStatus(
                        "Discarded ${loaded.expiredPackets} expired encrypted VPN retry packet(s) during recovery"
                    )
                    if (loaded.packets.isNotEmpty()) onTransportStatus(
                        "Restored ${loaded.packets.size} encrypted pending VPN packet(s); retry only after authenticated mesh routes are available"
                    )
                }
            }
            when (val loadedCompleted = durableStore.loadCompletedPackets(wallNow)) {
                is IpCompletedPacketsLoadResult.Corrupt -> throw IllegalStateException(
                    "Encrypted VPN duplicate-suppression ledger rejected (${loadedCompleted.reasonCode}); refusing to resume without receiver replay state"
                )
                is IpCompletedPacketsLoadResult.Loaded -> {
                    require(loadedCompleted.packets.size <= MAX_COMPLETED_PACKETS)
                    loadedCompleted.packets.forEach { saved ->
                        val age = wallNow - saved.completedAtWallMillis
                        require(age in 0L..COMPLETED_PACKET_TTL_MS) {
                            "Persisted VPN completed-packet record has invalid age"
                        }
                        val key = "${saved.sourceNodeId}:${saved.packetId}"
                        completedPackets[key] = monotonicNow - age
                        // Allow the first duplicate after restart to recover a possibly-lost ACK.
                        completedAckAt[key] = (monotonicNow - ACK_REPEAT_INTERVAL_MS).coerceAtLeast(0L)
                    }
                    if (loadedCompleted.expiredPackets > 0) onTransportStatus(
                        "Expired ${loadedCompleted.expiredPackets} VPN duplicate-suppression record(s) during recovery"
                    )
                }
            }
        }
    }

    fun announcement(): String = localAddressAnnouncement?.invoke() ?: "~IP1A|$localIp"

    @Synchronized
    fun accept(origin: String, message: String): Boolean {
        val now = nowMillis()
        pruneKnownNodes(now)
        pruneCompletedPackets(now)
        if (message.startsWith("~IP1A2|")) {
            val fields = message.split('|')
            if (fields.size == 8) {
                val address = fields[2]
                val generation = fields[3].toLongOrNull() ?: return true
                val issuedAt = fields[4].toLongOrNull() ?: return true
                val expiresAt = fields[5].toLongOrNull() ?: return true
                val verified = runCatching {
                    fields[1].matches(Regex("[a-f0-9]{64}")) && MeshIpAddress.isOverlayAddress(address) &&
                        verifyRemoteAddressClaim(fields[1], origin, address, generation, issuedAt, expiresAt, fields[6], fields[7])
                }.getOrDefault(false)
                if (verified) {
                    val ipv4 = MeshIpAddress.toIpv4Long(address)
                    val signature = runCatching {
                        Base64.decode(fields[7], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                    }.getOrNull()
                    val claim = if (ipv4 != null && signature != null) AuthenticatedAddressClaim(
                        peerId = origin,
                        publicKeyFingerprint = fields[6],
                        ipv4 = ipv4,
                        generation = generation,
                        issuedAt = issuedAt,
                        expiresAt = expiresAt,
                        signature = signature
                    ) else null
                    if (claim == null) {
                        onTransportStatus("Rejected VPN address claim from ${origin.take(8)}: verified claim metadata is incomplete")
                    } else {
                        val persisted = runCatching {
                            onRemoteAddressClaim(origin, address, generation, expiresAt)
                        }.getOrDefault(false)
                        if (persisted) {
                            observeNode(origin, address, generation, claim)
                        } else {
                            markAddressConflictIfPresent(origin, address)
                            onTransportStatus("Rejected VPN address claim from ${origin.take(8)}: durable lease could not be committed")
                        }
                    }
                }
            }
            return true
        }
        if (message.startsWith("~IP1A|")) {
            val fields = message.split('|')
            // Legacy address claims remain supported only for the historical deterministic
            // address. Production leases use a signed, expiring v2 claim.
            if (fields.size == 2 && MeshIpAddress.isOverlayAddress(fields[1]) &&
                fields[1] == MeshIpAddress.forNodeId(origin)) observeNode(origin, fields[1], 0L, null)
            return true
        }
        if (message.startsWith("~IP1K|")) {
            val fields = message.split('|')
            if (fields.size != 2 || !fields[1].matches(Regex("[A-Za-z0-9_-]{12,20}"))) return true
            val pending = pendingPackets[fields[1]]
            if (pending != null && pending.targetNodeId == origin) {
                val remaining = pendingPackets.values.filterNot { it.id == pending.id }
                if (persistPendingPackets(remaining)) {
                    pendingPackets.remove(fields[1])
                    signalPendingQueueCapacityChanged()
                    onTransportStatus("VPN packet ${fields[1]} acknowledged by ${origin.take(8)}")
                } else {
                    onTransportStatus("VPN packet ${fields[1]} ACK received but retry-queue removal could not be committed; duplicate-safe retry retained")
                }
            }
            return true
        }
        if (!message.startsWith("~IP1P|")) return false
        val fields = message.split('|', limit = 5)
        if (fields.size != 5) return true
        val packetId = fields[1]
        val index = fields[2].toIntOrNull()
        val count = fields[3].toIntOrNull()
        if (!packetId.matches(Regex("[A-Za-z0-9_-]{12,20}")) ||
            index == null || count == null || count !in 1..MAX_CHUNKS || index !in 0 until count
        ) return true
        val key = "$origin:$packetId"
        // A repeated fragment for a recently completed packet is an implicit request to
        // repeat its ACK; it must not deliver the IP packet to the TUN stack a second time.
        val completedAt = completedPackets[key]
        if (completedAt != null) {
            if (key in uncommittedCompletedPackets) {
                if (persistCompletedPacketSnapshot(completedPackets, now)) {
                    uncommittedCompletedPackets.remove(key)
                } else {
                    onTransportStatus("VPN packet $packetId remains locally deduplicated but its replay record is not durable; ACK withheld")
                    return true
                }
            }
            val lastAckAt = completedAckAt[key] ?: completedAt
            if (now - lastAckAt >= ACK_REPEAT_INTERVAL_MS) {
                completedAckAt[key] = now
                sendPacketAck(origin, packetId)
            }
            return true
        }
        val chunk = runCatching {
            Base64.decode(fields[4], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return true
        if (chunk.isEmpty() || chunk.size > FRAGMENT_BYTES) return true
        pruneAssemblies(now)
        var assembly = assemblies[key]
        if (assembly == null) {
            if (assemblies.size >= MAX_ASSEMBLIES) {
                assemblies.minByOrNull { it.value.createdAt }?.key?.let(assemblies::remove)
            }
            assembly = Assembly(count, arrayOfNulls(count), 0, now, now + ASSEMBLY_TTL_MS)
            assemblies[key] = assembly
        }
        if (assembly.count != count) { assemblies.remove(key); return true }
        if (assembly.expiresAt <= now) { assemblies.remove(key); return true }
        val existing = assembly.parts[index]
        if (existing != null) {
            val oldRecord = FragmentRecord(packetId, index, count, sha256Hex(existing), assembly.expiresAt)
            val incomingRecord = FragmentRecord(packetId, index, count, sha256Hex(chunk), assembly.expiresAt)
            if (!FragmentAssemblyPolicy.acceptDuplicate(oldRecord, incomingRecord)) {
                assemblies.remove(key)
                onTransportStatus("Rejected conflicting duplicate VPN fragment $packetId/$index")
                return true
            }
        }
        if (existing == null) {
            assembly.parts[index] = chunk
            assembly.bytes += chunk.size
        }
        if (assembly.bytes > MAX_PACKET_BYTES) { assemblies.remove(key); return true }
        if (assembly.parts.all { it != null }) {
            val packet = ByteArray(assembly.bytes)
            var offset = 0
            assembly.parts.forEach { part ->
                val data = part ?: return true
                data.copyInto(packet, offset)
                offset += data.size
            }
            assemblies.remove(key)
            val header = parseHeader(packet) ?: return true
            if (localIp !in conflicts && header.destination == localIp &&
                nodesByIp[header.source]?.nodeId == origin
            ) {
                refreshKnownNode(origin)
                if (completedPackets.size >= MAX_COMPLETED_PACKETS) {
                    onTransportStatus(
                        "VPN receive replay ledger is full; packet $packetId was not delivered or acknowledged (retry after records expire)"
                    )
                    return true
                }
                val delivered = runCatching { deliverPacket(packet) }.getOrDefault(false)
                if (delivered) {
                    runCatching { recordOverlayTraffic(origin, "DOWNLOAD", packet.size.toLong()) }
                    if (rememberCompletedPacket(key, packetId, now)) {
                        sendPacketAck(origin, packetId)
                    } else {
                        onTransportStatus(
                            "VPN packet $packetId was delivered but its duplicate-suppression record could not be committed; ACK withheld"
                        )
                    }
                } else {
                    onTransportStatus("VPN packet $packetId was reassembled but could not be delivered to the local TUN stack")
                }
            }
        }
        return true
    }

    @Synchronized
    fun send(packet: ByteArray): Boolean =
        sendWithResult(packet) == MeshIpPacketSendResult.ACCEPTED

    /**
     * Classifies transient retry-queue pressure separately from permanent packet rejection.
     * The TUN reader may pause only for QUEUE_FULL; malformed packets, missing routes and
     * persistence failures remain immediate, visible rejections.
     */
    @Synchronized
    fun sendWithResult(packet: ByteArray): MeshIpPacketSendResult {
        val now = nowMillis()
        pruneKnownNodes(now)
        pruneCompletedPackets(now)
        val header = parseHeader(packet) ?: return MeshIpPacketSendResult.REJECTED
        if (header.source != localIp || !MeshIpAddress.isOverlayAddress(header.destination) || localIp in conflicts) {
            return MeshIpPacketSendResult.REJECTED
        }
        if (header.destination == DNS_SERVICE_IP && header.protocol == IP_PROTOCOL_UDP && isDnsQuery(packet, header)) {
            val response = buildDnsResponse(packet, header, DNS_SERVICE_IP) ?: return MeshIpPacketSendResult.ACCEPTED
            return if (deliverPacketSafely(response)) MeshIpPacketSendResult.ACCEPTED else MeshIpPacketSendResult.REJECTED
        }
        if (header.destination == localIp) {
            val response = if (header.protocol == IP_PROTOCOL_UDP && isDnsQuery(packet, header)) {
                buildDnsResponse(packet, header) ?: return MeshIpPacketSendResult.ACCEPTED
            } else {
                packet
            }
            return if (deliverPacketSafely(response)) MeshIpPacketSendResult.ACCEPTED else MeshIpPacketSendResult.REJECTED
        }
        if (header.destination in conflicts) return MeshIpPacketSendResult.REJECTED
        val target = nodesByIp[header.destination]?.nodeId ?: return MeshIpPacketSendResult.REJECTED
        if (pendingPackets.size >= MAX_PENDING_PACKETS) {
            onTransportStatus("VPN retry queue is full; packet to ${target.take(8)} is waiting for queue capacity")
            return MeshIpPacketSendResult.QUEUE_FULL
        }
        val count = (packet.size + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES
        if (count !in 1..MAX_CHUNKS) return MeshIpPacketSendResult.REJECTED
        val id = newPacketId()
        val fragments = (0 until count).map { index ->
            val start = index * FRAGMENT_BYTES
            val end = minOf(packet.size, start + FRAGMENT_BYTES)
            val chunk = Base64.encodeToString(
                packet.copyOfRange(start, end), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            "~IP1P|$id|$index|$count|$chunk"
        }
        if (fragments.any { it.toByteArray(Charsets.UTF_8).size > MAX_PAYLOAD_BYTES }) {
            return MeshIpPacketSendResult.REJECTED
        }
        val createdAtWall = wallClockMillis()
        if (createdAtWall <= 0L) return MeshIpPacketSendResult.REJECTED
        val pending = PendingPacket(
            id = id,
            targetNodeId = target,
            fragments = fragments,
            createdAt = now,
            createdAtWallMillis = createdAtWall,
            attempts = 1,
            nextAttemptAt = now + RETRY_DELAYS_MS.first()
        )
        // Commit the bounded retry row before network I/O so a process death cannot lose an accepted packet.
        if (!persistPendingPackets(pendingPackets.values + pending, now)) {
            onTransportStatus("VPN packet $id was not sent because its encrypted retry state could not be committed")
            return MeshIpPacketSendResult.REJECTED
        }
        // Enqueue before dispatch so a fast response cannot race an absent pending entry.
        pendingPackets[id] = pending
        // Record the logical packet exactly once. Fragment retries are not counted again.
        runCatching { recordOverlayTraffic(target, "UPLOAD", packet.size.toLong()) }
        dispatchFragments(pending)
        return MeshIpPacketSendResult.ACCEPTED
    }

    private fun deliverPacketSafely(packet: ByteArray): Boolean =
        runCatching { deliverPacket(packet) }.getOrDefault(false)

    /** Retry due packets with bounded attempts, age and queue size. Call from the service ticker. */
    @Synchronized
    fun tick(now: Long = nowMillis()): Int {
        pruneKnownNodes(now)
        pruneAssemblies(now)
        pruneCompletedPackets(now)
        var actions = 0
        // The service invokes tick on its handler thread. Limit work per tick so a full
        // retry queue cannot enqueue hundreds of fragments in one main-thread callback.
        for (pending in pendingPackets.values.toList()) {
            if (actions >= MAX_RETRY_ACTIONS_PER_TICK) break
            if (now - pending.createdAt > MAX_PENDING_AGE_MS) {
                val remaining = pendingPackets.values.filterNot { it.id == pending.id }
                if (persistPendingPackets(remaining, now)) {
                    pendingPackets.remove(pending.id)
                    signalPendingQueueCapacityChanged()
                    onTransportStatus("VPN packet ${pending.id} expired before receiver acknowledgement")
                } else {
                    onTransportStatus("VPN packet ${pending.id} expiry could not be committed; it remains quarantined from retry")
                }
                actions++
            } else if (now >= pending.nextAttemptAt) {
                if (pending.attempts >= MAX_ATTEMPTS) {
                    val remaining = pendingPackets.values.filterNot { it.id == pending.id }
                    if (persistPendingPackets(remaining, now)) {
                        pendingPackets.remove(pending.id)
                        signalPendingQueueCapacityChanged()
                        onTransportStatus("VPN packet ${pending.id} failed after $MAX_ATTEMPTS bounded attempts")
                    } else {
                        onTransportStatus("VPN packet ${pending.id} terminal state could not be committed; retry remains paused")
                    }
                } else {
                    val nextAttempts = pending.attempts + 1
                    val delayIndex = (nextAttempts - 1).coerceAtMost(RETRY_DELAYS_MS.lastIndex)
                    val updated = pending.copy(
                        attempts = nextAttempts,
                        nextAttemptAt = now + RETRY_DELAYS_MS[delayIndex]
                    )
                    val staged = pendingPackets.values.map { if (it.id == pending.id) updated else it }
                    if (persistPendingPackets(staged, now)) {
                        pendingPackets[pending.id] = updated
                        dispatchFragments(updated)
                    } else {
                        onTransportStatus("VPN packet ${pending.id} retry paused because the encrypted attempt update could not be committed")
                    }
                }
                actions++
            }
        }
        return actions
    }

    @Synchronized
    fun pendingPacketCount(): Int = pendingPackets.size

    /**
     * Wait for a bounded retry-queue slot without holding the router monitor.
     * Capacity changes are signalled only after a durable ACK removal or durable expiry/
     * terminal removal; a generation check closes the lost-wakeup race.
     */
    fun awaitPendingQueueCapacity(
        timeoutMillis: Long,
        shouldContinue: () -> Boolean
    ): MeshIpPacketQueueWaitResult {
        require(timeoutMillis >= 0L) { "Queue-capacity wait timeout must not be negative" }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            if (!shouldContinue()) return MeshIpPacketQueueWaitResult.CANCELLED
            val observedGeneration = pendingCapacityLock.withLock { pendingCapacityGeneration }
            if (!shouldContinue()) return MeshIpPacketQueueWaitResult.CANCELLED
            if (pendingPacketCount() < MAX_PENDING_PACKETS) {
                return if (shouldContinue()) {
                    MeshIpPacketQueueWaitResult.AVAILABLE
                } else {
                    MeshIpPacketQueueWaitResult.CANCELLED
                }
            }
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) {
                return if (shouldContinue()) {
                    MeshIpPacketQueueWaitResult.TIMED_OUT
                } else {
                    MeshIpPacketQueueWaitResult.CANCELLED
                }
            }
            try {
                pendingCapacityLock.withLock {
                    if (shouldContinue() && pendingCapacityGeneration == observedGeneration) {
                        pendingCapacityChanged.awaitNanos(remainingNanos)
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return MeshIpPacketQueueWaitResult.CANCELLED
            }
        }
    }

    /** Wake a TUN reader waiting for capacity when its VPN/overlay session is stopping. */
    fun wakePendingQueueWaiters() = signalPendingQueueCapacityChanged()

    private fun signalPendingQueueCapacityChanged() {
        pendingCapacityLock.withLock {
            pendingCapacityGeneration += 1L
            pendingCapacityChanged.signalAll()
        }
    }

    fun hasDurableRetryQueue(): Boolean = retryQueueStore != null

    private fun persistPendingPackets(
        packets: Collection<PendingPacket>,
        monotonicNow: Long = nowMillis()
    ): Boolean {
        val store = retryQueueStore ?: return true // explicit test-only/in-memory mode
        val wallNow = wallClockMillis()
        if (wallNow <= 0L) return false
        val persisted = packets.map { packet ->
            PersistedIpRetryPacket(
                id = packet.id,
                targetNodeId = packet.targetNodeId,
                fragments = packet.fragments,
                createdAtWallMillis = packet.createdAtWallMillis,
                attempts = packet.attempts,
                nextAttemptAtWallMillis = wallNow + (packet.nextAttemptAt - monotonicNow).coerceAtLeast(0L)
            )
        }
        return store.save(persisted, wallNow)
    }

    private fun dispatchFragments(packet: PendingPacket) {
        var accepted = 0
        packet.fragments.forEach { fragment -> if (sendToNode(packet.targetNodeId, fragment)) accepted++ }
        if (accepted != packet.fragments.size) {
            onTransportStatus(
                "VPN packet ${packet.id} queued for retry: accepted $accepted/${packet.fragments.size} fragments on attempt ${packet.attempts}"
            )
        } else if (packet.attempts == 1) {
            onTransportStatus("VPN packet ${packet.id} fragments queued; waiting for receiver acknowledgement")
        }
    }

    private fun sendPacketAck(destination: String, packetId: String) {
        if (!sendToNode(destination, "~IP1K|$packetId")) {
            onTransportStatus("VPN packet acknowledgement $packetId could not be queued; duplicate fragments will request it again")
        }
    }

    private fun newPacketId(): String {
        repeat(MAX_ID_ATTEMPTS) {
            val id = Base64.encodeToString(
                ByteArray(9).also(random::nextBytes), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            if (id !in pendingPackets) return id
        }
        throw IllegalStateException("Unable to allocate a unique VPN packet ID")
    }

    @Synchronized
    fun knownNodeCount(): Int {
        pruneKnownNodes()
        return nodesByIp.size
    }

    @Synchronized fun hasAddressConflict(): Boolean = localIp in conflicts

    @Synchronized
    fun addressForNode(nodeId: String): String? {
        pruneKnownNodes()
        return nodesByIp.entries.firstOrNull { it.value.nodeId == nodeId }?.key
    }

    private fun markAddressConflictIfPresent(origin: String, address: String) {
        if (address == localIp) {
            conflicts[localIp] = Long.MAX_VALUE
            nodesByIp.remove(localIp)
            onTransportStatus("VPN address conflict detected for the local lease; overlay traffic is paused")
            return
        }
        val existing = nodesByIp[address]
        if (existing != null && existing.nodeId != origin) {
            nodesByIp.remove(address)
            conflicts[address] = nowMillis()
            onTransportStatus("VPN address conflict detected between ${existing.nodeId.take(8)} and ${origin.take(8)}")
        }
    }

    private fun observeNode(
        origin: String,
        address: String,
        generation: Long,
        authenticatedClaim: AuthenticatedAddressClaim?
    ): Boolean {
        if (!origin.matches(Regex("[A-Za-z0-9_-]{16,32}")) || origin == localNodeId ||
            !MeshIpAddress.isOverlayAddress(address) || generation < 0L
        ) return false
        val previousForPeer = nodesByIp.entries.firstOrNull { it.value.nodeId == origin }
        if (previousForPeer != null) {
            if (generation > 0L && previousForPeer.value.generation > generation) return false
            if (generation > 0L && generation == previousForPeer.value.generation && previousForPeer.key != address) {
                nodesByIp.remove(previousForPeer.key)
                conflicts[previousForPeer.key] = nowMillis()
                return false
            }
        }
        if (address == localIp) { conflicts[localIp] = Long.MAX_VALUE; nodesByIp.remove(localIp); return false }
        val existing = nodesByIp[address]
        if (existing != null && existing.nodeId != origin) {
            // Generations are peer-local counters. The resolver deliberately refuses to
            // select a winner across distinct peers; preserve the conflict and fail closed.
            val winner = existing.authenticatedClaim?.let { previous ->
                authenticatedClaim?.let { candidate -> AddressConflictResolver.winner(previous, candidate) }
            }
            if (winner == null) {
                nodesByIp.remove(address)
                conflicts[address] = nowMillis()
                onTransportStatus("VPN address conflict detected; neither peer was selected as the winner")
                return false
            }
            if (winner.peerId != origin) return false
        }
        if (address in conflicts) return false
        nodesByIp.entries.removeAll { it.value.nodeId == origin && it.key != address }
        nodesByIp[address] = NodeAddressRecord(
            origin,
            nowMillis(),
            maxOf(generation, previousForPeer?.value?.generation ?: 0L),
            authenticatedClaim ?: previousForPeer?.value?.authenticatedClaim
        )
        while (nodesByIp.size > MAX_NODES) {
            val oldest = nodesByIp.minByOrNull { it.value.lastSeenAt }?.key
            oldest?.let(nodesByIp::remove)
        }
        return true
    }

    private fun refreshKnownNode(origin: String) {
        val entry = nodesByIp.entries.firstOrNull { it.value.nodeId == origin } ?: return
        nodesByIp[entry.key] = entry.value.copy(lastSeenAt = nowMillis())
    }

    private fun pruneKnownNodes(now: Long = nowMillis()) {
        nodesByIp.entries.removeAll { now - it.value.lastSeenAt > NODE_ADDRESS_TTL_MS }
        conflicts.entries.removeAll { (address, observedAt) ->
            address != localIp && now - observedAt > NODE_ADDRESS_TTL_MS
        }
    }

    private fun parseHeader(packet: ByteArray): Header? {
        if (!PacketBounds.accepts(packet.size, TUN_MTU_BYTES) || packet.size !in IPV4_HEADER_BYTES..MAX_PACKET_BYTES) return null
        if ((packet[0].toInt() ushr 4) != 4) return null
        val headerLength = (packet[0].toInt() and 0x0f) * 4
        if (headerLength < IPV4_HEADER_BYTES || headerLength > packet.size) return null
        val total = ((packet[2].toInt() and 0xff) shl 8) or (packet[3].toInt() and 0xff)
        if (total != packet.size || total < headerLength) return null
        if (!hasValidIpv4Checksum(packet, headerLength)) return null
        val source = MeshIpAddress.format(packet, 12)
        val destination = MeshIpAddress.format(packet, 16)
        if (!MeshIpAddress.isOverlayAddress(source) || !MeshIpAddress.isOverlayAddress(destination)) return null
        return Header(source, destination, packet[9].toInt() and 0xff, headerLength)
    }

    private fun isDnsQuery(packet: ByteArray, header: Header): Boolean {
        val udp = header.headerLength
        if (packet.size < udp + UDP_HEADER_BYTES) return false
        val destinationPort = readU16(packet, udp + 2)
        return destinationPort == DNS_PORT
    }

    private fun buildDnsResponse(packet: ByteArray, header: Header, resolverAddress: String = localIp): ByteArray? {
        val udpOffset = header.headerLength
        val udpLength = readU16(packet, udpOffset + 4)
        if (udpLength < UDP_HEADER_BYTES + DNS_HEADER_BYTES || udpOffset + udpLength > packet.size) return null
        val queryOffset = udpOffset + UDP_HEADER_BYTES
        val query = packet.copyOfRange(queryOffset, udpOffset + udpLength)
        if (query.size < DNS_HEADER_BYTES) return null
        val requestFlags = readU16(query, 2)
        if ((requestFlags and DNS_QR) != 0 || (requestFlags and DNS_OPCODE_MASK) != 0 || readU16(query, 4) != 1) {
            return null
        }
        var cursor = DNS_HEADER_BYTES
        val labels = mutableListOf<String>()
        while (cursor < query.size) {
            val length = query[cursor++].toInt() and 0xff
            if (length == 0) break
            if (length > 63 || cursor + length > query.size) return null
            labels.add(String(query, cursor, length, Charsets.US_ASCII))
            cursor += length
        }
        if (cursor + 4 > query.size || labels.isEmpty()) return null
        val questionEnd = cursor + 4
        val question = query.copyOfRange(DNS_HEADER_BYTES, questionEnd)
        val name = labels.joinToString(".").lowercase()
        val qtype = readU16(query, cursor)
        val qclass = readU16(query, cursor + 2)
        val isMeshName = name.endsWith(".mesh")
        if (!isMeshName) {
            val forwarded = runCatching { forwardDnsQuery(query) }.getOrNull()
            if (forwarded != null && forwarded.size in DNS_HEADER_BYTES..MAX_DNS_PAYLOAD_BYTES) {
                return buildDnsIpPacket(packet, header, resolverAddress, forwarded)
            }
        }
        val resolved = if (isMeshName && qtype == DNS_TYPE_A && qclass == DNS_CLASS_IN) resolveName(name) else null
        val answer = resolved?.let(MeshIpAddress::parse)
        val rcode = when {
            !isMeshName -> DNS_RCODE_SERVER_FAILURE
            qclass != DNS_CLASS_IN -> DNS_RCODE_NOT_IMPLEMENTED
            qtype != DNS_TYPE_A -> DNS_RCODE_NO_ERROR
            answer == null -> DNS_RCODE_NAME_ERROR
            else -> DNS_RCODE_NO_ERROR
        }
        val dns = ByteArray(DNS_HEADER_BYTES + question.size + if (answer != null) DNS_ANSWER_BYTES else 0)
        query.copyInto(dns, 0, 0, 2)
        val queryFlags = readU16(query, 2)
        writeU16(dns, 2, DNS_QR or (queryFlags and DNS_RD) or DNS_RA or rcode)
        writeU16(dns, 4, 1)
        writeU16(dns, 6, if (answer != null) 1 else 0)
        question.copyInto(dns, DNS_HEADER_BYTES)
        if (answer != null) {
            var out = DNS_HEADER_BYTES + question.size
            dns[out++] = 0xC0.toByte(); dns[out++] = 0x0C
            writeU16(dns, out, DNS_TYPE_A); out += 2
            writeU16(dns, out, DNS_CLASS_IN); out += 2
            dns[out++] = 0; dns[out++] = 0; dns[out++] = 0; dns[out++] = 60
            writeU16(dns, out, 4); out += 2
            answer.copyInto(dns, out)
        }
        return buildDnsIpPacket(packet, header, resolverAddress, dns)
    }

    private fun buildDnsIpPacket(
        packet: ByteArray,
        header: Header,
        resolverAddress: String,
        dnsPayload: ByteArray
    ): ByteArray? {
        if (dnsPayload.size !in DNS_HEADER_BYTES..MAX_DNS_PAYLOAD_BYTES) return null
        val udpOffset = header.headerLength
        val sourcePort = readU16(packet, udpOffset)
        val response = ByteArray(IPV4_HEADER_BYTES + UDP_HEADER_BYTES + dnsPayload.size)
        response[0] = 0x45
        writeU16(response, 2, response.size)
        writeU16(response, 4, random.nextInt(0xffff))
        response[8] = 64
        response[9] = IP_PROTOCOL_UDP.toByte()
        MeshIpAddress.parse(resolverAddress)!!.copyInto(response, 12)
        MeshIpAddress.parse(header.source)!!.copyInto(response, 16)
        writeU16(response, 10, ipv4Checksum(response, IPV4_HEADER_BYTES))
        writeU16(response, IPV4_HEADER_BYTES, DNS_PORT)
        writeU16(response, IPV4_HEADER_BYTES + 2, sourcePort)
        writeU16(response, IPV4_HEADER_BYTES + 4, UDP_HEADER_BYTES + dnsPayload.size)
        dnsPayload.copyInto(response, IPV4_HEADER_BYTES + UDP_HEADER_BYTES)
        return response
    }

    private fun hasValidIpv4Checksum(packet: ByteArray, length: Int): Boolean {
        if (length < IPV4_HEADER_BYTES || length % 2 != 0 || length > packet.size) return false
        var sum = 0L
        var index = 0
        while (index < length) {
            sum += readU16(packet, index).toLong()
            index += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return (sum and 0xffff) == 0xffffL
    }

    private fun ipv4Checksum(packet: ByteArray, length: Int): Int {
        var sum = 0L
        var index = 0
        while (index < length) {
            if (index != 10) sum += readU16(packet, index).toLong()
            index += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 8) and 0xff).toByte()
        bytes[offset + 1] = (value and 0xff).toByte()
    }

    private fun pruneAssemblies(now: Long = nowMillis()) {
        assemblies.entries.removeAll { it.value.expiresAt <= now }
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun pruneCompletedPackets(now: Long) {
        val expiredKeys = completedPackets.filterValues { now - it > COMPLETED_PACKET_TTL_MS }.keys
        if (expiredKeys.isEmpty()) return
        val updated = LinkedHashMap(completedPackets)
        expiredKeys.forEach(updated::remove)
        if (!persistCompletedPacketSnapshot(updated, now)) {
            onTransportStatus("Expired VPN duplicate-suppression records could not be pruned from encrypted storage")
            return
        }
        completedPackets.clear()
        completedPackets.putAll(updated)
        completedAckAt.keys.retainAll(updated.keys)
        uncommittedCompletedPackets.retainAll(updated.keys)
    }

    private fun rememberCompletedPacket(key: String, packetId: String, now: Long): Boolean {
        if (key in completedPackets) return key !in uncommittedCompletedPackets
        if (completedPackets.size >= MAX_COMPLETED_PACKETS) return false
        val updated = LinkedHashMap(completedPackets)
        updated[key] = now
        if (!persistCompletedPacketSnapshot(updated, now)) {
            // Preserve in-process dedupe and retry the durable commit when duplicate fragments arrive.
            completedPackets[key] = now
            completedAckAt[key] = now
            uncommittedCompletedPackets += key
            return false
        }
        completedPackets.clear()
        completedPackets.putAll(updated)
        completedAckAt[key] = now
        uncommittedCompletedPackets.remove(key)
        return true
    }

    private fun persistCompletedPacketSnapshot(
        snapshot: Map<String, Long>,
        monotonicNow: Long
    ): Boolean {
        val store = retryQueueStore ?: return true // explicit test-only/in-memory mode
        val wallNow = wallClockMillis()
        if (wallNow <= 0L) return false
        val persisted = mutableListOf<PersistedIpCompletedPacket>()
        for ((key, completedAt) in snapshot) {
            val separator = key.indexOf(':')
            if (separator <= 0 || separator == key.lastIndex) return false
            val sourceNodeId = key.substring(0, separator)
            val packetId = key.substring(separator + 1)
            val age = (monotonicNow - completedAt).coerceIn(0L, COMPLETED_PACKET_TTL_MS)
            val completedAtWall = wallNow - age
            if (completedAtWall <= 0L) return false
            persisted += PersistedIpCompletedPacket(packetId, sourceNodeId, completedAtWall)
        }
        return store.saveCompletedPackets(persisted, wallNow)
    }

    private data class Header(val source: String, val destination: String, val protocol: Int, val headerLength: Int)

    companion object {
        const val IPV4_HEADER_BYTES = 20
        const val MAX_PACKET_BYTES = IpRetryQueuePolicy.MAX_PACKET_BYTES
        private const val TUN_MTU_BYTES = 1500
        const val FRAGMENT_BYTES = IpRetryQueuePolicy.FRAGMENT_BYTES
        const val MAX_PAYLOAD_BYTES = 120
        const val DNS_SERVICE_IP = "100.64.0.1"
        const val MAX_DNS_PAYLOAD_BYTES = 1_472
        private const val IP_PROTOCOL_UDP = 17
        private const val DNS_PORT = 53
        private const val DNS_TYPE_A = 1
        private const val DNS_CLASS_IN = 1
        private const val DNS_HEADER_BYTES = 12
        private const val DNS_ANSWER_BYTES = 16
        private const val UDP_HEADER_BYTES = 8
        private const val DNS_QR = 0x8000
        private const val DNS_RD = 0x0100
        private const val DNS_OPCODE_MASK = 0x7800
        private const val DNS_RA = 0x0080
        private const val DNS_RCODE_NO_ERROR = 0
        private const val DNS_RCODE_SERVER_FAILURE = 2
        private const val DNS_RCODE_NAME_ERROR = 3
        private const val DNS_RCODE_NOT_IMPLEMENTED = 4
        private const val MAX_CHUNKS = (MAX_PACKET_BYTES + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES
        private const val MAX_ASSEMBLIES = 64
        private const val MAX_NODES = 1024
        private const val MAX_PENDING_PACKETS = IpRetryQueuePolicy.MAX_PENDING_PACKETS
        private const val MAX_RETRY_ACTIONS_PER_TICK = 1
        private const val MAX_ATTEMPTS = IpRetryQueuePolicy.MAX_ATTEMPTS // one initial dispatch plus three retries
        private const val MAX_ID_ATTEMPTS = 8
        private const val MAX_COMPLETED_PACKETS = IpRetryQueuePolicy.MAX_COMPLETED_PACKETS
        private const val NODE_ADDRESS_TTL_MS = 180_000L
        private const val ASSEMBLY_TTL_MS = 15_000L
        private const val COMPLETED_PACKET_TTL_MS = IpRetryQueuePolicy.COMPLETED_PACKET_TTL_MS
        private const val ACK_REPEAT_INTERVAL_MS = 300L
        private const val MAX_PENDING_AGE_MS = IpRetryQueuePolicy.MAX_PENDING_AGE_MS
        private val RETRY_DELAYS_MS = longArrayOf(400L, 800L, IpRetryQueuePolicy.MAX_RETRY_DELAY_MS)
    }
}
