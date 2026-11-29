package com.meshnet.app.roadmap


data class AddressLease(val ipv4: Long, val peerId: String, val generation: Long, val expiresAt: Long)
interface AddressLeasePersistence {
    fun allActive(now: Long): List<AddressLease>
    fun replaceAtomically(leases: List<AddressLease>): Boolean
    /** Historical rows are retained so an expired lease cannot reset its generation. */
    fun allIncludingExpired(): List<AddressLease> = allActive(Long.MIN_VALUE)
}

class AddressLeaseStore(
    private val persistence: AddressLeasePersistence,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()

    fun leaseFor(peerId: String): AddressLease? = persistence.allActive(now()).singleOrNull { it.peerId == peerId }

    fun latestLeaseFor(peerId: String): AddressLease? = persistence.allIncludingExpired().singleOrNull { it.peerId == peerId }

    fun activeLeases(): List<AddressLease> = persistence.allActive(now()).toList()

    /** Addresses still inside the replay-protection retention window, active or expired. */
    fun retainedLeases(): List<AddressLease> = persistence.allIncludingExpired().filter {
        it.expiresAt > now() - LEASE_HISTORY_RETENTION_MS
    }

    fun reserve(candidate: AddressLease): Boolean = synchronized(lock) { runCatching {
        val currentTime = now()
        if (!RoadmapPrimitives.isIdentifier(candidate.peerId, 64) || candidate.ipv4 !in CGNAT_MIN..CGNAT_MAX ||
            candidate.generation <= 0 || candidate.expiresAt <= currentTime) return false
        val historical = persistence.allIncludingExpired().singleOrNull { it.peerId == candidate.peerId }
        if (historical != null) {
            if (candidate.generation < historical.generation) return false
            if (candidate.generation == historical.generation) {
                // Equal generation is accepted only as an exact same-address lease renewal.
                if (candidate.ipv4 != historical.ipv4 || candidate.expiresAt < historical.expiresAt) return false
            }
        }
        val allRows = persistence.allIncludingExpired()
        val active = allRows.filter { it.expiresAt > currentTime && it.peerId != candidate.peerId }
        if (active.any { it.ipv4 == candidate.ipv4 }) return false
        // Keep enough expired history to reject stale generations after reconnect/restart.
        // Leases have a short maximum lifetime, so a one-day history window comfortably
        // outlives every authentic claim while keeping the bounded store compact.
        val retainedHistory = allRows.filter {
            it.peerId != candidate.peerId && it.expiresAt > currentTime - LEASE_HISTORY_RETENTION_MS
        }
        // Do not recycle an address while a recently expired lease could still be
        // referenced by delayed packets or stale route announcements.
        if (retainedHistory.any { it.ipv4 == candidate.ipv4 }) return false
        persistence.replaceAtomically(retainedHistory + candidate)
    }.getOrDefault(false) }

    companion object {
        private const val LEASE_HISTORY_RETENTION_MS = 24L * 60L * 60L * 1000L
        const val CGNAT_MIN = 0x64400001L // 100.64.0.1
        const val CGNAT_MAX = 0x647FFFFEL // 100.127.255.254
    }
}
