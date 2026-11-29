package com.meshnet.app.roadmap


data class RouteAdvertisement(
    val origin: String,
    val destination: String,
    val path: List<String>,
    val sequence: Long,
    val expiresAt: Long,
    val identityFingerprint: String,
    val signature: ByteArray,
    val metric: Int
)

fun interface RouteAdvertisementVerifier { fun verify(advertisement: RouteAdvertisement): Boolean }

/** Durable replay watermark boundary. Implementations must atomically reject older/equal sequences. */
interface RouteSequenceWatermarkStore {
    fun lastSequence(origin: String, destination: String): Long
    fun recordSequence(origin: String, destination: String, sequence: Long): Boolean
}

class AuthenticatedRouteControlPlane(
    private val verifier: RouteAdvertisementVerifier,
    private val now: () -> Long = System::currentTimeMillis,
    private val watermarkStore: RouteSequenceWatermarkStore? = null
) {
    private val lastSequence = linkedMapOf<Pair<String, String>, Long>()

    @Synchronized
    fun accept(route: RouteAdvertisement, localNodeId: String): Boolean {
        if (!RoadmapPrimitives.isIdentifier(route.origin, 64) || !RoadmapPrimitives.isIdentifier(route.destination, 64) ||
            !RoadmapPrimitives.isIdentifier(localNodeId, 64) || route.sequence <= 0 || route.metric !in 1..100_000 ||
            !RoadmapPrimitives.isSha256(route.identityFingerprint) || route.signature.isEmpty()) return false
        val currentTime = now()
        if (route.expiresAt <= currentTime || route.expiresAt - currentTime > 5 * 60 * 1000L ||
            route.path.size !in 2..8 || route.path.first() != route.origin || route.path.last() != route.destination) return false
        if (route.path.contains(localNodeId) || route.path.distinct().size != route.path.size ||
            route.path.any { !RoadmapPrimitives.isIdentifier(it, 32) }) return false
        val key = route.origin to route.destination
        val persisted = try { watermarkStore?.lastSequence(route.origin, route.destination) ?: 0L }
            catch (_: Exception) { return false }
        if (persisted < 0L || route.sequence <= maxOf(lastSequence[key] ?: 0L, persisted)) return false
        if (!verifier.verify(route)) return false
        val durableStore = watermarkStore
        if (durableStore != null && !runCatching {
            durableStore.recordSequence(route.origin, route.destination, route.sequence)
        }.getOrDefault(false)) return false
        lastSequence[key] = route.sequence
        while (lastSequence.size > 4096) lastSequence.remove(lastSequence.keys.first())
        return true
    }

    fun prefer(candidate: RouteAdvertisement, current: RouteAdvertisement?): RouteAdvertisement? {
        if (current == null) return candidate
        if (candidate.destination != current.destination) return null
        return when {
            candidate.sequence > current.sequence -> candidate
            candidate.sequence < current.sequence -> current
            candidate.metric < current.metric -> candidate
            candidate.metric > current.metric -> current
            candidate.path.joinToString("/") < current.path.joinToString("/") -> candidate
            else -> current
        }
    }
}
