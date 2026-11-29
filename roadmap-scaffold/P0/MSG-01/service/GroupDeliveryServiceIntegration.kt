package com.meshnet.app.roadmap

class GroupDeliveryServiceIntegration(
    private val capabilities: CapabilityNegotiation,
    private val capabilityLeases: CapabilityLeasePersistence,
    private val enqueue: GroupMessageEnqueuer,
    private val dispatch: (ProtocolV7Frame) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis
) {
    enum class SendResult { STORAGE_UNAVAILABLE, WAITING_CAPABILITIES, STALE_MEMBERSHIP, QUEUE_REJECTED, DISPATCHED, DISPATCH_FAILED }

    fun send(
        messageId: String,
        senderId: String,
        projection: MembershipProjection,
        peerFingerprints: Map<String, String>,
        requiredFeatures: Set<String>,
        buildFrame: (ImmutableGroupSnapshot) -> ProtocolV7Frame?
    ): SendResult {
        if (!projection.complete || projection.conflicted) return SendResult.STALE_MEMBERSHIP
        val expectedRecipients = projection.members.map { it.memberId }.filterNot { it == senderId }.toSet()
        if (expectedRecipients.isEmpty() || peerFingerprints.keys != expectedRecipients ||
            peerFingerprints.values.any { !RoadmapPrimitives.isSha256(it) }) return SendResult.WAITING_CAPABILITIES
        val leases = expectedRecipients.associateWith { peer ->
            val fingerprint = peerFingerprints.getValue(peer)
            fingerprint to runCatching { capabilityLeases.find(projection.groupId, peer, fingerprint, now()) }.getOrNull()
        }
        // A caller cannot accidentally bypass the safety profile by passing an empty feature set.
        if (!capabilities.allReady(leases, projection.groupId, requiredFeatures + V7CapabilityProfile.REQUIRED_FEATURES)) {
            return SendResult.WAITING_CAPABILITIES
        }
        val frame = enqueue.enqueue(messageId, senderId, projection, buildFrame) ?: return SendResult.QUEUE_REJECTED
        // The atomic enqueue leaves the record durable even if immediate network dispatch fails.
        return if (runCatching { dispatch(frame) }.getOrDefault(false)) SendResult.DISPATCHED else SendResult.DISPATCH_FAILED
    }
}
