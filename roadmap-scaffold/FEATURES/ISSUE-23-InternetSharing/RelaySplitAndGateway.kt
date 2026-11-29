package com.meshnet.app.roadmap


data class RelayAllocation(
    val gatewayId: String,
    val assignedBytes: Long,
    val quotaBytes: Long,
    val active: Boolean
)

data class SignedGatewayCapacity(
    val gatewayId: String,
    val quotaBytes: Long,
    val assignedBytes: Long,
    val issuedAt: Long,
    val expiresAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, gatewayId, quotaBytes.toString(), assignedBytes.toString(), issuedAt.toString(), expiresAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.relay.gateway-capacity.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            quotaBytes: Long,
            assignedBytes: Long,
            issuedAt: Long,
            expiresAt: Long
        ): SignedGatewayCapacity {
            require(RoadmapPrimitives.isIdentifier(identity.nodeId, 64) && quotaBytes > 0L &&
                assignedBytes in 0..quotaBytes && issuedAt > 0L && expiresAt > issuedAt &&
                expiresAt - issuedAt <= MAX_LEASE_MS)
            val unsigned = SignedGatewayCapacity(identity.nodeId, quotaBytes, assignedBytes, issuedAt, expiresAt, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }

        private const val MAX_LEASE_MS = 10L * 60L * 1000L
    }
}

fun interface GatewayCapacityVerifier {
    fun verify(gatewayId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

object RelaySplitAndGateway {
    /** Uses current, authenticated capacity leases; expired or duplicate gateway claims fail closed. */
    fun allocateVerified(
        totalBytes: Long,
        capacities: List<SignedGatewayCapacity>,
        now: Long,
        verifier: GatewayCapacityVerifier
    ): Map<String, Long> {
        if (now <= 0L || capacities.isEmpty() || capacities.map { it.gatewayId }.distinct().size != capacities.size) return emptyMap()
        val allocations = capacities.mapNotNull { claim ->
            if (!RoadmapPrimitives.isIdentifier(claim.gatewayId, 64) || claim.quotaBytes <= 0L ||
                claim.assignedBytes !in 0..claim.quotaBytes || claim.issuedAt <= 0L || claim.expiresAt <= now ||
                claim.expiresAt <= claim.issuedAt || claim.expiresAt - claim.issuedAt > MAX_CAPACITY_LEASE_MS ||
                (claim.issuedAt > now && claim.issuedAt - now > MAX_CLOCK_SKEW_MS) ||
                (claim.issuedAt < now && now - claim.issuedAt > MAX_CAPACITY_LEASE_MS) ||
                claim.signature.size !in 8..128) return emptyMap()
            val valid = runCatching {
                verifier.verify(claim.gatewayId, claim.canonicalPayload(), claim.signature)
            }.getOrDefault(false)
            if (!valid) return emptyMap()
            RelayAllocation(claim.gatewayId, claim.assignedBytes, claim.quotaBytes, active = true)
        }
        if (allocations.size != capacities.size) return emptyMap()
        val result = allocate(totalBytes, allocations)
        return result.takeIf { validAllocation(totalBytes, allocations, it) } ?: emptyMap()
    }
    /** Deterministic quota allocation for a verified gateway set; no gateway is inferred from packet counters. */
    fun allocate(totalBytes: Long, gateways: List<RelayAllocation>): Map<String, Long> {
        if (totalBytes <= 0L || gateways.isEmpty() ||
            gateways.map { it.gatewayId }.distinct().size != gateways.size ||
            gateways.any {
                !RoadmapPrimitives.isIdentifier(it.gatewayId, 64) || !it.active ||
                    it.quotaBytes < 0L || it.assignedBytes < 0L || it.assignedBytes > it.quotaBytes
            }) return emptyMap()
        val remainingCapacity = gateways.associate { it.gatewayId to (it.quotaBytes - it.assignedBytes) }.toMutableMap()
        val result = linkedMapOf<String, Long>()
        var remaining = totalBytes
        // Water-fill equally across currently available gateways. Saturated gateways leave the
        // active set, allowing unused shares to be redistributed without starving later IDs.
        while (remaining > 0L) {
            val active = remainingCapacity.entries.filter { it.value > 0L }.map { it.key }.sorted()
            if (active.isEmpty()) return emptyMap()
            val base = remaining / active.size
            val extra = remaining % active.size
            var progressed = 0L
            active.forEachIndexed { index, gatewayId ->
                val share = base + if (index.toLong() < extra) 1L else 0L
                if (share <= 0L) return@forEachIndexed
                val take = minOf(remainingCapacity[gatewayId] ?: 0L, share)
                if (take > 0L) {
                    result[gatewayId] = (result[gatewayId] ?: 0L) + take
                    remainingCapacity[gatewayId] = (remainingCapacity[gatewayId] ?: 0L) - take
                    progressed += take
                }
            }
            if (progressed <= 0L) return emptyMap()
            remaining -= progressed
        }
        return result
    }

    /** Exact conservation check used before persisting a relay allocation. */
    fun validAllocation(totalBytes: Long, gateways: List<RelayAllocation>, allocation: Map<String, Long>): Boolean {
        if (totalBytes <= 0L || allocation.isEmpty() || allocation.any { (id, value) ->
                !RoadmapPrimitives.isIdentifier(id, 64) || value <= 0L
            }) return false
        val available = gateways.associateBy { it.gatewayId }
        if (available.size != gateways.size || allocation.keys.any { it !in available }) return false
        if (allocation.any { (id, bytes) ->
                val gateway = available[id] ?: return@any true
                !gateway.active || gateway.assignedBytes < 0L || gateway.quotaBytes < gateway.assignedBytes ||
                    bytes > gateway.quotaBytes - gateway.assignedBytes
            }) return false
        val sum = runCatching { allocation.values.fold(0L) { sum, value -> Math.addExact(sum, value) } }.getOrNull() ?: return false
        return sum == totalBytes
    }

    private const val MAX_CAPACITY_LEASE_MS = 10L * 60L * 1000L
    private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
}
