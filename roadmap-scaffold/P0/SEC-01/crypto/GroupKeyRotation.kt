package com.meshnet.app.roadmap


data class KeyRotationPlan(val groupId: String, val previousEpoch: Long, val nextEpoch: Long, val requiredRecipients: Set<String>, val acknowledgedRecipients: Set<String>) {
    fun readyToCommit(): Boolean = previousEpoch >= 0 && previousEpoch < Long.MAX_VALUE && nextEpoch == previousEpoch + 1 && requiredRecipients.isNotEmpty() && acknowledgedRecipients.containsAll(requiredRecipients)
}
class GroupKeyRotation {
    fun acknowledge(plan: KeyRotationPlan, memberId: String): KeyRotationPlan? =
        if (memberId !in plan.requiredRecipients || plan.nextEpoch != plan.previousEpoch + 1) null
        else plan.copy(acknowledgedRecipients = plan.acknowledgedRecipients + memberId)
    fun commit(plan: KeyRotationPlan): Long? = plan.nextEpoch.takeIf { plan.readyToCommit() }
}
