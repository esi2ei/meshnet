package com.meshnet.app.roadmap


data class ReceivedGroupMessage(val groupId: String, val messageId: String, val snapshotDigest: String, val origin: String, val payload: ByteArray, val storedAt: Long)
data class PersistedReceipt(val receiptId: String, val messageId: String, val memberId: String, val type: String, val canonicalDigest: String)
interface DurableInboundMessageStore {
    /** Message body and replay marker commit atomically. */
    fun persistMessageAndReplay(message: ReceivedGroupMessage, replayKey: ReplayKey): Boolean
    /** Receipt is committed before attempting network transmission. */
    fun persistReceipt(receipt: PersistedReceipt): Boolean
}

class ReceiptPersistence(private val store: DurableInboundMessageStore) {
    fun persistBeforeReceipt(message: ReceivedGroupMessage, replayKey: ReplayKey): Boolean {
        if (message.groupId != replayKey.groupId || message.messageId != replayKey.messageId ||
            message.origin != replayKey.origin || message.snapshotDigest != replayKey.snapshotDigest || message.payload.isEmpty()) return false
        return store.persistMessageAndReplay(message, replayKey)
    }
    fun persistSignedReceipt(receipt: PersistedReceipt): Boolean =
        RoadmapPrimitives.isIdentifier(receipt.receiptId, 96) && RoadmapPrimitives.isIdentifier(receipt.messageId, 64) &&
            RoadmapPrimitives.isIdentifier(receipt.memberId, 64) && receipt.type in setOf("DELIVERED", "READ") &&
            RoadmapPrimitives.isSha256(receipt.canonicalDigest) && store.persistReceipt(receipt)
}
