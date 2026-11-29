package com.meshnet.app.roadmap

import android.content.ContentValues
import com.meshnet.app.MeshQueueStore

/**
 * SQLite implementation of monotonic per-recipient delivery progress. It accepts only records
 * already cryptographically verified by PerMemberReceiptVerifier; this DAO independently checks
 * the outbound message, group and recipient row in the same transaction as replay/equivocation.
 */
class SqliteMemberReceiptStore(private val store: MeshQueueStore) : AtomicMemberReceiptStore {
    override fun recordAndAdvance(
        receiptId: String,
        digest: String,
        groupId: String,
        messageId: String,
        memberId: String,
        receiptType: String
    ): ReceiptStateCommit {
        if (!RoadmapPrimitives.isIdentifier(receiptId, 96) || !RoadmapPrimitives.isSha256(digest) ||
            !RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId, 64) ||
            !RoadmapPrimitives.isIdentifier(memberId, 64)) return ReceiptStateCommit.PERSISTENCE_FAILED
        val rank = RANK[receiptType] ?: return ReceiptStateCommit.PERSISTENCE_FAILED
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val outboundGroup = db.rawQuery(
                "SELECT status FROM v7_group_outbox WHERE message_id = ? AND group_id = ?",
                arrayOf(messageId, groupId)
            ).use { if (it.moveToFirst()) it.getString(0) else null }
                ?: return ReceiptStateCommit.PERSISTENCE_FAILED
            if (outboundGroup !in setOf(SqliteAtomicGroupOutbox.STATUS_OPEN, SqliteAtomicGroupOutbox.STATUS_COMPLETE)) {
                return ReceiptStateCommit.PERSISTENCE_FAILED
            }
            val memberExists = db.rawQuery(
                "SELECT 1 FROM v7_group_recipients WHERE message_id = ? AND member_id = ?",
                arrayOf(messageId, memberId)
            ).use { it.moveToFirst() }
            if (!memberExists) return ReceiptStateCommit.PERSISTENCE_FAILED

            val oldDigest = db.rawQuery(
                "SELECT canonical_digest FROM v7_group_receipt_events WHERE message_id = ? AND member_id = ? AND receipt_id = ?",
                arrayOf(messageId, memberId, receiptId)
            ).use { if (it.moveToFirst()) it.getString(0) else null }
            if (oldDigest != null) return if (oldDigest == digest) {
                db.setTransactionSuccessful(); ReceiptStateCommit.DUPLICATE
            } else {
                db.setTransactionSuccessful(); ReceiptStateCommit.EQUIVOCATION
            }

            val oldType = db.rawQuery(
                "SELECT highest_receipt_type FROM v7_group_recipients WHERE message_id = ? AND member_id = ?",
                arrayOf(messageId, memberId)
            ).use { if (it.moveToFirst()) it.getString(0) else null }
            val oldRank = oldType?.let { RANK[it] } ?: 0
            if (rank < oldRank) return ReceiptStateCommit.REGRESSION

            val now = System.currentTimeMillis()
            db.insertOrThrow("v7_group_receipt_events", null, ContentValues().apply {
                put("message_id", messageId)
                put("member_id", memberId)
                put("receipt_id", receiptId)
                put("canonical_digest", digest)
                put("receipt_type", receiptType)
                put("received_at", now)
            })
            if (rank > oldRank) {
                db.update("v7_group_recipients", ContentValues().apply {
                    put("highest_receipt_type", receiptType)
                    put("highest_receipt_at", now)
                }, "message_id = ? AND member_id = ?", arrayOf(messageId, memberId))
            }
            val outstanding = db.rawQuery(
                "SELECT COUNT(*) FROM v7_group_recipients WHERE message_id = ? AND COALESCE(highest_receipt_type, '') NOT IN ('DELIVERED', 'READ')",
                arrayOf(messageId)
            ).use { if (it.moveToFirst()) it.getInt(0) else 1 }
            if (outstanding == 0) {
                db.update("v7_group_outbox", ContentValues().apply {
                    put("status", SqliteAtomicGroupOutbox.STATUS_COMPLETE)
                    put("completed_at", now)
                }, "message_id = ? AND status = ?", arrayOf(messageId, SqliteAtomicGroupOutbox.STATUS_OPEN))
            }
            db.setTransactionSuccessful()
            return ReceiptStateCommit.ACCEPTED
        } catch (_: Exception) {
            return ReceiptStateCommit.PERSISTENCE_FAILED
        } finally {
            db.endTransaction()
        }
    }

    fun progress(groupId: String, messageId: String, memberId: String): String? {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId, 64) || !RoadmapPrimitives.isIdentifier(memberId, 64)) return null
        return store.readableDatabase.rawQuery(
            "SELECT r.highest_receipt_type FROM v7_group_recipients r JOIN v7_group_outbox o ON o.message_id = r.message_id WHERE o.group_id = ? AND r.message_id = ? AND r.member_id = ?",
            arrayOf(groupId, messageId, memberId)
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    companion object {
        private val RANK = mapOf("ACCEPTED" to 1, "DELIVERED" to 2, "READ" to 3)
    }
}
