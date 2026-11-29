package com.meshnet.app.roadmap


enum class GroupDeliveryState { DRAFT, WAITING_CAPABILITIES, QUEUED, SENDING, PARTIAL, DELIVERED_TO_SNAPSHOT, OFFLINE_MEMBERS, EXPIRED, CANCELLED, FAILED }
data class MemberDelivery(val memberId: String, val receipt: String?, val lastUpdated: Long)
data class GroupDeliveryView(val messageId: String, val state: GroupDeliveryState, val totalRecipients: Int, val deliveredRecipients: Int, val members: List<MemberDelivery>) {
    init { require(totalRecipients >= 0 && deliveredRecipients in 0..totalRecipients) }
    fun truthfulLabel(): String = when (state) {
        GroupDeliveryState.DELIVERED_TO_SNAPSHOT -> "Delivered to all recorded recipients"
        GroupDeliveryState.PARTIAL -> "Delivered to $deliveredRecipients of $totalRecipients recorded recipients"
        GroupDeliveryState.OFFLINE_MEMBERS -> "Some recorded recipients are offline"
        GroupDeliveryState.CANCELLED -> "Cancelled; not reported as delivered"
        GroupDeliveryState.EXPIRED -> "Expired; not reported as delivered"
        else -> state.name.lowercase().replace('_', ' ')
    }
}


/** A public-key-bound ACTIVE roster entry supplied by the membership store. */
data class ActiveGroupMemberIdentity(val memberId: String, val publicKey: String)

data class GroupCapabilityMemberStatus(
    val memberId: String,
    val state: CapabilityNegotiation.State,
    val issuedAt: Long?,
    val expiresAt: Long?
)

data class GroupCapabilityInventorySnapshot(
    val groupId: String,
    val members: List<GroupCapabilityMemberStatus>,
    val v7DataTransfersEnabled: Boolean = false
) {
    val activeMemberCount: Int get() = members.size
    val v7ReadyCount: Int get() = members.count { it.state == CapabilityNegotiation.State.V7_READY }
    val v6OnlyCount: Int get() = members.count { it.state == CapabilityNegotiation.State.V6_ONLY }
    val expiredCount: Int get() = members.count { it.state == CapabilityNegotiation.State.EXPIRED }
    val unknownCount: Int get() = members.count { it.state == CapabilityNegotiation.State.UNKNOWN || it.state == CapabilityNegotiation.State.KEY_CHANGED }
}

/**
 * Projection of signed capability leases for the current ACTIVE roster.
 * v7 is enabled only when the local device explicitly opts in and every recorded peer is ready.
 */
class GroupCapabilityInventory(
    private val leases: CapabilityLeasePersistence,
    private val now: () -> Long = System::currentTimeMillis
) {
    fun snapshot(
        groupId: String,
        localMemberId: String,
        activeMembers: List<ActiveGroupMemberIdentity>,
        v7OptIn: Boolean = false
    ): GroupCapabilityInventorySnapshot {
        require(RoadmapPrimitives.isSha256(groupId)) { "Invalid capability inventory group" }
        require(RoadmapPrimitives.isIdentifier(localMemberId, 64)) { "Invalid local member ID" }
        val current = now()
        require(current > 0L) { "Invalid capability inventory clock" }
        val members = activeMembers.asSequence()
            .filter { it.memberId != localMemberId }
            .filter { RoadmapPrimitives.isIdentifier(it.memberId, 64) }
            .distinctBy { it.memberId }
            .map { member ->
                val validKey = member.publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}"))
                val fingerprint = if (validKey) RoadmapPrimitives.sha256(member.publicKey.toByteArray(Charsets.UTF_8)) else ""
                // inspect() is read-only and includes expired leases for diagnostics; the
                // evaluator applies the real current time and cannot grant authorization here.
                val lease = if (validKey) runCatching {
                    leases.inspect(groupId, member.memberId, fingerprint)
                }.getOrNull() else null
                val state = if (lease == null) CapabilityNegotiation.State.UNKNOWN else
                    CapabilityNegotiation { current }.evaluate(
                        groupId, member.memberId, fingerprint, lease, V7CapabilityProfile.REQUIRED_FEATURES
                    )
                GroupCapabilityMemberStatus(
                    member.memberId,
                    state,
                    lease?.issuedAt?.takeIf { it > 0L },
                    lease?.expiresAt
                )
            }
            .sortedBy { it.memberId }
            .toList()
        val allReady = v7OptIn && members.isNotEmpty() && members.all { it.state == CapabilityNegotiation.State.V7_READY }
        return GroupCapabilityInventorySnapshot(groupId, members, v7DataTransfersEnabled = allReady)
    }
}


/** Read-only projection of durable sender-side evidence for one immutable group snapshot. */
data class GroupRecipientProgressRecord(
    val memberId: String,
    val highestReceipt: String?,
    val updatedAt: Long?
)

data class GroupDeliveryProgressRecord(
    val messageId: String,
    val state: GroupDeliveryState,
    val createdAt: Long,
    val expiresAt: Long,
    val attempts: Int,
    val totalRecipients: Int,
    val acceptedRecipients: Int,
    val deliveredRecipients: Int,
    val readRecipients: Int,
    val members: List<GroupRecipientProgressRecord>
) {
    init {
        require(RoadmapPrimitives.isIdentifier(messageId, 64))
        require(createdAt > 0L && expiresAt > createdAt)
        require(attempts >= 0)
        require(totalRecipients in 1..512)
        require(acceptedRecipients in 0..totalRecipients)
        require(deliveredRecipients in 0..totalRecipients)
        require(readRecipients in 0..totalRecipients)
        require(readRecipients <= deliveredRecipients && deliveredRecipients <= acceptedRecipients)
        require(members.size == totalRecipients)
        require(members.map { it.memberId }.distinct().size == totalRecipients)
        require(members.all {
            RoadmapPrimitives.isIdentifier(it.memberId, 64) &&
                (it.highestReceipt == null || it.highestReceipt in setOf("ACCEPTED", "DELIVERED", "READ")) &&
                (it.updatedAt == null || it.updatedAt >= createdAt)
        })
        require(members.count { it.highestReceipt != null } == acceptedRecipients)
        require(members.count { it.highestReceipt == "DELIVERED" || it.highestReceipt == "READ" } == deliveredRecipients)
        require(members.count { it.highestReceipt == "READ" } == readRecipients)
        when (state) {
            GroupDeliveryState.QUEUED -> require(attempts == 0 && acceptedRecipients == 0)
            GroupDeliveryState.SENDING -> require(attempts > 0 && deliveredRecipients == 0)
            GroupDeliveryState.PARTIAL -> require(attempts > 0 && deliveredRecipients in 1 until totalRecipients)
            GroupDeliveryState.DELIVERED_TO_SNAPSHOT -> require(attempts > 0 && deliveredRecipients == totalRecipients)
            GroupDeliveryState.EXPIRED -> if (deliveredRecipients > 0) require(attempts > 0)
            GroupDeliveryState.CANCELLED -> require(attempts == 0 && acceptedRecipients == 0 && deliveredRecipients == 0)
            else -> Unit
        }
    }

    fun truthfulLabel(): String = when (state) {
        GroupDeliveryState.DELIVERED_TO_SNAPSHOT -> "Delivered to all recorded recipients"
        GroupDeliveryState.PARTIAL -> "Delivered to $deliveredRecipients of $totalRecipients recorded recipients"
        GroupDeliveryState.SENDING -> "Dispatch attempted; receipt not yet confirmed"
        GroupDeliveryState.QUEUED -> "Queued; no recipient receipt confirmed"
        GroupDeliveryState.EXPIRED -> if (deliveredRecipients > 0)
            "Expired after partial delivery: $deliveredRecipients of $totalRecipients recipients confirmed"
        else "Expired; no delivery receipt confirmed"
        GroupDeliveryState.CANCELLED -> "Cancelled before dispatch; no delivery receipt confirmed"
        GroupDeliveryState.FAILED -> "Quarantined; manual investigation required"
        else -> state.name.lowercase().replace('_', ' ')
    }
}
