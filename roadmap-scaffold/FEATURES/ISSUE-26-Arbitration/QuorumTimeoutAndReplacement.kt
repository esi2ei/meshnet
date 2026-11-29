package com.meshnet.app.roadmap

data class SignedArbitrationVote(
    val caseId: String,
    val round: Int,
    val voterId: String,
    val approve: Boolean,
    val createdAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, caseId, round.toString(), voterId, if (approve) "YES" else "NO", createdAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.arbitration.vote.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            caseId: String,
            round: Int,
            approve: Boolean,
            createdAt: Long
        ): SignedArbitrationVote {
            require(RoadmapPrimitives.isIdentifier(caseId, 96) && round > 0 && createdAt > 0L &&
                RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = SignedArbitrationVote(caseId, round, identity.nodeId, approve, createdAt, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface ArbitrationVoteVerifier {
    fun verify(voterId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}


data class ArbitrationRound(
    val round: Int,
    val selected: Set<String>,
    val votes: Map<String, Boolean>,
    val deadline: Long
)

enum class ArbitrationRoundState { OPEN, QUORUM_MET_YES, QUORUM_MET_NO, TIED, TIMED_OUT, INVALID }
data class ArbitrationRoundResult(
    val state: ArbitrationRoundState,
    val yes: Int,
    val no: Int,
    val missing: Int,
    val decision: Boolean? = null
)

object QuorumTimeoutAndReplacement {
    /**
     * Verifies one signed vote per selected arbitrator before local tallying. This still returns
     * an advisory result; it is not a replicated or binding arbitration decision.
     */
    fun evaluateVerified(
        caseId: String,
        round: Int,
        selected: Set<String>,
        deadline: Long,
        votes: List<SignedArbitrationVote>,
        now: Long,
        quorum: Int,
        registry: ArbitratorRegistryVerifier,
        verifier: ArbitrationVoteVerifier
    ): ArbitrationRoundResult {
        if (!RoadmapPrimitives.isIdentifier(caseId, 96) || round <= 0 || deadline <= 0L || now <= 0L ||
            selected.isEmpty() || selected.size > 7 || selected.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            quorum !in (selected.size / 2 + 1)..selected.size || votes.size > selected.size ||
            selected.any { peerId -> runCatching { !registry.isRegisteredAndEligible(peerId) }.getOrDefault(true) } ||
            votes.groupBy { it.voterId }.any { (_, voterVotes) -> voterVotes.size != 1 }) {
            return ArbitrationRoundResult(ArbitrationRoundState.INVALID, 0, 0, 0)
        }
        val verified = linkedMapOf<String, Boolean>()
        for (vote in votes) {
            if (vote.caseId != caseId || vote.round != round || vote.voterId !in selected ||
                vote.createdAt <= 0L || vote.createdAt > deadline ||
                (vote.createdAt > now && vote.createdAt - now > MAX_CLOCK_SKEW_MS) ||
                (vote.createdAt < now && now - vote.createdAt > MAX_VOTE_AGE_MS) ||
                vote.signature.size !in 8..128) {
                return ArbitrationRoundResult(ArbitrationRoundState.INVALID, 0, 0, 0)
            }
            val accepted = runCatching {
                verifier.verify(vote.voterId, vote.canonicalPayload(), vote.signature)
            }.getOrDefault(false)
            if (!accepted) return ArbitrationRoundResult(ArbitrationRoundState.INVALID, 0, 0, 0)
            verified[vote.voterId] = vote.approve
        }
        return evaluate(ArbitrationRound(round, selected, verified, deadline), now, quorum)
    }

    /**
     * Deterministic local round evaluation. The result remains advisory until the caller has
     * authenticated the selected arbitrator registry and replicated the full round state.
     */
    fun evaluate(round: ArbitrationRound, now: Long, quorum: Int): ArbitrationRoundResult {
        if (round.round <= 0 || now <= 0L || round.deadline <= 0L || round.selected.isEmpty() ||
            round.selected.size > 7 || round.selected.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            round.votes.keys.any { it !in round.selected } ||
            quorum !in (round.selected.size / 2 + 1)..round.selected.size) {
            return ArbitrationRoundResult(ArbitrationRoundState.INVALID, 0, 0, 0)
        }
        val yes = round.votes.values.count { it }
        val no = round.votes.size - yes
        val missing = round.selected.size - round.votes.size
        return when {
            yes >= quorum -> ArbitrationRoundResult(ArbitrationRoundState.QUORUM_MET_YES, yes, no, missing, true)
            no >= quorum -> ArbitrationRoundResult(ArbitrationRoundState.QUORUM_MET_NO, yes, no, missing, false)
            missing == 0 -> ArbitrationRoundResult(ArbitrationRoundState.TIED, yes, no, 0)
            now > round.deadline -> ArbitrationRoundResult(ArbitrationRoundState.TIMED_OUT, yes, no, missing)
            else -> ArbitrationRoundResult(ArbitrationRoundState.OPEN, yes, no, missing)
        }
    }

    @Deprecated("Use evaluateVerified; decisions remain advisory until replicated")
    fun decision(round: ArbitrationRound, now: Long, quorum: Int): Boolean? = null

    private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
    private const val MAX_VOTE_AGE_MS = 24L * 60L * 60L * 1000L
}
