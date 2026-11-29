package com.meshnet.app.roadmap

fun interface V7OriginVerifier { fun verify(frame: ProtocolV7Frame): Boolean }
fun interface V7PayloadDecryptor { fun decrypt(frame: ProtocolV7Frame): ByteArray? }
enum class InboundCommitOutcome { COMMITTED, DUPLICATE, FAILED }
fun interface GroupReceiveCommitter {
    /** Message body and replay/idempotency marker must be committed atomically. */
    fun commitMessageAndReplay(frame: ProtocolV7Frame, snapshot: ImmutableGroupSnapshot, plaintext: ByteArray): InboundCommitOutcome
}
fun interface GroupReceiptEmitter {
    /** Must persist the signed receipt before attempting network transmission. */
    fun persistAndSend(frame: ProtocolV7Frame, snapshot: ImmutableGroupSnapshot, localMemberId: String): Boolean
}

/** Snapshot is carried with the authenticated delivery envelope and committed with the inbound message. */
class GroupDeliveryRouterIntegration(
    private val verifier: V7OriginVerifier,
    private val decryptor: V7PayloadDecryptor,
    private val snapshotVerifier: GroupSnapshotSignatureVerifier,
    private val committer: GroupReceiveCommitter,
    private val receipts: GroupReceiptEmitter,
    private val onCommittedMessage: (ProtocolV7Frame, ByteArray) -> Unit = { _, _ -> }
) {
    enum class Result { REJECTED, DUPLICATE, PERSIST_FAILED, RECEIPT_FAILED, DELIVERED }
    fun receive(frame: ProtocolV7Frame, snapshot: ImmutableGroupSnapshot, activeGroupId: String, localMemberId: String, localPublicKey: String): Result {
        if (!runCatching { frame.validate() }.getOrDefault(false) || frame.groupId != activeGroupId || !runCatching { verifier.verify(frame) }.getOrDefault(false)) return Result.REJECTED
        if (snapshot.messageId != frame.messageId || snapshot.groupId != frame.groupId || snapshot.senderId != frame.origin ||
            snapshot.senderPublicKey != frame.deviceKey || snapshot.digest != frame.snapshotDigest || !snapshot.verify(snapshotVerifier)) return Result.REJECTED
        val member = snapshot.recipients.singleOrNull { it.memberId == localMemberId } ?: return Result.REJECTED
        if (member.publicKey != localPublicKey) return Result.REJECTED
        val plaintext = runCatching { decryptor.decrypt(frame) }.getOrNull() ?: return Result.REJECTED
        if (RoadmapPrimitives.sha256(plaintext) != frame.payloadHash) return Result.REJECTED
        val duplicate = when (runCatching { committer.commitMessageAndReplay(frame, snapshot, plaintext) }.getOrDefault(InboundCommitOutcome.FAILED)) {
            InboundCommitOutcome.DUPLICATE -> true
            InboundCommitOutcome.FAILED -> return Result.PERSIST_FAILED
            InboundCommitOutcome.COMMITTED -> false
        }
        // Emit even on duplicate: a prior process may have crashed after durable message commit but before receipt queueing.
        if (!duplicate) runCatching { onCommittedMessage(frame, plaintext) }
        if (!runCatching { receipts.persistAndSend(frame, snapshot, localMemberId) }.getOrDefault(false)) return Result.RECEIPT_FAILED
        return if (duplicate) Result.DUPLICATE else Result.DELIVERED
    }
}
