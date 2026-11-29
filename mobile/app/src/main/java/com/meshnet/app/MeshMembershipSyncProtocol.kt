package com.meshnet.app

import android.util.Base64
import java.security.MessageDigest

/**
 * Crash-resumable paged synchronization for the signed, append-only membership journal.
 * A peer cursor is committed only after every event in its page has been verified and stored.
 * Incomplete chunks are disposable: after process death the same page is requested again.
 * This protocol reconciles observed replicas; it does not establish global membership consensus.
 */
internal class MeshMembershipSyncProtocol(
    private val groupId: String,
    private val localNodeId: String,
    private val store: MeshGroupMembershipStore,
    private val send: (destination: String?, payload: String) -> Boolean,
    private val onEvent: (String) -> Unit = {}
) {
    private data class Assembly(
        val count: Int,
        val eventCursor: Long,
        val createdAt: Long,
        val chunks: MutableMap<Int, String> = mutableMapOf()
    )
    private data class PageState(
        val storeId: String,
        val cursor: Long,
        val nextCursor: Long,
        val expectedEvents: Int,
        val hasMore: Boolean,
        val createdAt: Long,
        val completedTokens: MutableMap<String, Long>
    )
    private data class PendingRequest(
        val storeId: String,
        val cursor: Long,
        var lastSentAt: Long
    )

    private val assemblies = linkedMapOf<String, Assembly>()
    private val completedEventsByPage = linkedMapOf<String, MutableMap<String, Long>>()
    private val completedAtByPage = linkedMapOf<String, Long>()
    private val pages = linkedMapOf<String, PageState>()
    private val pendingRequests = linkedMapOf<String, PendingRequest>()
    private val lastHelloByPeer = linkedMapOf<String, Long>()
    private val lastReciprocalRequestByPeer = linkedMapOf<String, Long>()
    private val lastResponseByPeerCursor = linkedMapOf<String, Long>()
    private var lastSyncRequestAt = 0L
    private val groupTag = groupId.take(GROUP_TAG_CHARS)

    init {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        require(localNodeId.matches(Regex("[A-Za-z0-9_-]{20,32}")))
    }

    /** Re-advertise a persisted local membership event by starting peer anti-entropy. */
    @Synchronized
    fun publish(event: MeshMembershipEvent): Int {
        require(event.groupId == groupId && event.verify())
        return if (requestSync(force = true)) 1 else 0
    }

    /** Broadcast a bounded handshake; each peer responds with its stable store identity. */
    @Synchronized
    fun requestSync(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val minimumInterval = if (force) MIN_FORCED_SYNC_INTERVAL_MS else SYNC_REQUEST_INTERVAL_MS
        if (now - lastSyncRequestAt < minimumInterval) return false
        lastSyncRequestAt = now
        return send(null, "$PREFIX|S|$groupTag")
    }

    /** Retry incomplete pages; invoke from the foreground service's maintenance ticker. */
    @Synchronized
    fun retryPending(now: Long = System.currentTimeMillis()): Int {
        prune(now)
        var retried = 0
        pendingRequests.forEach { (peer, request) ->
            if (now - request.lastSentAt >= PAGE_RETRY_INTERVAL_MS) {
                request.lastSentAt = now
                if (send(peer, requestPayload(request.storeId, request.cursor))) retried++
            }
        }
        return retried
    }

    /** Returns true when this is a control payload, including malformed/rejected input. */
    @Synchronized
    fun accept(origin: String, payload: String): Boolean {
        if (!payload.startsWith("$PREFIX|")) return false
        val now = System.currentTimeMillis()
        prune(now)
        if (!origin.matches(Regex("[A-Za-z0-9_-]{20,32}")) || origin == localNodeId) return true
        val fields = payload.split('|')
        if (fields.size < 3 || fields[0] != PREFIX || fields[2] != groupTag) return true

        when (fields[1]) {
            "S" -> {
                if (fields.size != 3 || now - (lastHelloByPeer[origin] ?: 0L) < HELLO_INTERVAL_MS) return true
                rememberBounded(lastHelloByPeer, origin, now, MAX_SYNC_PEERS)
                send(origin, "$PREFIX|H|$groupTag|${store.storeId()}")
                // A single handshake reconciles both directions, even if only one endpoint
                // reported the transport connection callback.
                if (now - (lastReciprocalRequestByPeer[origin] ?: 0L) >= RECIPROCAL_REQUEST_INTERVAL_MS) {
                    rememberBounded(lastReciprocalRequestByPeer, origin, now, MAX_SYNC_PEERS)
                    send(origin, "$PREFIX|S|$groupTag")
                }
            }
            "H" -> {
                if (fields.size != 4 || !isStoreId(fields[3])) return true
                val remoteStoreId = fields[3]
                val cursor = store.syncCursor(groupId, origin, remoteStoreId)
                val previous = pendingRequests[origin]
                if (previous != null && previous.storeId != remoteStoreId) clearPeerState(origin)
                requestPage(origin, remoteStoreId, cursor, now)
            }
            "Q" -> {
                if (fields.size != 5 || !isStoreId(fields[3])) return true
                val cursor = parseCursor(fields[4]) ?: return true
                if (fields[3] != store.storeId()) {
                    send(origin, "$PREFIX|H|$groupTag|${store.storeId()}")
                    return true
                }
                respondWithPage(origin, cursor, now)
            }
            "P" -> {
                if (fields.size != 8 || !isStoreId(fields[3])) return true
                val remoteStoreId = fields[3]
                val cursor = parseCursor(fields[4]) ?: return true
                val nextCursor = parseCursor(fields[5]) ?: return true
                val eventCount = fields[6].toIntOrNull() ?: return true
                val hasMore = when (fields[7]) { "0" -> false; "1" -> true; else -> return true }
                if (eventCount !in 0..MAX_SYNC_EVENTS || nextCursor < cursor ||
                    (eventCount == 0 && nextCursor != cursor) ||
                    (eventCount > 0 && nextCursor <= cursor) ||
                    (hasMore && eventCount == 0)) return true
                val pending = pendingRequests[origin] ?: return true
                if (pending.storeId != remoteStoreId || pending.cursor != cursor ||
                    store.syncCursor(groupId, origin, remoteStoreId) != cursor) return true

                val key = pageKey(origin, cursor)
                val existing = pages[key]
                if (existing != null && (existing.storeId != remoteStoreId ||
                    existing.nextCursor != nextCursor || existing.expectedEvents != eventCount ||
                    existing.hasMore != hasMore)) {
                    onEvent("Rejected conflicting membership page header from ${origin.take(8)}")
                    return true
                }
                val completed = completedSet(key, now)
                if (completed.size > eventCount) {
                    completed.clear()
                    onEvent("Rejected excess membership events in page from ${origin.take(8)}")
                    return true
                }
                pages[key] = PageState(remoteStoreId, cursor, nextCursor, eventCount, hasMore, now, completed)
                if (pages.size > MAX_PENDING_PAGES) {
                    val oldest = pages.keys.first()
                    pages.remove(oldest)
                    completedEventsByPage.remove(oldest)
                    completedAtByPage.remove(oldest)
                    onEvent("Membership page buffer reached its bound; the incomplete page will be requested again")
                }
                finishPageIfComplete(origin, key)
            }
            "C" -> {
                if (fields.size != 9) return true
                acceptChunk(origin, fields, now)
            }
            else -> Unit
        }
        return true
    }

    private fun requestPage(peer: String, remoteStoreId: String, cursor: Long, now: Long) {
        if (pendingRequests.size >= MAX_SYNC_PEERS && peer !in pendingRequests) {
            pendingRequests.remove(pendingRequests.keys.first())
        }
        val request = PendingRequest(remoteStoreId, cursor, now)
        pendingRequests[peer] = request
        if (!send(peer, requestPayload(remoteStoreId, cursor))) {
            onEvent("Membership page request to ${peer.take(8)} was not queued; it will retry")
        }
    }

    private fun requestPayload(remoteStoreId: String, cursor: Long): String =
        "$PREFIX|Q|$groupTag|$remoteStoreId|${cursor.toString(36)}"

    private fun respondWithPage(peer: String, cursor: Long, now: Long) {
        val responseKey = "$peer|$cursor"
        if (now - (lastResponseByPeerCursor[responseKey] ?: 0L) < PAGE_RESPONSE_INTERVAL_MS) return
        rememberBounded(lastResponseByPeerCursor, responseKey, now, MAX_PAGE_RESPONSES)
        val page = store.eventsForSync(groupId, cursor, MAX_SYNC_EVENTS)
        val header = "$PREFIX|P|$groupTag|${store.storeId()}|${cursor.toString(36)}|${page.nextCursor.toString(36)}|${page.events.size}|${if (page.hasMore) 1 else 0}"
        if (!send(peer, header)) {
            onEvent("Membership page header to ${peer.take(8)} was not queued")
            return
        }
        page.events.forEach { sendEvent(it, peer, cursor) }
    }

    private fun sendEvent(record: MeshMembershipSyncRecord, destination: String, pageCursor: Long): Int {
        val event = record.event
        val eventBytes = event.encode().toByteArray(Charsets.UTF_8)
        if (eventBytes.size !in 1..MAX_EVENT_BYTES) {
            onEvent("Membership event ${event.eventId.take(8)} exceeds the bounded sync record size")
            return 0
        }
        val encoded = Base64.encodeToString(eventBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val chunks = encoded.chunked(CHUNK_CHARS)
        if (chunks.size !in 1..MAX_CHUNKS) {
            onEvent("Membership event ${event.eventId.take(8)} exceeds the bounded sync frame count")
            return 0
        }
        val token = eventToken(event.eventId)
        var accepted = 0
        chunks.forEachIndexed { index, chunk ->
            val payload = "$PREFIX|C|$groupTag|${pageCursor.toString(36)}|${record.cursor.toString(36)}|$token|$index|${chunks.size}|$chunk"
            if (payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES && send(destination, payload)) accepted++
        }
        if (accepted != chunks.size) onEvent("Membership event ${event.eventId.take(8)} was partially queued; the page will retry")
        return accepted
    }

    private fun acceptChunk(origin: String, fields: List<String>, now: Long) {
        val cursor = parseCursor(fields[3]) ?: return
        // Only accept chunks for the exact page currently requested from this peer.
        if (pendingRequests[origin]?.cursor != cursor) return
        val eventCursor = parseCursor(fields[4]) ?: return
        val token = fields[5]
        if (!token.matches(Regex("[a-f0-9]{24}"))) return
        val index = fields[6].toIntOrNull() ?: return
        val count = fields[7].toIntOrNull() ?: return
        val chunk = fields[8]
        if (count !in 1..MAX_CHUNKS || index !in 0 until count ||
            chunk.isEmpty() || chunk.length > CHUNK_CHARS ||
            !chunk.matches(Regex("[A-Za-z0-9_-]+"))) return

        val pageState = pages[pageKey(origin, cursor)] ?: return
        if (eventCursor <= pageState.cursor || eventCursor > pageState.nextCursor) return
        val key = assemblyKey(origin, cursor, eventCursor, token)
        var assembly = assemblies[key]
        if (assembly == null) {
            if (assemblies.size >= MAX_ASSEMBLIES) return
            assembly = Assembly(count, eventCursor, now)
            assemblies[key] = assembly
        } else if (assembly.count != count || assembly.eventCursor != eventCursor) {
            assemblies.remove(key)
            onEvent("Rejected conflicting membership chunk for event token $token")
            return
        }
        val previous = assembly.chunks[index]
        if (previous != null && previous != chunk) {
            assemblies.remove(key)
            onEvent("Rejected conflicting membership chunk for event token $token")
            return
        }
        assembly.chunks[index] = chunk
        if (assembly.chunks.size != count) return

        assemblies.remove(key)
        val orderedChunks = (0 until count).mapNotNull { assembly.chunks[it] }
        if (orderedChunks.size != count) return
        val encoded = orderedChunks.joinToString("")
        val event = runCatching {
            val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            require(bytes.size in 1..MAX_EVENT_BYTES)
            MeshMembershipEvent.decode(String(bytes, Charsets.UTF_8))
        }.getOrNull() ?: return
        if (event.groupId != groupId || !event.verify() || eventToken(event.eventId) != token) {
            onEvent("Rejected invalid signed membership event token $token")
            return
        }

        val page = pageKey(origin, cursor)
        val currentPage = pages[page] ?: return
        if (eventCursor <= currentPage.cursor || eventCursor > currentPage.nextCursor) return
        runCatching { store.append(event) }
            .onSuccess { inserted ->
                if (inserted) onEvent("Verified membership event stored: ${event.type} · ${event.memberId.take(8)}")
                val completed = completedSet(page, now)
                val priorCursor = completed[token]
                if (priorCursor != null && priorCursor != eventCursor) {
                    pages.remove(page)
                    completed.clear()
                    onEvent("Rejected conflicting row cursor for membership event token $token")
                    return@onSuccess
                }
                if (completed.any { (otherToken, otherCursor) -> otherToken != token && otherCursor == eventCursor }) {
                    pages.remove(page)
                    completed.clear()
                    onEvent("Rejected duplicate membership row cursor from ${origin.take(8)}")
                    return@onSuccess
                }
                completed[token] = eventCursor
                val pageState = pages[page]
                if (pageState != null && completed.size > pageState.expectedEvents) {
                    pages.remove(page)
                    completed.clear()
                    onEvent("Rejected excess membership events in page from ${origin.take(8)}")
                    return@onSuccess
                }
                finishPageIfComplete(origin, page)
            }
            .onFailure { onEvent("Membership event rejected: ${it.message}") }
    }

    private fun finishPageIfComplete(origin: String, key: String) {
        val page = pages[key] ?: return
        if (page.completedTokens.size != page.expectedEvents ||
            page.completedTokens.values.toSet().size != page.expectedEvents ||
            (page.expectedEvents > 0 && page.completedTokens.values.maxOrNull() != page.nextCursor)) return
        store.advanceSyncCursor(groupId, origin, page.storeId, page.nextCursor)
        pages.remove(key)
        completedEventsByPage.remove(key)
        completedAtByPage.remove(key)
        assemblies.keys.removeAll { it.startsWith("$origin|${page.cursor}|") }
        pendingRequests.remove(origin)
        if (page.hasMore) {
            requestPage(origin, page.storeId, page.nextCursor, System.currentTimeMillis())
        } else {
            onEvent("Membership history synchronized with ${origin.take(8)} through cursor ${page.nextCursor}")
        }
    }

    private fun completedSet(key: String, now: Long): MutableMap<String, Long> {
        val existing = completedEventsByPage[key]
        if (existing != null) {
            completedAtByPage[key] = now
            return existing
        }
        if (completedEventsByPage.size >= MAX_PENDING_PAGES) {
            val oldest = completedEventsByPage.keys.first()
            completedEventsByPage.remove(oldest)
            completedAtByPage.remove(oldest)
        }
        return linkedMapOf<String, Long>().also {
            completedEventsByPage[key] = it
            completedAtByPage[key] = now
        }
    }

    private fun clearPeerState(peer: String) {
        pages.keys.removeAll { it.startsWith("$peer|") }
        completedEventsByPage.keys.removeAll { it.startsWith("$peer|") }
        completedAtByPage.keys.removeAll { it.startsWith("$peer|") }
        assemblies.keys.removeAll { it.startsWith("$peer|") }
        pendingRequests.remove(peer)
    }

    private fun prune(now: Long) {
        val cutoff = now - ASSEMBLY_TTL_MS
        assemblies.entries.removeAll { it.value.createdAt < cutoff }
        pages.entries.removeAll { it.value.createdAt < cutoff }
        completedAtByPage.entries.filter { it.value < cutoff }.map { it.key }.forEach {
            completedAtByPage.remove(it)
            completedEventsByPage.remove(it)
        }
    }

    private fun pageKey(origin: String, cursor: Long) = "$origin|$cursor"
    private fun assemblyKey(origin: String, cursor: Long, eventCursor: Long, token: String) = "$origin|$cursor|$eventCursor|$token"
    private fun parseCursor(value: String): Long? =
        value.takeIf { it.matches(Regex("[0-9a-z]{1,13}")) }?.toLongOrNull(36)
    private fun isStoreId(value: String) = value.matches(Regex("[a-f0-9]{24}"))

    private fun eventToken(eventId: String): String =
        MessageDigest.getInstance("SHA-256").digest(eventId.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun <T> rememberBounded(map: LinkedHashMap<String, T>, key: String, value: T, limit: Int) {
        if (key !in map && map.size >= limit) map.remove(map.keys.first())
        map[key] = value
    }

    companion object {
        private const val PREFIX = "~GM2"
        private const val GROUP_TAG_CHARS = 24
        private const val CHUNK_CHARS = 24
        private const val MAX_CHUNKS = 40
        private const val MAX_PAYLOAD_BYTES = 120
        private const val MAX_EVENT_BYTES = 720
        private const val MAX_SYNC_EVENTS = 64
        private const val MAX_ASSEMBLIES = 128
        private const val MAX_PENDING_PAGES = 64
        private const val MAX_SYNC_PEERS = 64
        private const val MAX_PAGE_RESPONSES = 256
        private const val SYNC_REQUEST_INTERVAL_MS = 15_000L
        private const val MIN_FORCED_SYNC_INTERVAL_MS = 2_000L
        private const val HELLO_INTERVAL_MS = 2_000L
        private const val RECIPROCAL_REQUEST_INTERVAL_MS = 15_000L
        private const val PAGE_RESPONSE_INTERVAL_MS = 1_000L
        private const val PAGE_RETRY_INTERVAL_MS = 5_000L
        private const val ASSEMBLY_TTL_MS = 10L * 60L * 1000L
    }
}
