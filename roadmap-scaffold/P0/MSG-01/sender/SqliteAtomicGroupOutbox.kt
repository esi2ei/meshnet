package com.meshnet.app.roadmap

import android.content.ContentValues
import com.meshnet.app.MeshQueueStore

interface DurableGroupOutbox : AtomicGroupOutbox {
    fun pending(limit: Int = 32): List<GroupOutboundRecord>
    fun pendingReady(limit: Int = 32, at: Long = System.currentTimeMillis(), retryDelayMillis: Long = 30_000L): List<GroupOutboundRecord>
    fun find(messageId: String): GroupOutboundRecord?
    fun snapshotFor(groupId: String, messageId: String): ImmutableGroupSnapshot?
    fun noteDispatchAttempt(messageId: String, attemptedAt: Long = System.currentTimeMillis()): Boolean
    fun status(messageId: String): String?
    fun deliveryProgress(groupId: String, limit: Int = 50): List<GroupDeliveryProgressRecord>
    fun cancel(groupId: String, messageId: String, cancelledAt: Long = System.currentTimeMillis()): Boolean
}

/**
 * Real Android SQLite adapter for v7 sender records. It uses dedicated v7 tables in the
 * existing Outbox database and never exposes binary v7 rows to the v6 MeshFrame dispatcher.
 * Frame, immutable snapshot and all recipient rows are committed in one SQLite transaction.
 */
class SqliteAtomicGroupOutbox(
    private val store: MeshQueueStore,
    private val snapshotVerifier: GroupSnapshotSignatureVerifier,
    private val frameVerifier: V7OriginVerifier,
    private val now: () -> Long = System::currentTimeMillis
) : DurableGroupOutbox {
    override fun enqueue(record: GroupOutboundRecord): Boolean {
        val frame = record.frame
        val snapshot = record.snapshot
        val current = now()
        if (!runCatching { frame.validate(current) && frameVerifier.verify(frame) }.getOrDefault(false)) return false
        if (snapshot.messageId != frame.messageId || snapshot.groupId != frame.groupId ||
            snapshot.senderId != frame.origin || snapshot.senderPublicKey != frame.deviceKey ||
            snapshot.digest != frame.snapshotDigest || snapshot.recipients.isEmpty() ||
            snapshot.recipients.size > MAX_RECIPIENTS || snapshot.senderId in snapshot.recipients.map { it.memberId } ||
            snapshot.recipients.map { it.memberId }.distinct().size != snapshot.recipients.size ||
            RoadmapPrimitives.sha256(snapshot.canonicalPayload() + snapshot.signature) != snapshot.digest ||
            snapshot.signature.size !in 8..128 || !snapshot.verify(snapshotVerifier, current)) return false

        val frameBytes = runCatching { frame.encode(current) }.getOrNull() ?: return false
        val snapshotPayload = runCatching { snapshot.canonicalPayload() }.getOrNull() ?: return false
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val existing = db.rawQuery(
                "SELECT frame, snapshot_payload, snapshot_signature, snapshot_digest FROM v7_group_outbox WHERE message_id = ?",
                arrayOf(frame.messageId)
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else Existing(
                    cursor.getBlob(0), cursor.getBlob(1), cursor.getBlob(2), cursor.getString(3)
                )
            }
            if (existing != null) {
                val same = existing.frame.contentEquals(frameBytes) &&
                    existing.snapshotPayload.contentEquals(snapshotPayload) &&
                    existing.snapshotSignature.contentEquals(snapshot.signature) && existing.snapshotDigest == snapshot.digest
                val recipientSetMatches = db.rawQuery(
                    "SELECT member_id, expected_public_key FROM v7_group_recipients WHERE message_id = ? ORDER BY member_id",
                    arrayOf(frame.messageId)
                ).use { cursor ->
                    val stored = linkedMapOf<String, String>()
                    while (cursor.moveToNext()) stored[cursor.getString(0)] = cursor.getString(1)
                    stored == snapshot.recipients.associate { it.memberId to it.publicKey }.toSortedMap()
                }
                if (!same || !recipientSetMatches) return false
                db.setTransactionSuccessful()
                return true
            }

            pruneTerminal(db, current - TERMINAL_RETENTION_MS)
            val outboxCount = db.rawQuery("SELECT COUNT(*) FROM v7_group_outbox", null).use { if (it.moveToFirst()) it.getInt(0) else MAX_MESSAGES }
            val recipientCount = db.rawQuery("SELECT COUNT(*) FROM v7_group_recipients", null).use { if (it.moveToFirst()) it.getInt(0) else MAX_TOTAL_RECIPIENTS }
            if (outboxCount >= MAX_MESSAGES || recipientCount + snapshot.recipients.size > MAX_TOTAL_RECIPIENTS) return false

            db.insertOrThrow("v7_group_outbox", null, ContentValues().apply {
                put("message_id", frame.messageId)
                put("group_id", frame.groupId)
                put("frame", frameBytes)
                put("snapshot_payload", snapshotPayload)
                put("snapshot_signature", snapshot.signature)
                put("snapshot_digest", snapshot.digest)
                put("created_at", frame.createdAt)
                put("expires_at", frame.expiresAt)
                put("attempts", 0)
                put("status", STATUS_OPEN)
            })
            snapshot.recipients.sortedBy { it.memberId }.forEach { member ->
                db.insertOrThrow("v7_group_recipients", null, ContentValues().apply {
                    put("message_id", frame.messageId)
                    put("member_id", member.memberId)
                    put("expected_public_key", member.publicKey)
                })
            }
            db.setTransactionSuccessful()
            return true
        } catch (_: Exception) {
            return false
        } finally {
            db.endTransaction()
        }
    }

    override fun pending(limit: Int): List<GroupOutboundRecord> = pendingReady(limit, now(), 0L)

    override fun pendingReady(limit: Int, at: Long, retryDelayMillis: Long): List<GroupOutboundRecord> {
        if (limit !in 1..MAX_PENDING_READ || at <= 0 || retryDelayMillis !in 0..MAX_RETRY_DELAY_MS) return emptyList()
        val current = at
        val db = store.writableDatabase
        db.update("v7_group_outbox", ContentValues().apply { put("status", STATUS_EXPIRED) },
            "status = ? AND expires_at <= ?", arrayOf(STATUS_OPEN, current.toString()))
        db.beginTransaction()
        try {
            pruneTerminal(db, current - TERMINAL_RETENTION_MS)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val cutoff = current - retryDelayMillis
        val rows = db.rawQuery(
            "SELECT message_id, group_id, frame, snapshot_payload, snapshot_signature, snapshot_digest FROM v7_group_outbox WHERE status = ? AND expires_at > ? AND (last_attempt_at IS NULL OR last_attempt_at <= ?) ORDER BY created_at, message_id LIMIT ?",
            arrayOf(STATUS_OPEN, current.toString(), cutoff.toString(), limit.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    Stored(cursor.getString(0), cursor.getString(1), cursor.getBlob(2), cursor.getBlob(3), cursor.getBlob(4), cursor.getString(5))
                )
            }
        }
        return rows.mapNotNull { decodeStored(it, current) }
    }

    override fun find(messageId: String): GroupOutboundRecord? {
        if (!RoadmapPrimitives.isIdentifier(messageId, 64)) return null
        val current = now()
        val stored = store.readableDatabase.rawQuery(
            "SELECT message_id, group_id, frame, snapshot_payload, snapshot_signature, snapshot_digest FROM v7_group_outbox WHERE message_id = ? AND status = ? AND expires_at > ?",
            arrayOf(messageId, STATUS_OPEN, current.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else Stored(
                cursor.getString(0), cursor.getString(1), cursor.getBlob(2), cursor.getBlob(3), cursor.getBlob(4), cursor.getString(5)
            )
        } ?: return null
        return decodeStored(stored, current)
    }

    override fun snapshotFor(groupId: String, messageId: String): ImmutableGroupSnapshot? {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId, 64)) return null
        val current = now()
        val row = store.readableDatabase.rawQuery(
            "SELECT group_id, snapshot_payload, snapshot_signature, snapshot_digest, frame, message_id FROM v7_group_outbox WHERE group_id = ? AND message_id = ? AND status IN (?, ?) AND expires_at > ?",
            arrayOf(groupId, messageId, STATUS_OPEN, STATUS_COMPLETE, current.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else SnapshotRow(
                cursor.getString(0), cursor.getBlob(1), cursor.getBlob(2), cursor.getString(3), cursor.getBlob(4), cursor.getString(5)
            )
        } ?: return null
        val snapshot = decodeSnapshot(row.snapshotPayload, row.snapshotSignature) ?: return null
        val frame = runCatching { ProtocolV7Frame.decode(row.frame, current) }.getOrNull() ?: return null
        if (row.groupId != groupId || row.snapshotDigest != snapshot.digest || row.messageId != messageId ||
            frame.messageId != messageId || frame.groupId != groupId || frame.snapshotDigest != snapshot.digest ||
            snapshot.messageId != messageId || snapshot.groupId != groupId || snapshot.senderId != frame.origin ||
            snapshot.senderPublicKey != frame.deviceKey || !snapshot.verify(snapshotVerifier, current) || !frameVerifier.verify(frame)) return null
        return snapshot
    }

    private fun decodeStored(stored: Stored, current: Long): GroupOutboundRecord? {
        val decoded = runCatching {
            val frame = ProtocolV7Frame.decode(stored.frame, current)
            val snapshot = decodeSnapshot(stored.snapshotPayload, stored.snapshotSignature)
                ?: throw IllegalArgumentException("Corrupt immutable snapshot")
            require(frame.messageId == stored.messageId && frame.groupId == stored.groupId &&
                frame.snapshotDigest == stored.snapshotDigest && snapshot.messageId == frame.messageId &&
                snapshot.groupId == frame.groupId && snapshot.digest == frame.snapshotDigest &&
                snapshot.senderId == frame.origin && snapshot.senderPublicKey == frame.deviceKey &&
                snapshot.verify(snapshotVerifier, current) && frameVerifier.verify(frame))
            GroupOutboundRecord(frame, snapshot)
        }.getOrNull()
        if (decoded == null) {
            store.writableDatabase.update("v7_group_outbox", ContentValues().apply { put("status", STATUS_QUARANTINED) },
                "message_id = ? AND status = ?", arrayOf(stored.messageId, STATUS_OPEN))
        }
        return decoded
    }

    override fun noteDispatchAttempt(messageId: String, attemptedAt: Long): Boolean {
        if (!RoadmapPrimitives.isIdentifier(messageId, 64) || attemptedAt <= 0) return false
        val db = store.writableDatabase
        db.execSQL(
            "UPDATE v7_group_outbox SET attempts = attempts + 1, last_attempt_at = ? WHERE message_id = ? AND status = ? AND expires_at > ?",
            arrayOf<Any?>(attemptedAt, messageId, STATUS_OPEN, attemptedAt)
        )
        return db.rawQuery("SELECT changes()", null).use { it.moveToFirst() && it.getInt(0) == 1 }
    }


    override fun status(messageId: String): String? {
        if (!RoadmapPrimitives.isIdentifier(messageId, 64)) return null
        return store.readableDatabase.rawQuery(
            "SELECT status FROM v7_group_outbox WHERE message_id = ?", arrayOf(messageId)
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    /**
     * Returns only durable evidence from this group's immutable recipient snapshots.
     * A missing receipt is never inferred to mean that a member is offline or delivered.
     */
    override fun deliveryProgress(groupId: String, limit: Int): List<GroupDeliveryProgressRecord> {
        require(RoadmapPrimitives.isSha256(groupId)) { "Invalid progress group" }
        require(limit in 1..MAX_PROGRESS_READ) { "Invalid progress limit" }
        val current = now()
        check(current > 0L) { "Invalid progress clock" }
        val db = store.writableDatabase
        db.beginTransaction()
        try {
        db.update(
            "v7_group_outbox", ContentValues().apply { put("status", STATUS_EXPIRED) },
            "group_id = ? AND status = ? AND expires_at <= ?",
            arrayOf(groupId, STATUS_OPEN, current.toString())
        )
        val summaries = db.rawQuery(
            """
            SELECT o.message_id, o.status, o.created_at, o.expires_at, o.attempts,
                   COUNT(r.member_id),
                   COALESCE(SUM(CASE WHEN r.highest_receipt_type IN ('ACCEPTED','DELIVERED','READ') THEN 1 ELSE 0 END), 0),
                   COALESCE(SUM(CASE WHEN r.highest_receipt_type IN ('DELIVERED','READ') THEN 1 ELSE 0 END), 0),
                   COALESCE(SUM(CASE WHEN r.highest_receipt_type = 'READ' THEN 1 ELSE 0 END), 0)
            FROM v7_group_outbox o
            LEFT JOIN v7_group_recipients r ON r.message_id = o.message_id
            WHERE o.group_id = ?
            GROUP BY o.message_id
            ORDER BY o.created_at DESC, o.message_id DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(groupId, limit.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    ProgressSummary(
                        messageId = cursor.getString(0),
                        status = cursor.getString(1),
                        createdAt = cursor.getLong(2),
                        expiresAt = cursor.getLong(3),
                        attempts = cursor.getInt(4),
                        totalRecipients = cursor.getInt(5),
                        acceptedRecipients = cursor.getInt(6),
                        deliveredRecipients = cursor.getInt(7),
                        readRecipients = cursor.getInt(8)
                    )
                )
            }
        }
        val projection = summaries.map { summary ->
            val members = db.rawQuery(
                "SELECT member_id, highest_receipt_type, highest_receipt_at FROM v7_group_recipients WHERE message_id = ? ORDER BY member_id",
                arrayOf(summary.messageId)
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(
                        GroupRecipientProgressRecord(
                            memberId = cursor.getString(0),
                            highestReceipt = cursor.getString(1),
                            updatedAt = if (cursor.isNull(2)) null else cursor.getLong(2)
                        )
                    )
                }
            }
            val state = when (summary.status) {
                STATUS_COMPLETE -> if (summary.attempts > 0 && summary.totalRecipients > 0 &&
                    summary.deliveredRecipients == summary.totalRecipients) GroupDeliveryState.DELIVERED_TO_SNAPSHOT
                    else GroupDeliveryState.FAILED
                STATUS_EXPIRED -> if (summary.deliveredRecipients == 0 || summary.attempts > 0)
                    GroupDeliveryState.EXPIRED else GroupDeliveryState.FAILED
                STATUS_CANCELLED -> if (summary.attempts == 0 && summary.acceptedRecipients == 0 &&
                    summary.deliveredRecipients == 0) GroupDeliveryState.CANCELLED else GroupDeliveryState.FAILED
                STATUS_QUARANTINED -> GroupDeliveryState.FAILED
                STATUS_OPEN -> when {
                    summary.deliveredRecipients in 1 until summary.totalRecipients && summary.attempts > 0 -> GroupDeliveryState.PARTIAL
                    summary.deliveredRecipients > 0 -> GroupDeliveryState.FAILED
                    summary.attempts > 0 -> GroupDeliveryState.SENDING
                    summary.acceptedRecipients == 0 -> GroupDeliveryState.QUEUED
                    else -> GroupDeliveryState.FAILED
                }
                else -> GroupDeliveryState.FAILED
            }
            GroupDeliveryProgressRecord(
                messageId = summary.messageId, state = state, createdAt = summary.createdAt,
                expiresAt = summary.expiresAt, attempts = summary.attempts,
                totalRecipients = summary.totalRecipients, acceptedRecipients = summary.acceptedRecipients,
                deliveredRecipients = summary.deliveredRecipients, readRecipients = summary.readRecipients,
                members = members
            )
        }
        db.setTransactionSuccessful()
        return projection
        } finally {
            db.endTransaction()
        }
    }

    /** Explicit cancellation is terminal and never represented as successful delivery. */
    override fun cancel(groupId: String, messageId: String, cancelledAt: Long): Boolean {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId, 64) || cancelledAt <= 0L) return false
        val updated = store.writableDatabase.update(
            "v7_group_outbox", ContentValues().apply {
                put("status", STATUS_CANCELLED)
                put("completed_at", cancelledAt)
            },
            "group_id = ? AND message_id = ? AND status = ? AND attempts = 0 AND expires_at > ?",
            arrayOf(groupId, messageId, STATUS_OPEN, cancelledAt.toString())
        )
        return updated == 1
    }

    /** Only fully delivered and never-dispatched cancelled history is eligible for 90-day retention. Expired/partial and quarantined evidence is retained until an explicit recovery/export policy exists. */
    private fun pruneTerminal(db: android.database.sqlite.SQLiteDatabase, cutoff: Long) {
        // Keep a full retention window from record creation even when terminal metadata is
        // malformed, missing, or supplied by a caller with a skewed clock. The terminal
        // timestamp adds a second guard; neither condition alone may delete fresh evidence.
        val terminal = "message_id IN (SELECT message_id FROM v7_group_outbox WHERE status IN ('COMPLETE','CANCELLED') AND created_at < ? AND COALESCE(completed_at, expires_at, created_at) < ?)"
        val args = arrayOf(cutoff.toString(), cutoff.toString())
        db.delete("v7_group_receipt_events", terminal, args)
        db.delete("v7_group_recipients", terminal, args)
        db.delete("v7_group_outbox", "status IN ('COMPLETE','CANCELLED') AND created_at < ? AND COALESCE(completed_at, expires_at, created_at) < ?", args)
    }

    private fun decodeSnapshot(payload: ByteArray, signature: ByteArray): ImmutableGroupSnapshot? {
        val encoded = java.io.ByteArrayOutputStream().also { out ->
            java.io.DataOutputStream(out).use { data ->
                data.writeInt(0x4D4E5337); data.writeInt(1)
                RoadmapPrimitives.writeLengthPrefixed(data, payload, 128 * 1024)
                RoadmapPrimitives.writeLengthPrefixed(data, signature, 128)
            }
        }.toByteArray()
        return ImmutableGroupSnapshotCodec.decode(encoded)
    }

    private data class ProgressSummary(
        val messageId: String, val status: String, val createdAt: Long, val expiresAt: Long,
        val attempts: Int, val totalRecipients: Int, val acceptedRecipients: Int,
        val deliveredRecipients: Int, val readRecipients: Int
    )
    private data class SnapshotRow(
        val groupId: String, val snapshotPayload: ByteArray, val snapshotSignature: ByteArray,
        val snapshotDigest: String, val frame: ByteArray, val messageId: String
    )
    private data class Existing(val frame: ByteArray, val snapshotPayload: ByteArray, val snapshotSignature: ByteArray, val snapshotDigest: String)
    private data class Stored(val messageId: String, val groupId: String, val frame: ByteArray, val snapshotPayload: ByteArray, val snapshotSignature: ByteArray, val snapshotDigest: String)

    companion object {
        const val STATUS_OPEN = "OPEN"
        const val STATUS_COMPLETE = "COMPLETE"
        const val STATUS_EXPIRED = "EXPIRED"
        const val STATUS_CANCELLED = "CANCELLED"
        const val STATUS_QUARANTINED = "QUARANTINED"
        private const val MAX_MESSAGES = 2_000
        private const val MAX_RECIPIENTS = 512
        private const val MAX_TOTAL_RECIPIENTS = 100_000
        private const val MAX_PENDING_READ = 128
        private const val MAX_PROGRESS_READ = 100
        private const val MAX_RETRY_DELAY_MS = 24L * 60 * 60 * 1000
        private const val TERMINAL_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
    }
}
