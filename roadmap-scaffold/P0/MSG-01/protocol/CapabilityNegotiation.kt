package com.meshnet.app.roadmap

/** Capability lease is keyed by group, peer and authenticated public-key fingerprint. */
data class PeerCapabilityLease(
    val groupId: String, val peerId: String, val keyFingerprint: String,
    val versions: Set<Int>, val features: Set<String>, val expiresAt: Long, val issuedAt: Long = 0L
)

class CapabilityNegotiation(private val now: () -> Long = System::currentTimeMillis) {
    enum class State { UNKNOWN, REQUESTED, V6_ONLY, V7_READY, EXPIRED, KEY_CHANGED }

    fun evaluate(
        groupId: String, peerId: String, currentFingerprint: String,
        lease: PeerCapabilityLease?, requiredFeatures: Set<String>
    ): State {
        if (lease == null) return State.UNKNOWN
        if (lease.groupId != groupId || lease.peerId != peerId) return State.UNKNOWN
        if (lease.keyFingerprint != currentFingerprint) return State.KEY_CHANGED
        val current = now()
        if (lease.expiresAt <= current) return State.EXPIRED
        // Legacy v1 cache rows did not record issue time. Read them for migration/diagnostics,
        // but never let them authorize v7 because their freshness cannot be established.
        if (lease.issuedAt <= 0L) return State.V6_ONLY
        if (lease.issuedAt > current + CLOCK_SKEW_MS || current - lease.issuedAt > MAX_LEASE_MS ||
            lease.expiresAt <= lease.issuedAt || lease.expiresAt - lease.issuedAt > MAX_LEASE_MS) return State.EXPIRED
        if (7 !in lease.versions || !lease.features.containsAll(requiredFeatures)) return State.V6_ONLY
        return State.V7_READY
    }

    fun allReady(recipients: Map<String, Pair<String, PeerCapabilityLease?>>, groupId: String, required: Set<String>): Boolean =
        recipients.isNotEmpty() && recipients.all { (peer, pair) -> evaluate(groupId, peer, pair.first, pair.second, required) == State.V7_READY }

    companion object {
        private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
        private const val MAX_LEASE_MS = 10L * 60L * 1000L
    }
}
