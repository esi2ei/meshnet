package com.meshnet.app.roadmap


data class ArbitratorCandidate(
    val peerId: String,
    val verified: Boolean,
    val suspended: Boolean,
    val conflicts: Set<String>,
    val reputation: Int
)

fun interface ArbitratorRegistryVerifier {
    fun isRegisteredAndEligible(peerId: String): Boolean
}

fun interface ArbitratorReputationProvider {
    /** Returns null unless the score is derived from the configured trusted reputation source. */
    fun verifiedScore(peerId: String): Int?
}

object ArbitratorEligibilityAndSelection {
    /** Caller-provided booleans cannot establish an arbitrator registry. */
    @Deprecated("Use selectFromTrustedRegistry with the configured owner/moderator registry")
    fun select(candidates: List<ArbitratorCandidate>, parties: Set<String>, quorum: Int): List<String> = emptyList()

    @Deprecated("Caller-provided reputation is not sufficient; use the trusted reputation overload")
    fun selectFromTrustedRegistry(
        candidates: List<ArbitratorCandidate>,
        parties: Set<String>,
        quorum: Int,
        registry: ArbitratorRegistryVerifier
    ): List<String> = emptyList()

    /**
     * Selects a deterministic owner-roster panel without reputation weighting. The registry
     * callback must be backed by the authenticated ACTIVE control-plane roster and role; this
     * overload does not claim an independent identity, collusion or conflict-of-interest oracle.
     * The required voter is the device creating the proposal because the current control-plane
     * proposal contract requires the proposer to be in the frozen eligible snapshot.
     */
    fun selectFromOwnerRoster(
        candidates: List<ArbitratorCandidate>,
        parties: Set<String>,
        panelSize: Int,
        requiredVoter: String,
        registry: ArbitratorRegistryVerifier
    ): List<String> {
        if (panelSize !in 3..21 || panelSize % 2 == 0 ||
            !RoadmapPrimitives.isIdentifier(requiredVoter, 64) ||
            parties.isEmpty() || parties.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            requiredVoter in parties ||
            candidates.groupBy { it.peerId }.any { (_, rows) -> rows.size != 1 }) return emptyList()
        val eligible = candidates.asSequence()
            .filter { candidate ->
                RoadmapPrimitives.isIdentifier(candidate.peerId, 64) &&
                    candidate.peerId !in parties &&
                    candidate.conflicts.none { it in parties || !RoadmapPrimitives.isIdentifier(it, 64) } &&
                    runCatching { registry.isRegisteredAndEligible(candidate.peerId) }.getOrDefault(false)
            }
            .map { it.peerId }
            .distinct()
            .sorted()
            .toMutableList()
        if (eligible.size < panelSize || requiredVoter !in eligible) return emptyList()
        val selected = eligible.take(panelSize).toMutableList()
        if (requiredVoter !in selected) {
            selected[selected.lastIndex] = requiredVoter
        }
        return selected.distinct().sorted().takeIf { it.size == panelSize }
            ?: emptyList()
    }

    fun selectFromTrustedRegistry(
        candidates: List<ArbitratorCandidate>,
        parties: Set<String>,
        quorum: Int,
        registry: ArbitratorRegistryVerifier,
        reputation: ArbitratorReputationProvider
    ): List<String> {
        if (quorum !in 1..7 || parties.isEmpty() || parties.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            candidates.groupBy { it.peerId }.any { (_, records) -> records.size != 1 }) return emptyList()
        val scored = candidates.mapNotNull { candidate ->
            if (!RoadmapPrimitives.isIdentifier(candidate.peerId, 64) || candidate.suspended ||
                candidate.peerId in parties || candidate.peerId in candidate.conflicts ||
                candidate.conflicts.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
                candidate.conflicts.any { it in parties } ||
                !runCatching { registry.isRegisteredAndEligible(candidate.peerId) }.getOrDefault(false)) return@mapNotNull null
            // The candidate's embedded reputation field is untrusted display metadata and is
            // deliberately ignored. Only the injected provider may contribute a selection score.
            val trustedScore = runCatching { reputation.verifiedScore(candidate.peerId) }.getOrNull()
                ?.takeIf { it in 0..100 } ?: return@mapNotNull null
            candidate.peerId to trustedScore
        }
        if (scored.map { it.first }.distinct().size != scored.size) return emptyList()
        return scored.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(quorum).map { it.first }.takeIf { it.size == quorum } ?: emptyList()
    }
}
