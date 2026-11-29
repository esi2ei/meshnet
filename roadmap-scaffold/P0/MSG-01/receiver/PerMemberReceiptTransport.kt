package com.meshnet.app.roadmap

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

data class ReceiptEnvelope(val groupId: String, val messageId: String, val snapshotDigest: String, val memberId: String, val memberPublicKey: String, val receiptId: String, val type: String, val createdAt: Long, val signature: ByteArray)
fun interface ReceiptSigner { fun sign(domain: String, canonicalPayload: ByteArray): ByteArray }
fun interface ReceiptSender { fun sendTo(destination: String, encoded: ByteArray): Boolean }

data class ReceiptDispatchRecord(
    val receiptId: String, val groupId: String, val messageId: String, val snapshotDigest: String, val memberId: String, val destination: String,
    val receiptType: String, val canonicalDigest: String, val encoded: ByteArray, val createdAt: Long, val sentAt: Long? = null
)
interface ReceiptDispatchOutbox {
    /** Idempotently persist or return the original signed receipt; includes already-sent receipt IDs. */
    fun enqueueIfAbsent(record: ReceiptDispatchRecord): ReceiptDispatchRecord?
    fun pending(limit: Int): List<ReceiptDispatchRecord>
    fun markSent(receiptId: String, sentAt: Long): Boolean
}

class PerMemberReceiptTransport(
    private val signer: ReceiptSigner,
    private val outbox: ReceiptDispatchOutbox,
    private val sender: ReceiptSender
) {
    fun createAndSend(destination: String, groupId: String, messageId: String, digest: String, memberId: String, publicKey: String, type: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!RoadmapPrimitives.isIdentifier(destination, 64) || !RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isSha256(digest) ||
            !RoadmapPrimitives.isIdentifier(messageId, 64) || !RoadmapPrimitives.isIdentifier(memberId, 64) || !publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) ||
            type !in setOf("DELIVERED", "READ") || now <= 0) return false
        val receiptId = RoadmapPrimitives.sha256("meshnet-receipt-id-v7|$groupId|$messageId|$memberId|$type|$digest".toByteArray()).take(48)
        val payload = canonicalPayload(groupId, messageId, digest, memberId, publicKey, receiptId, type, now)
        val signature = runCatching { signer.sign("meshnet-group-receipt-v7", payload) }.getOrNull()?.takeIf { it.size in 8..128 } ?: return false
        val encoded = runCatching { encodeEnvelope(payload, signature) }.getOrNull() ?: return false
        val proposed = ReceiptDispatchRecord(receiptId, groupId, messageId, digest, memberId, destination, type, RoadmapPrimitives.sha256(payload + signature), encoded, now)
        val record = runCatching { outbox.enqueueIfAbsent(proposed) }.getOrNull() ?: return false
        if (record.sentAt != null) return true // A previous attempt already transmitted this deterministic receipt.
        if (!runCatching { sender.sendTo(record.destination, record.encoded) }.getOrDefault(false)) return false // Durable pending item remains for retry.
        return runCatching { outbox.markSent(receiptId, now) }.getOrDefault(false)
    }

    /** Retries persisted receipts after reconnect. A successful send whose mark fails may be repeated idempotently. */
    fun retryPending(limit: Int = 32): Int {
        if (limit !in 1..MAX_RETRY_BATCH) return 0
        var sent = 0
        val pending = runCatching { outbox.pending(limit) }.getOrNull() ?: return 0
        pending.forEach { record ->
            val delivered = runCatching { sender.sendTo(record.destination, record.encoded) }.getOrDefault(false)
            if (delivered && runCatching { outbox.markSent(record.receiptId, nowMillis()) }.getOrDefault(false)) sent++
        }
        return sent
    }

    private fun canonicalPayload(group: String, message: String, snapshot: String, member: String, key: String, receipt: String, type: String, createdAt: Long): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            listOf("meshnet-group-receipt-v7", group, message, snapshot, member, key, receipt, type).forEach {
                RoadmapPrimitives.writeLengthPrefixed(d, it.toByteArray(Charsets.UTF_8), 512)
            }
            d.writeLong(createdAt)
        }
        return out.toByteArray()
    }

    private fun encodeEnvelope(payload: ByteArray, signature: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(0x4D4E5237); d.writeShort(7)
            RoadmapPrimitives.writeLengthPrefixed(d, payload, 4096)
            RoadmapPrimitives.writeLengthPrefixed(d, signature, 128)
        }
        return out.toByteArray()
    }

    private fun nowMillis() = System.currentTimeMillis()
    companion object { private const val MAX_RETRY_BATCH = 32 }
}


data class SignedMemberReceipt(
    val groupId: String, val messageId: String, val snapshotDigest: String,
    val memberId: String, val memberPublicKey: String, val receiptId: String,
    val type: String, val createdAt: Long, val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            listOf("meshnet-group-receipt-v7", groupId, messageId, snapshotDigest, memberId, memberPublicKey, receiptId, type).forEach {
                RoadmapPrimitives.writeLengthPrefixed(d, it.toByteArray(Charsets.UTF_8), 512)
            }
            d.writeLong(createdAt)
        }
        return out.toByteArray()
    }
}

fun interface MemberReceiptSignatureVerifier { fun verify(senderId: String, senderPublicKey: String, domain: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean }
enum class ReceiptStateCommit { ACCEPTED, DUPLICATE, EQUIVOCATION, REGRESSION, PERSISTENCE_FAILED }
fun interface AtomicMemberReceiptStore {
    /** Receipt-ID replay tracking and per-member monotonic progress update must commit together. */
    fun recordAndAdvance(receiptId: String, digest: String, groupId: String, messageId: String, memberId: String, receiptType: String): ReceiptStateCommit
}
enum class MemberReceiptResult { ACCEPTED, DUPLICATE, REJECTED, EQUIVOCATION }

/** Validates the outer authenticated peer, signed inner receipt, snapshot membership and monotonic progression. */
class PerMemberReceiptVerifier(
    private val signatureVerifier: MemberReceiptSignatureVerifier,
    private val stateStore: AtomicMemberReceiptStore,
    private val snapshotVerifier: GroupSnapshotSignatureVerifier,
    private val now: () -> Long = System::currentTimeMillis
) {
    fun verify(receipt: SignedMemberReceipt, snapshot: ImmutableGroupSnapshot, outerOrigin: String, outerPublicKey: String): MemberReceiptResult {
        if (!snapshot.verify(snapshotVerifier) || receipt.groupId != snapshot.groupId || receipt.messageId != snapshot.messageId ||
            receipt.snapshotDigest != snapshot.digest || receipt.memberId != outerOrigin || receipt.memberPublicKey != outerPublicKey ||
            receipt.createdAt < snapshot.createdAt || receipt.createdAt > now() + 300_000L ||
            receipt.type !in setOf("ACCEPTED", "DELIVERED", "READ") || !RoadmapPrimitives.isIdentifier(receipt.receiptId,96) ||
            receipt.signature.size !in 8..128 || snapshot.recipients.count { it.memberId == receipt.memberId && it.publicKey == receipt.memberPublicKey } != 1) return MemberReceiptResult.REJECTED
        val expectedReceiptId = RoadmapPrimitives.sha256("meshnet-receipt-id-v7|${receipt.groupId}|${receipt.messageId}|${receipt.memberId}|${receipt.type}|${receipt.snapshotDigest}".toByteArray()).take(48)
        if (receipt.receiptId != expectedReceiptId) return MemberReceiptResult.REJECTED
        val payload = runCatching { receipt.canonicalPayload() }.getOrNull() ?: return MemberReceiptResult.REJECTED
        if (!runCatching { signatureVerifier.verify(receipt.memberId, receipt.memberPublicKey, "meshnet-group-receipt-v7", payload, receipt.signature) }.getOrDefault(false)) return MemberReceiptResult.REJECTED
        val digest = RoadmapPrimitives.sha256(payload + receipt.signature)
        return when (runCatching { stateStore.recordAndAdvance(receipt.receiptId, digest, receipt.groupId, receipt.messageId, receipt.memberId, receipt.type) }.getOrDefault(ReceiptStateCommit.PERSISTENCE_FAILED)) {
            ReceiptStateCommit.ACCEPTED -> MemberReceiptResult.ACCEPTED
            ReceiptStateCommit.DUPLICATE -> MemberReceiptResult.DUPLICATE
            ReceiptStateCommit.EQUIVOCATION -> MemberReceiptResult.EQUIVOCATION
            ReceiptStateCommit.REGRESSION, ReceiptStateCommit.PERSISTENCE_FAILED -> MemberReceiptResult.REJECTED
        }
    }
}
