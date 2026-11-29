package com.meshnet.app.roadmap


data class VoteTally(val yes: Int, val no: Int, val abstain: Int, val eligible: Int)
object VotingQuorumAndTieBreak {
    fun accepted(tally: VoteTally, quorumPercent: Int = 50): Boolean {
        if (quorumPercent !in 1..100 || tally.eligible <= 0 || listOf(tally.yes,tally.no,tally.abstain).any { it < 0 }) return false
        if (tally.yes + tally.no + tally.abstain > tally.eligible) return false
        val participation = tally.yes.toLong() + tally.no.toLong() + tally.abstain.toLong()
        return participation * 100L >= tally.eligible.toLong() * quorumPercent && tally.yes > tally.no
    }
}
