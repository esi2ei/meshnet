package com.meshnet.app

import org.json.JSONArray
import org.json.JSONObject
import com.meshnet.app.roadmap.RouteSafety

/**
 * Bounded history of locally observed reverse-neighbor routes and next-hop candidates.
 * Mutable frame hop lists are not cryptographic path proofs. Authenticated remote paths are
 * admitted separately and bind the physical ingress peer as the only local next hop.
 */
internal class MeshRouteRegistry(
    private val linkQualityScore: (String) -> Int = { MeshLinkQualityRegistry.NEUTRAL_SCORE }
) {
    data class Route(
        val id: String,
        val nodes: List<String>,
        val observedAt: Long,
        val observations: Int,
        val authenticated: Boolean = false,
        val nextHop: String? = null
    )
    data class NextHop(val peer: String, val distance: Int, val observedAt: Long)

    private val routes = linkedMapOf<String, Route>()
    private val authenticatedPaths = linkedMapOf<String, Route>()
    private val authenticatedCandidates = linkedMapOf<String, LinkedHashMap<String, Route>>()
    private val nextHops = linkedMapOf<String, LinkedHashMap<String, NextHop>>()

    @Synchronized
    fun observe(nodes: List<String>, now: Long = System.currentTimeMillis(), ingressPeer: String? = null): Boolean {
        val path = nodes.map { it.trim() }
        if (path.size !in 2..MAX_ROUTE_NODES) return false
        if (path.any { it.isEmpty() || !it.matches(Regex("[A-Za-z0-9_-]{1,32}")) }) return false
        if (path.distinct().size != path.size) return false
        prune(now)
        val id = path.joinToString(">")
        val previous = routes[id]
        routes[id] = if (previous == null) Route(id, path, now, 1, false) else previous.copy(
            observedAt = now,
            observations = if (previous.observations == Int.MAX_VALUE) Int.MAX_VALUE else previous.observations + 1
        )
        if (!ingressPeer.isNullOrBlank() && ingressPeer.length <= 160) {
            val localIndex = path.lastIndex
            for (index in 0 until localIndex) {
                val destination = path[index]
                val distance = localIndex - index
                val candidates = nextHops.getOrPut(destination) { linkedMapOf() }
                val previousHop = candidates[ingressPeer]
                if (previousHop == null || distance <= previousHop.distance) {
                    candidates[ingressPeer] = NextHop(ingressPeer, distance, now)
                }
                trimNextHopAlternatives(candidates)
            }
        }
        trim()
        return previous == null
    }

    /** Records a directly observed neighbor only after MeshRouter verified its signed origin frame. */
    @Synchronized
    fun observeAuthenticatedNeighbor(
        localNodeId: String,
        destination: String,
        ingressPeer: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!validNode(localNodeId) || !validNode(destination) || destination == localNodeId ||
            ingressPeer.isBlank() || ingressPeer.length > 160) return false
        prune(now)
        return storeAuthenticatedPath(listOf(localNodeId, destination), ingressPeer, now)
    }

    /** Stores a signed remote route. The ingress transport peer is the only next hop trusted locally. */
    @Synchronized
    fun observeAuthenticatedPath(
        localNodeId: String,
        remotePath: List<String>,
        ingressPeer: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!validNode(localNodeId) || ingressPeer.isBlank() || ingressPeer.length > 160) return false
        if (remotePath.size !in 2..8 || remotePath.first() == localNodeId || remotePath.contains(localNodeId) ||
            remotePath.distinct().size != remotePath.size || remotePath.any { !validNode(it) }) return false
        prune(now)
        return storeAuthenticatedPath(listOf(localNodeId) + remotePath, ingressPeer, now)
    }

    /** Paths are re-advertised only when every hop came from a signed origin/route record. */
    @Synchronized
    fun authenticatedPathsForAdvertisement(localNodeId: String, now: Long = System.currentTimeMillis()): List<List<String>> {
        prune(now)
        return authenticatedPaths.values
            .filter {
                it.authenticated && it.nodes.firstOrNull() == localNodeId && it.nodes.size in 2..8 &&
                    RouteSafety.accept(it.nodes, it.observedAt + ROUTE_RETENTION_MS, now)
            }
            .sortedWith(compareBy<Route> { it.nodes.size }.thenByDescending { it.observedAt })
            .map { it.nodes.toList() }
    }

    private fun storeAuthenticatedPath(path: List<String>, ingressPeer: String, now: Long): Boolean {
        val destination = path.last()
        val id = path.joinToString(">")
        val previousBest = authenticatedPaths[destination]
        val candidates = authenticatedCandidates.getOrPut(destination) { linkedMapOf() }
        val priorViaPeer = candidates[ingressPeer]
        val candidate = if (priorViaPeer?.id == id) {
            priorViaPeer.copy(
                observedAt = now,
                observations = if (priorViaPeer.observations == Int.MAX_VALUE) Int.MAX_VALUE else priorViaPeer.observations + 1
            )
        } else {
            Route(id, path.toList(), now, 1, true, ingressPeer)
        }
        candidates[ingressPeer] = candidate
        trimRouteAlternatives(candidates)
        refreshAuthenticatedBest(destination)

        // Preserve independent next-hop choices for all authenticated ingress candidates.
        authenticatedCandidates[destination]?.values?.forEach { route ->
            val peer = route.nextHop ?: return@forEach
            for (index in 1 until route.nodes.size) {
                val target = route.nodes[index]
                val distance = route.nodes.size - index
                val hops = nextHops.getOrPut(target) { linkedMapOf() }
                val old = hops[peer]
                if (old == null || distance <= old.distance) hops[peer] = NextHop(peer, distance, now)
                trimNextHopAlternatives(hops)
            }
        }
        trim()
        return previousBest?.id != authenticatedPaths[destination]?.id
    }

    private fun refreshAuthenticatedBest(destination: String) {
        val candidates = authenticatedCandidates[destination]
        val best = candidates?.values?.minWithOrNull(
            compareBy<Route> { it.nodes.size }
                .thenByDescending { it.observedAt }
                .thenBy { it.id }
        )
        val previous = authenticatedPaths[destination]
        if (best == null) {
            authenticatedPaths.remove(destination)
            if (previous != null && authenticatedCandidates.values.none { rows -> rows.values.any { it.id == previous.id } }) {
                routes.remove(previous.id)
            }
        } else {
            authenticatedPaths[destination] = best
            routes[best.id] = best
        }
    }

    private fun trimNextHopAlternatives(candidates: LinkedHashMap<String, NextHop>) {
        while (candidates.size > MAX_ALTERNATIVES) {
            val worst = candidates.values.maxWithOrNull(compareBy<NextHop> { it.distance }.thenBy { it.observedAt }) ?: break
            candidates.remove(worst.peer)
        }
    }

    private fun trimRouteAlternatives(candidates: LinkedHashMap<String, Route>) {
        while (candidates.size > MAX_ALTERNATIVES) {
            val worst = candidates.values.maxWithOrNull(
                compareBy<Route> { it.nodes.size }.thenBy { -it.observedAt }
            ) ?: break
            candidates.remove(worst.nextHop)
        }
    }

    private fun validNode(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_-]{1,32}"))

    @Synchronized
    fun nextHopsFor(destination: String, now: Long = System.currentTimeMillis()): List<String> {
        prune(now)
        return nextHops[destination]?.values
            ?.sortedWith(compareBy<NextHop> { it.distance * 35 - linkQualityScore(it.peer).coerceIn(0, 100) }
                .thenByDescending { linkQualityScore(it.peer) }
                .thenByDescending { it.observedAt })
            ?.map { it.peer } ?: emptyList()
    }

    @Synchronized
    fun snapshot(now: Long = System.currentTimeMillis()): List<Route> {
        prune(now)
        return routes.values.sortedByDescending { it.observedAt }
    }

    @Synchronized
    fun toJson(now: Long = System.currentTimeMillis()): JSONArray = JSONArray().apply {
        snapshot(now).forEach { route ->
            put(JSONObject().put("id", route.id).put("nodes", JSONArray(route.nodes))
                .put("observedAt", route.observedAt).put("observations", route.observations)
                .put("authenticated", route.authenticated))
        }
    }

    @Synchronized
    fun removePeer(peer: String) {
        nextHops.entries.removeAll { (_, candidates) ->
            candidates.remove(peer)
            candidates.isEmpty()
        }
        authenticatedCandidates.keys.toList().forEach { destination ->
            authenticatedCandidates[destination]?.remove(peer)
            if (authenticatedCandidates[destination].isNullOrEmpty()) authenticatedCandidates.remove(destination)
            refreshAuthenticatedBest(destination)
        }
    }

    @Synchronized
    fun clear() {
        routes.clear()
        authenticatedPaths.clear()
        authenticatedCandidates.clear()
        nextHops.clear()
    }

    private fun prune(now: Long) {
        routes.entries.removeAll { now - it.value.observedAt > ROUTE_RETENTION_MS }
        authenticatedCandidates.keys.toList().forEach { destination ->
            val candidates = authenticatedCandidates[destination] ?: return@forEach
            candidates.entries.removeAll { now - it.value.observedAt > ROUTE_RETENTION_MS }
            if (candidates.isEmpty()) authenticatedCandidates.remove(destination)
            refreshAuthenticatedBest(destination)
        }
        nextHops.entries.removeAll { (_, candidates) ->
            candidates.entries.removeAll { now - it.value.observedAt > ROUTE_RETENTION_MS }
            candidates.isEmpty()
        }
    }

    private fun trim() {
        while (routes.size > MAX_ROUTES) {
            val oldest = routes.values.minByOrNull { it.observedAt } ?: return
            routes.remove(oldest.id)
        }
        while (nextHops.size > MAX_DESTINATIONS) {
            val oldest = nextHops.entries.minByOrNull { entry -> entry.value.values.maxOfOrNull { it.observedAt } ?: 0L } ?: return
            nextHops.remove(oldest.key)
        }
        while (authenticatedCandidates.size > MAX_DESTINATIONS) {
            val oldest = authenticatedCandidates.entries.minByOrNull { (_, candidates) -> candidates.values.maxOfOrNull { it.observedAt } ?: 0L } ?: return
            authenticatedCandidates.remove(oldest.key)
            authenticatedPaths.remove(oldest.key)
        }
    }

    companion object {
        const val MAX_ROUTE_NODES = 9
        private const val MAX_ROUTES = 64
        private const val MAX_DESTINATIONS = 256
        private const val MAX_ALTERNATIVES = 3
        private const val ROUTE_RETENTION_MS = 30L * 60L * 1000L
    }
}
