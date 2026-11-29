package com.meshnet.app.roadmap


data class GovernanceMember(
    val memberId: String,
    val verified: Boolean,
    val joinedAt: Long,
    val suspended: Boolean,
    val quotaWeight: Int
)

object EligibilityAndQuotaPolicy {
    /** Local eligibility signal only; callers must separately establish owner-authoritative roster state. */
    fun eligible(member: GovernanceMember, now: Long, minTenureMs: Long): Boolean =
        RoadmapPrimitives.isIdentifier(member.memberId, 64) && member.verified && !member.suspended &&
            now > 0L && minTenureMs >= 0L && member.joinedAt in 1..now &&
            now - member.joinedAt >= minTenureMs

    fun weight(member: GovernanceMember, maxWeight: Int = 5): Int =
        if (maxWeight !in 1..100 || !RoadmapPrimitives.isIdentifier(member.memberId, 64) ||
            !member.verified || member.suspended || member.quotaWeight <= 0) 0
        else member.quotaWeight.coerceAtMost(maxWeight)
}
