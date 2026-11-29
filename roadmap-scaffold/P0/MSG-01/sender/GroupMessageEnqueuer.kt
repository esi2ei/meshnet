package com.meshnet.app.roadmap

data class GroupOutboundRecord(val frame: ProtocolV7Frame, val snapshot: ImmutableGroupSnapshot)
interface AtomicGroupOutbox {
    /** Must commit frame, signed immutable snapshot and every recipient row in one transaction. */
    fun enqueue(record: GroupOutboundRecord): Boolean
}

class GroupMessageEnqueuer(
    private val snapshots: GroupSnapshotProvider,
    private val frameVerifier: V7OriginVerifier,
    private val snapshotVerifier: GroupSnapshotSignatureVerifier,
    private val outbox: AtomicGroupOutbox
) {
    /**
     * Snapshot is created exactly once, then supplied to the frame builder. This avoids the
     * impossible old flow where a prebuilt frame had to guess a future randomized ECDSA snapshot
     * digest. No frame reaches durable storage until both signatures and every identity binding pass.
     */
    fun enqueue(
        messageId: String,
        senderId: String,
        projection: MembershipProjection,
        buildFrame: (ImmutableGroupSnapshot) -> ProtocolV7Frame?
    ): ProtocolV7Frame? {
        if (!projection.complete || projection.conflicted) return null
        val snapshot = runCatching { snapshots.create(messageId, senderId, projection) }.getOrNull() ?: return null
        if (!snapshot.verify(snapshotVerifier)) return null
        val frame = runCatching { buildFrame(snapshot) }.getOrNull() ?: return null
        if (!runCatching { frame.validate() && frameVerifier.verify(frame) }.getOrDefault(false)) return null
        if (frame.groupId != snapshot.groupId || frame.origin != snapshot.senderId ||
            frame.deviceKey != snapshot.senderPublicKey || frame.snapshotDigest != snapshot.digest ||
            frame.messageId != snapshot.messageId) return null
        if (!runCatching { outbox.enqueue(GroupOutboundRecord(frame, snapshot)) }.getOrDefault(false)) return null
        return frame
    }
}
