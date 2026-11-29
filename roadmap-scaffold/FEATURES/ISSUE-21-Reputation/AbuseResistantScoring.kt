package com.meshnet.app.roadmap


data class ReputationSignal(
    val sourceId: String,
    val evidenceId: String,
    val weight: Int,
    val verified: Boolean,
    val createdAt: Long
)

data class ReputationScoringResult(val score: Int, val acceptedSignals: Int)

object AbuseResistantScoring {
    /**
     * Computes a bounded advisory score only from evidence independently verified by the caller.
     * A device signature authenticates the signal author; it does not prove the allegation.
     */
    fun score(
        signals: List<ReputationSignal>,
        now: Long,
        maxAgeMs: Long,
        perSourceCap: Int = 3,
        globalEvidenceCap: Int = 1
    ): Int = scoreDetailed(signals, now, maxAgeMs, perSourceCap, globalEvidenceCap).score

    /** Returns the bounded score and the number of distinct evidence-backed signals actually applied. */
    fun scoreDetailed(
        signals: List<ReputationSignal>,
        now: Long,
        maxAgeMs: Long,
        perSourceCap: Int = 3,
        globalEvidenceCap: Int = 1
    ): ReputationScoringResult {
        if (now <= 0L || maxAgeMs <= 0L || perSourceCap !in 1..10 || globalEvidenceCap !in 1..3) {
            return ReputationScoringResult(0, 0)
        }
        val oldestAllowed = (now - maxAgeMs).coerceAtLeast(1L)
        val valid = signals.asSequence().filter {
            it.verified && it.weight in -5..5 && it.createdAt in oldestAllowed..now &&
                RoadmapPrimitives.isIdentifier(it.sourceId, 64) &&
                (RoadmapPrimitives.isSha256(it.evidenceId) || RoadmapPrimitives.isIdentifier(it.evidenceId, 96))
        }.sortedWith(
            compareByDescending<ReputationSignal> { it.createdAt }
                .thenByDescending { kotlin.math.abs(it.weight) }
                .thenBy { it.sourceId }
                .thenBy { it.evidenceId }
        )
        // Prevent the same evidence from being amplified through many source identities.
        val evidenceUse = mutableMapOf<String, Int>()
        val sourceUse = mutableMapOf<String, Int>()
        var total = 0L
        var accepted = 0
        for (signal in valid) {
            val sourceCount = sourceUse[signal.sourceId] ?: 0
            val evidenceCount = evidenceUse[signal.evidenceId] ?: 0
            if (sourceCount >= perSourceCap || evidenceCount >= globalEvidenceCap) continue
            sourceUse[signal.sourceId] = sourceCount + 1
            evidenceUse[signal.evidenceId] = evidenceCount + 1
            total = (total + signal.weight.toLong()).coerceIn(-100L, 100L)
            accepted += 1
        }
        return ReputationScoringResult(total.toInt(), accepted)
    }

}
