package com.meshnet.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest

/** Bounded durable outbox and persistent receiver replay cache. */
data class QuarantinedOutboxFrame(
    val frameId: String,
    val frame: ByteArray,
    val messageId: String?,
    val frameKind: String,
    val createdAt: Long,
    val attempts: Int,
    val quarantinedAt: Long,
    val sourceVersion: Int,
    val reason: String
)

data class QuarantinedReplayId(
    val frameId: String,
    val createdAt: Long,
    val quarantinedAt: Long,
    val sourceVersion: Int,
    val reason: String
)

data class PendingGlobalBridgeMessage(
    val messageId: String,
    val groupId: String,
    val targetDeviceId: String?,
    val payloadType: String,
    val payload: ByteArray,
    val createdAt: Long,
    val expiresAt: Long,
    val attempts: Int,
    val lastAttemptAt: Long?
)

class MeshQueueStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, "meshnet-outbox.db", null, 14
) {
    override fun onCreate(db: SQLiteDatabase) {
        createOutbox(db)
        createReceived(db)
        createDirectedTargets(db)
        createQuarantine(db)
        createDeliveryTables(db)
        createRoadmapBlobs(db)
        createV7GroupDeliveryTables(db)
        createGlobalBridgeTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // SQLiteOpenHelper runs onUpgrade inside one transaction. Archive incompatible
        // protocol state before removing it from the live replay/dispatch tables.
        createQuarantine(db)
        if (oldVersion < 2) createReceived(db)
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE outbox ADD COLUMN message_id TEXT")
            db.execSQL("ALTER TABLE outbox ADD COLUMN frame_kind TEXT NOT NULL DEFAULT 'MESSAGE'")
            db.execSQL("CREATE INDEX IF NOT EXISTS outbox_message_id ON outbox(message_id)")
        }
        if (oldVersion < 8) {
            // Protocol v6 changes the authenticated frame identity. Old frames and
            // replay markers must not be dispatched, but their original bytes/evidence
            // are retained atomically for explicit recovery or export.
            quarantineLegacyProtocolState(db, oldVersion)
        }
        if (oldVersion < 9) createDirectedTargets(db)
        if (oldVersion < 11) createDeliveryTables(db)
        if (oldVersion < 12) createRoadmapBlobs(db)
        if (oldVersion < 13) createV7GroupDeliveryTables(db)
        if (oldVersion < 14) createGlobalBridgeTables(db)
    }

    /** Bounded durable queue for opaque global-bridge payloads and bridge replay markers. */
    private fun createGlobalBridgeTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS global_bridge_outbox (
                message_id TEXT PRIMARY KEY NOT NULL,
                group_id TEXT NOT NULL,
                target_device_id TEXT,
                payload_type TEXT NOT NULL CHECK(payload_type IN ('FRAME', 'ROUTE')),
                payload BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                last_attempt_at INTEGER
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS global_bridge_pending ON global_bridge_outbox(group_id, created_at)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS global_bridge_seen (
                group_id TEXT NOT NULL,
                frame_id TEXT NOT NULL,
                seen_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                PRIMARY KEY(group_id, frame_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS global_bridge_seen_expiry ON global_bridge_seen(expires_at)")
    }

    /** v7 stores are deliberately separate from the v6 outbox parser and dispatcher. */
    private fun createV7GroupDeliveryTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS v7_group_outbox (
                message_id TEXT PRIMARY KEY NOT NULL,
                group_id TEXT NOT NULL,
                frame BLOB NOT NULL,
                snapshot_payload BLOB NOT NULL,
                snapshot_signature BLOB NOT NULL,
                snapshot_digest TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                last_attempt_at INTEGER,
                status TEXT NOT NULL DEFAULT 'OPEN',
                completed_at INTEGER,
                CHECK(status IN ('OPEN', 'COMPLETE', 'EXPIRED', 'CANCELLED', 'QUARANTINED'))
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS v7_group_outbox_pending ON v7_group_outbox(status, created_at)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS v7_group_recipients (
                message_id TEXT NOT NULL,
                member_id TEXT NOT NULL,
                expected_public_key TEXT NOT NULL,
                highest_receipt_type TEXT,
                highest_receipt_at INTEGER,
                PRIMARY KEY(message_id, member_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS v7_group_recipients_progress ON v7_group_recipients(message_id, highest_receipt_type)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS v7_group_receipt_events (
                message_id TEXT NOT NULL,
                member_id TEXT NOT NULL,
                receipt_id TEXT NOT NULL,
                canonical_digest TEXT NOT NULL,
                receipt_type TEXT NOT NULL,
                received_at INTEGER NOT NULL,
                PRIMARY KEY(message_id, member_id, receipt_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS v7_group_receipt_events_message ON v7_group_receipt_events(message_id)")
    }

    /** Encrypted roadmap module blobs share the Outbox database transaction boundary. */
    private fun createRoadmapBlobs(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS roadmap_blobs (
                namespace TEXT NOT NULL,
                blob_key TEXT NOT NULL,
                value BLOB NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(namespace, blob_key)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS roadmap_blobs_updated ON roadmap_blobs(namespace, updated_at)")
    }

    /** Read an opaque encrypted roadmap blob. Plaintext never enters this table. */
    @Synchronized
    fun readRoadmapBlob(namespace: String, key: String): ByteArray? {
        if (!validRoadmapBlobKey(namespace, key)) return null
        return readableDatabase.rawQuery(
            "SELECT value FROM roadmap_blobs WHERE namespace = ? AND blob_key = ?",
            arrayOf(namespace, key)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getBlob(0) else null }
    }

    @Synchronized
    fun hasRoadmapBlob(namespace: String, key: String): Boolean {
        if (!validRoadmapBlobKey(namespace, key)) return false
        return readableDatabase.rawQuery(
            "SELECT 1 FROM roadmap_blobs WHERE namespace = ? AND blob_key = ? LIMIT 1",
            arrayOf(namespace, key)
        ).use { it.moveToFirst() }
    }

    /**
     * Store one encrypted blob atomically. Capacity is bounded per group namespace; no old
     * record is silently evicted because it may contain a replay marker or a pending receipt.
     */
    @Synchronized
    fun writeRoadmapBlobAtomically(namespace: String, key: String, value: ByteArray): Boolean {
        if (!validRoadmapBlobKey(namespace, key) || value.isEmpty() || value.size > MAX_ROADMAP_BLOB_BYTES) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = db.rawQuery(
                "SELECT length(value) FROM roadmap_blobs WHERE namespace = ? AND blob_key = ?",
                arrayOf(namespace, key)
            ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
            val countAndBytes = db.rawQuery(
                "SELECT COUNT(*), COALESCE(SUM(length(value)), 0) FROM roadmap_blobs WHERE namespace = ?",
                arrayOf(namespace)
            ).use { if (it.moveToFirst()) it.getInt(0) to it.getLong(1) else 0 to 0L }
            val newCount = countAndBytes.first + if (current == 0L) 1 else 0
            val newBytes = countAndBytes.second - current + value.size
            if (newCount > MAX_ROADMAP_BLOB_ROWS || newBytes > MAX_ROADMAP_BLOB_NAMESPACE_BYTES) return false
            val inserted = db.insertWithOnConflict(
                "roadmap_blobs",
                null,
                ContentValues().apply {
                    put("namespace", namespace)
                    put("blob_key", key)
                    put("value", value)
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            if (inserted == -1L) return false
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun deleteRoadmapBlob(namespace: String, key: String): Boolean {
        if (!validRoadmapBlobKey(namespace, key)) return false
        return writableDatabase.delete(
            "roadmap_blobs", "namespace = ? AND blob_key = ?", arrayOf(namespace, key)
        ) >= 0
    }

    @Synchronized
    fun clearRoadmapNamespace(namespace: String): Boolean {
        if (!namespace.matches(Regex("[a-f0-9]{64}"))) return false
        return writableDatabase.delete("roadmap_blobs", "namespace = ?", arrayOf(namespace)) >= 0
    }

    private fun validRoadmapBlobKey(namespace: String, key: String): Boolean =
        namespace.matches(Regex("[a-f0-9]{64}")) && key.matches(Regex("[A-Za-z0-9_-]{1,96}"))

    private fun createDeliveryTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS delivery_snapshots (
            message_id TEXT PRIMARY KEY NOT NULL,
            group_id TEXT NOT NULL,
            snapshot_digest TEXT NOT NULL,
            encoded TEXT NOT NULL,
            created_at INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS delivery_recipients (
            message_id TEXT NOT NULL,
            member_id TEXT NOT NULL,
            expected_public_key TEXT NOT NULL,
            highest_receipt_type TEXT,
            highest_receipt_at INTEGER,
            PRIMARY KEY(message_id, member_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS delivery_receipt_events (
            message_id TEXT NOT NULL,
            member_id TEXT NOT NULL,
            receipt_id TEXT NOT NULL,
            encoded TEXT NOT NULL,
            received_at INTEGER NOT NULL,
            PRIMARY KEY(message_id, member_id, receipt_id)
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS delivery_receipts_message ON delivery_receipt_events(message_id)")
    }

    private fun createQuarantine(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS outbox_quarantine (
                frame_id TEXT NOT NULL,
                frame BLOB NOT NULL,
                message_id TEXT,
                frame_kind TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL,
                quarantined_at INTEGER NOT NULL,
                source_version INTEGER NOT NULL,
                reason TEXT NOT NULL,
                PRIMARY KEY(frame_id, source_version)
            )""".trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS outbox_quarantine_order ON outbox_quarantine(quarantined_at, created_at)"
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS received_ids_quarantine (
                frame_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                quarantined_at INTEGER NOT NULL,
                source_version INTEGER NOT NULL,
                reason TEXT NOT NULL,
                PRIMARY KEY(frame_id, source_version)
            )""".trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS received_ids_quarantine_order ON received_ids_quarantine(quarantined_at, created_at)"
        )
    }

    private fun quarantineLegacyProtocolState(db: SQLiteDatabase, sourceVersion: Int) {
        val quarantinedAt = System.currentTimeMillis()
        val reason = "Legacy protocol state is incompatible with the authenticated v6 frame envelope; retained and not replayed."
        db.execSQL(
            """INSERT OR IGNORE INTO outbox_quarantine(
                frame_id, frame, message_id, frame_kind, created_at, attempts,
                quarantined_at, source_version, reason
            )
            SELECT frame_id, frame, message_id, frame_kind, created_at, attempts, ?, ?, ?
            FROM outbox""".trimIndent(),
            arrayOf<Any>(quarantinedAt, sourceVersion, reason)
        )
        db.execSQL(
            """INSERT OR IGNORE INTO received_ids_quarantine(
                frame_id, created_at, quarantined_at, source_version, reason
            )
            SELECT frame_id, created_at, ?, ?, ?
            FROM received_ids""".trimIndent(),
            arrayOf<Any>(quarantinedAt, sourceVersion, reason)
        )
        db.delete("outbox", null, null)
        db.delete("received_ids", null, null)
    }

    private fun createOutbox(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS outbox (
                frame_id TEXT PRIMARY KEY NOT NULL,
                frame BLOB NOT NULL,
                message_id TEXT,
                frame_kind TEXT NOT NULL DEFAULT 'MESSAGE',
                created_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS outbox_created_at ON outbox(created_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS outbox_message_id ON outbox(message_id)")
    }

    private fun createDirectedTargets(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS directed_targets (
                message_id TEXT PRIMARY KEY NOT NULL,
                destination TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS directed_targets_created_at ON directed_targets(created_at)")
    }

    private fun createReceived(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS received_ids (
                frame_id TEXT PRIMARY KEY NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS received_created_at ON received_ids(created_at)")
    }

    /**
     * Frames older than the protocol validity window cannot be accepted by a receiver.
     * Preserve their exact bytes and metadata in quarantine before removing them from the
     * dispatch queue, so stale records neither loop forever nor permanently consume capacity.
     */
    private fun quarantineExpiredOutbox(db: SQLiteDatabase, now: Long = System.currentTimeMillis()): Int {
        val cutoff = now - MAX_AGE_MS
        val quarantinedAt = now
        val reason = "Outbound frame exceeded the 30-day protocol validity window; original bytes retained and not replayed."
        db.beginTransaction()
        try {
            db.execSQL(
                """INSERT OR IGNORE INTO outbox_quarantine(
                    frame_id, frame, message_id, frame_kind, created_at, attempts,
                    quarantined_at, source_version, reason
                )
                SELECT frame_id, frame, message_id, frame_kind, created_at, attempts, ?, ?, ?
                FROM outbox WHERE created_at < ?""".trimIndent(),
                arrayOf<Any>(quarantinedAt, MeshFrame.PROTOCOL_VERSION, reason, cutoff)
            )
            val removed = db.delete("outbox", "created_at < ?", arrayOf(cutoff.toString()))
            db.setTransactionSuccessful()
            return removed
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun enqueue(frame: ByteArray): Boolean {
        if (frame.isEmpty() || frame.size > MeshFrame.MAX_FRAME_BYTES) return false
        val now = System.currentTimeMillis()
        val decoded = try { MeshFrame.decode(frame) } catch (_: Exception) { return false }
        val id = digest(frame)
        val db = writableDatabase
        quarantineExpiredOutbox(db, now)
        if (db.rawQuery("SELECT 1 FROM outbox WHERE frame_id = ?", arrayOf(id)).use { it.moveToFirst() }) {
            return true
        }
        if (decoded.kind == MeshFrame.KIND_ACK) {
            val pendingAck = db.rawQuery(
                "SELECT 1 FROM outbox WHERE message_id = ? AND frame_kind = ?",
                arrayOf(decoded.id, MeshFrame.KIND_ACK)
            ).use { it.moveToFirst() }
            if (pendingAck) return true
        }
        val values = ContentValues().apply {
            put("frame_id", id)
            put("frame", frame)
            put("message_id", decoded.id)
            put("frame_kind", decoded.kind)
            put("created_at", now)
            put("attempts", 0)
        }
        db.beginTransaction()
        try {
            val current = db.rawQuery("SELECT COUNT(*) FROM outbox", null).use {
                if (it.moveToFirst()) it.getInt(0) else MAX_ENTRIES
            }
            // Backpressure is safer than evicting an unacknowledged message without notice.
            if (current >= MAX_ENTRIES) return false
            val inserted = db.insertWithOnConflict("outbox", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) {
                return db.rawQuery("SELECT 1 FROM outbox WHERE frame_id = ?", arrayOf(id))
                    .use { it.moveToFirst() }
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Persist a group broadcast, its immutable signed recipient snapshot, and all recipient
     * rows under the same SQLite transaction. A failure at any insert rolls the whole unit
     * back; a retry is accepted only when both the frame and snapshot are byte-for-byte equal.
     */
    @Synchronized
    internal fun enqueueGroupMessage(frame: ByteArray, snapshot: MeshGroupDeliverySnapshot): Boolean {
        if (frame.isEmpty() || frame.size > MeshFrame.MAX_FRAME_BYTES || !snapshot.verify()) return false
        val decoded = try { MeshFrame.decode(frame) } catch (_: Exception) { return false }
        if (decoded.kind != MeshFrame.KIND_MESSAGE || decoded.destination != null ||
            decoded.id != snapshot.messageId || decoded.origin != snapshot.senderId) return false

        val db = writableDatabase
        quarantineExpiredOutbox(db)
        db.beginTransaction()
        try {
            val encodedSnapshot = snapshot.encode()
            val existingFrame = db.rawQuery(
                "SELECT frame FROM outbox WHERE message_id = ? AND frame_kind = ? LIMIT 1",
                arrayOf(snapshot.messageId, MeshFrame.KIND_MESSAGE)
            ).use { if (it.moveToFirst()) it.getBlob(0) else null }
            val existingSnapshot = db.rawQuery(
                "SELECT encoded FROM delivery_snapshots WHERE message_id = ?",
                arrayOf(snapshot.messageId)
            ).use { if (it.moveToFirst()) it.getString(0) else null }

            if (existingFrame != null) {
                require(existingFrame.contentEquals(frame) && existingSnapshot == encodedSnapshot) {
                    "Message ID already belongs to a different frame or immutable recipient snapshot"
                }
                db.setTransactionSuccessful()
                return true
            }
            if (existingSnapshot != null) {
                require(existingSnapshot == encodedSnapshot) {
                    "Message ID already has a different immutable recipient snapshot"
                }
            }

            val outboxCount = db.rawQuery("SELECT COUNT(*) FROM outbox", null).use {
                if (it.moveToFirst()) it.getInt(0) else MAX_ENTRIES
            }
            val snapshotCount = db.rawQuery("SELECT COUNT(*) FROM delivery_snapshots", null).use {
                if (it.moveToFirst()) it.getInt(0) else MAX_DELIVERY_SNAPSHOTS
            }
            val recipientCount = db.rawQuery("SELECT COUNT(*) FROM delivery_recipients", null).use {
                if (it.moveToFirst()) it.getInt(0) else MAX_TOTAL_DELIVERY_RECIPIENTS
            }
            require(outboxCount < MAX_ENTRIES &&
                (existingSnapshot != null || snapshotCount < MAX_DELIVERY_SNAPSHOTS) &&
                recipientCount + (if (existingSnapshot == null) snapshot.recipients.size else 0) <= MAX_TOTAL_DELIVERY_RECIPIENTS) {
                "Outbox or group delivery ledger is full; no data was evicted"
            }

            val now = System.currentTimeMillis()
            db.insertOrThrow("outbox", null, ContentValues().apply {
                put("frame_id", digest(frame))
                put("frame", frame)
                put("message_id", decoded.id)
                put("frame_kind", decoded.kind)
                put("created_at", now)
                put("attempts", 0)
            })
            if (existingSnapshot == null) {
                db.insertOrThrow("delivery_snapshots", null, ContentValues().apply {
                    put("message_id", snapshot.messageId)
                    put("group_id", snapshot.groupId)
                    put("snapshot_digest", snapshot.digest)
                    put("encoded", encodedSnapshot)
                    put("created_at", snapshot.createdAt)
                })
                snapshot.recipients.forEach { recipient ->
                    db.insertOrThrow("delivery_recipients", null, ContentValues().apply {
                        put("message_id", snapshot.messageId)
                        put("member_id", recipient.memberId)
                        put("expected_public_key", recipient.publicKey)
                    })
                }
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Returns preserved legacy frames for explicit recovery/export. These records are
     * deliberately excluded from pending() and are never replayed automatically.
     */
    @Synchronized
    fun quarantinedFrames(limit: Int = MAX_ENTRIES): List<QuarantinedOutboxFrame> {
        if (limit <= 0) return emptyList()
        return writableDatabase.rawQuery(
            """SELECT frame_id, frame, message_id, frame_kind, created_at, attempts,
                      quarantined_at, source_version, reason
               FROM outbox_quarantine
               ORDER BY quarantined_at ASC, created_at ASC
               LIMIT ?""".trimIndent(),
            arrayOf(limit.coerceAtMost(MAX_QUARANTINED_READ_LIMIT).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        QuarantinedOutboxFrame(
                            frameId = cursor.getString(0),
                            frame = cursor.getBlob(1),
                            messageId = cursor.getString(2),
                            frameKind = cursor.getString(3),
                            createdAt = cursor.getLong(4),
                            attempts = cursor.getInt(5),
                            quarantinedAt = cursor.getLong(6),
                            sourceVersion = cursor.getInt(7),
                            reason = cursor.getString(8)
                        )
                    )
                }
            }
        }
    }

    /** Returns archived replay markers for diagnostics and explicit recovery tooling. */
    @Synchronized
    fun quarantinedReplayIds(limit: Int = MAX_RECEIVED_IDS): List<QuarantinedReplayId> {
        if (limit <= 0) return emptyList()
        return writableDatabase.rawQuery(
            """SELECT frame_id, created_at, quarantined_at, source_version, reason
               FROM received_ids_quarantine
               ORDER BY quarantined_at ASC, created_at ASC
               LIMIT ?""".trimIndent(),
            arrayOf(limit.coerceAtMost(MAX_QUARANTINED_READ_LIMIT).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        QuarantinedReplayId(
                            frameId = cursor.getString(0),
                            createdAt = cursor.getLong(1),
                            quarantinedAt = cursor.getLong(2),
                            sourceVersion = cursor.getInt(3),
                            reason = cursor.getString(4)
                        )
                    )
                }
            }
        }
    }

    @Synchronized
    fun canAcceptBatch(count: Int): Boolean {
        if (count < 0 || count > MAX_ENTRIES) return false
        val db = writableDatabase
        quarantineExpiredOutbox(db)
        val current = db.rawQuery("SELECT COUNT(*) FROM outbox", null).use {
            if (it.moveToFirst()) it.getInt(0) else MAX_ENTRIES
        }
        return current + count <= MAX_ENTRIES
    }

    @Synchronized
    fun pending(limit: Int = MAX_ENTRIES): List<ByteArray> {
        val db = writableDatabase
        quarantineExpiredOutbox(db)
        return db.rawQuery(
            "SELECT frame FROM outbox ORDER BY created_at ASC LIMIT ?",
            arrayOf(limit.coerceIn(1, MAX_ENTRIES).toString())
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getBlob(0)) } }
    }

    /**
     * Retires a group message only when every member in its immutable signed snapshot
     * has a persisted DELIVERED or READ receipt. The check and outbox deletion share
     * one SQLite transaction so a partial receipt set can never retire the message.
     * Receipt evidence and the immutable snapshot are retained for audit/recovery.
     */
    @Synchronized
    fun acknowledgeGroupMessageIfComplete(messageId: String): Boolean {
        if (messageId.isBlank()) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            val snapshotExists = db.rawQuery(
                "SELECT 1 FROM delivery_snapshots WHERE message_id = ?",
                arrayOf(messageId)
            ).use { it.moveToFirst() }
            if (!snapshotExists) return false

            val counts = db.rawQuery(
                """SELECT COUNT(*),
                    SUM(CASE WHEN highest_receipt_type IN ('DELIVERED','READ') THEN 1 ELSE 0 END)
                    FROM delivery_recipients WHERE message_id = ?""".trimIndent(),
                arrayOf(messageId)
            ).use { cursor ->
                if (!cursor.moveToFirst()) 0 to 0 else cursor.getInt(0) to cursor.getInt(1)
            }
            val (total, completed) = counts
            if (total <= 0 || completed != total) return false

            val removed = db.delete(
                "outbox", "message_id = ? AND frame_kind = ?",
                arrayOf(messageId, MeshFrame.KIND_MESSAGE)
            )
            if (removed <= 0) return false
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Persist an encrypted radio frame or signed route advertisement for global delivery.
     * Payloads are already ciphertext (FRAME) or signed public control data (ROUTE); this
     * queue is bounded and expires independently of the local radio outbox.
     */
    @Synchronized
    fun enqueueGlobalBridgeMessage(
        messageId: String,
        groupId: String,
        targetDeviceId: String?,
        payloadType: String,
        payload: ByteArray,
        expiresAt: Long,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!messageId.matches(Regex("[A-Za-z0-9_-]{8,96}")) ||
            !groupId.matches(Regex("[a-f0-9]{64}")) ||
            (targetDeviceId != null && !targetDeviceId.matches(Regex("[A-Za-z0-9_-]{1,32}"))) ||
            payloadType !in setOf("FRAME", "ROUTE") || payload.isEmpty() || payload.size > 16 * 1024 ||
            expiresAt <= now || expiresAt > now + 7L * 24L * 60L * 60L * 1000L) return false
        val db = writableDatabase
        db.delete("global_bridge_outbox", "expires_at <= ?", arrayOf(now.toString()))
        val existing = db.rawQuery(
            "SELECT group_id,target_device_id,payload_type FROM global_bridge_outbox WHERE message_id = ?",
            arrayOf(messageId)
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else listOf(
                cursor.getString(0), if (cursor.isNull(1)) null else cursor.getString(1), cursor.getString(2)
            )
        }
        if (existing != null) {
            val prior = existing
            // First-writer-wins for a stable bridge message ID. A relay may re-encode the
            // same authenticated frame with fresh envelope metadata; never replace the first
            // durable copy or let a conflicting ID overwrite it.
            return prior[0] == groupId && prior[1] == targetDeviceId && prior[2] == payloadType
        }
        val usage = db.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(length(payload)),0) FROM global_bridge_outbox WHERE group_id = ?",
            arrayOf(groupId)
        ).use { if (it.moveToFirst()) it.getInt(0) to it.getLong(1) else 0 to 0L }
        if (usage.first >= MAX_GLOBAL_BRIDGE_ROWS || usage.second + payload.size > MAX_GLOBAL_BRIDGE_BYTES) return false
        val inserted = db.insert("global_bridge_outbox", null, ContentValues().apply {
            put("message_id", messageId)
            put("group_id", groupId)
            if (targetDeviceId == null) putNull("target_device_id") else put("target_device_id", targetDeviceId)
            put("payload_type", payloadType)
            put("payload", payload)
            put("created_at", now)
            put("expires_at", expiresAt)
            put("attempts", 0)
        })
        return inserted != -1L
    }

    @Synchronized
    fun pendingGlobalBridgeMessages(groupId: String, limit: Int = 32, now: Long = System.currentTimeMillis()): List<PendingGlobalBridgeMessage> {
        if (!groupId.matches(Regex("[a-f0-9]{64}"))) return emptyList()
        val db = writableDatabase
        db.delete("global_bridge_outbox", "expires_at <= ?", arrayOf(now.toString()))
        return db.rawQuery(
            "SELECT message_id,group_id,target_device_id,payload_type,payload,created_at,expires_at,attempts,last_attempt_at FROM global_bridge_outbox WHERE group_id = ? ORDER BY created_at ASC LIMIT ?",
            arrayOf(groupId, limit.coerceIn(1, MAX_GLOBAL_BRIDGE_ROWS).toString())
        ).use { cursor -> buildList {
            while (cursor.moveToNext()) add(PendingGlobalBridgeMessage(
                messageId = cursor.getString(0), groupId = cursor.getString(1),
                targetDeviceId = if (cursor.isNull(2)) null else cursor.getString(2),
                payloadType = cursor.getString(3), payload = cursor.getBlob(4),
                createdAt = cursor.getLong(5), expiresAt = cursor.getLong(6), attempts = cursor.getInt(7),
                lastAttemptAt = if (cursor.isNull(8)) null else cursor.getLong(8)
            ))
        } }
    }

    @Synchronized
    fun noteGlobalBridgeAttempt(messageId: String): Boolean {
        if (!messageId.matches(Regex("[A-Za-z0-9_-]{8,96}"))) return false
        return writableDatabase.update(
            "global_bridge_outbox",
            ContentValues().apply { put("last_attempt_at", System.currentTimeMillis()) },
            "message_id = ?",
            arrayOf(messageId)
        ).let { changed ->
            if (changed > 0) {
                writableDatabase.execSQL(
                    "UPDATE global_bridge_outbox SET attempts = CASE WHEN attempts < 2147483647 THEN attempts + 1 ELSE attempts END WHERE message_id = ?",
                    arrayOf(messageId)
                )
                true
            } else false
        }
    }

    @Synchronized
    fun completeGlobalBridgeMessage(messageId: String): Boolean {
        if (!messageId.matches(Regex("[A-Za-z0-9_-]{8,96}"))) return false
        return writableDatabase.delete("global_bridge_outbox", "message_id = ?", arrayOf(messageId)) > 0
    }

    @Synchronized
    fun globalBridgePendingCount(groupId: String, now: Long = System.currentTimeMillis()): Int {
        if (!groupId.matches(Regex("[a-f0-9]{64}"))) return 0
        val db = writableDatabase
        db.delete("global_bridge_outbox", "expires_at <= ?", arrayOf(now.toString()))
        return db.rawQuery("SELECT COUNT(*) FROM global_bridge_outbox WHERE group_id = ?", arrayOf(groupId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /** Durable per-group deduplication prevents a bridged frame from cycling back to the cloud. */
    @Synchronized
    fun hasGlobalBridgeSeen(groupId: String, frameId: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!groupId.matches(Regex("[a-f0-9]{64}")) || !frameId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return false
        val db = writableDatabase
        db.delete("global_bridge_seen", "expires_at <= ?", arrayOf(now.toString()))
        return db.rawQuery(
            "SELECT 1 FROM global_bridge_seen WHERE group_id = ? AND frame_id = ? LIMIT 1",
            arrayOf(groupId, frameId)
        ).use { it.moveToFirst() }
    }

    @Synchronized
    fun markGlobalBridgeSeen(
        groupId: String,
        frameId: String,
        now: Long = System.currentTimeMillis(),
        expiresAt: Long = now + MAX_AGE_MS
    ): Boolean {
        if (!groupId.matches(Regex("[a-f0-9]{64}")) || !frameId.matches(Regex("[A-Za-z0-9_-]{1,64}")) ||
            expiresAt <= now || expiresAt > now + MAX_AGE_MS) return false
        val db = writableDatabase
        db.delete("global_bridge_seen", "expires_at <= ?", arrayOf(now.toString()))
        val inserted = db.insertWithOnConflict("global_bridge_seen", null, ContentValues().apply {
            put("group_id", groupId); put("frame_id", frameId); put("seen_at", now); put("expires_at", expiresAt)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        db.execSQL(
            "DELETE FROM global_bridge_seen WHERE rowid IN (SELECT rowid FROM global_bridge_seen ORDER BY seen_at DESC LIMIT -1 OFFSET ?)",
            arrayOf(MAX_GLOBAL_BRIDGE_SEEN)
        )
        return inserted != -1L
    }

    /**
     * Removes a locally originated *directed* message only after its authenticated
     * destination ACK origin is matched again at the storage boundary. Broadcasts are rejected here even if a stale or
     * inconsistent directed-target row exists; this is a storage-level second gate
     * behind [receiptMatches], not merely a caller convention.
     *
     * A target-only row may still be retired when the message row was already removed
     * by an earlier successful operation (legacy recovery behavior).
     */
    @Synchronized
    fun acknowledge(messageId: String, receiptOrigin: String): Int {
        if (messageId.isBlank() || !receiptOrigin.matches(Regex("[A-Za-z0-9_-]{1,32}"))) return 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            val hasGroupSnapshot = db.rawQuery(
                "SELECT 1 FROM delivery_snapshots WHERE message_id = ? LIMIT 1",
                arrayOf(messageId)
            ).use { it.moveToFirst() }
            if (hasGroupSnapshot) return 0

            val queuedFrame = db.rawQuery(
                "SELECT frame FROM outbox WHERE message_id = ? AND frame_kind = ? LIMIT 1",
                arrayOf(messageId, MeshFrame.KIND_MESSAGE)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getBlob(0) else null }
            val recordedDestination = db.rawQuery(
                "SELECT destination FROM directed_targets WHERE message_id = ? LIMIT 1",
                arrayOf(messageId)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (queuedFrame != null) {
                val decoded = runCatching { MeshFrame.decode(queuedFrame) }.getOrNull() ?: return 0
                // A generic v6 ACK must never retire a broadcast. In particular, do not
                // let a stale or conflicting directed_targets row turn a broadcast into
                // a directed send or change the destination of a queued unicast.
                if (decoded.id != messageId || decoded.kind != MeshFrame.KIND_MESSAGE ||
                    decoded.destination == null || decoded.destination != receiptOrigin ||
                    (recordedDestination != null && recordedDestination != decoded.destination)) return 0
            } else if (recordedDestination != receiptOrigin) {
                // Direct transports may not persist the frame in Outbox. In that case,
                // the durable intent marker must still exactly match the authenticated ACK origin.
                return 0
            }

            val removed = if (queuedFrame != null) db.delete(
                "outbox", "message_id = ? AND frame_kind = ?",
                arrayOf(messageId, MeshFrame.KIND_MESSAGE)
            ) else 0
            val targetRemoved = db.delete("directed_targets", "message_id = ?", arrayOf(messageId))
            db.setTransactionSuccessful()
            return maxOf(removed, targetRemoved)
        } finally {
            db.endTransaction()
        }
    }


    @Synchronized
    fun recordDestination(messageId: String, destination: String) {
        if (messageId.isBlank() || !destination.matches(Regex("[A-Za-z0-9_-]{1,32}"))) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("directed_targets", "created_at < ?", arrayOf((now - MAX_AGE_MS).toString()))
            val hasGroupSnapshot = db.rawQuery(
                "SELECT 1 FROM delivery_snapshots WHERE message_id = ? LIMIT 1",
                arrayOf(messageId)
            ).use { it.moveToFirst() }
            if (hasGroupSnapshot) return

            val existingFrame = db.rawQuery(
                "SELECT frame FROM outbox WHERE message_id = ? AND frame_kind = ? LIMIT 1",
                arrayOf(messageId, MeshFrame.KIND_MESSAGE)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getBlob(0) else null }
            if (existingFrame != null) {
                val decoded = runCatching { MeshFrame.decode(existingFrame) }.getOrNull() ?: return
                if (decoded.id != messageId || decoded.kind != MeshFrame.KIND_MESSAGE ||
                    decoded.destination != destination) return
            }

            val existingDestination = db.rawQuery(
                "SELECT destination FROM directed_targets WHERE message_id = ? LIMIT 1",
                arrayOf(messageId)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (existingDestination != null && existingDestination != destination) return

            val values = ContentValues().apply {
                put("message_id", messageId)
                put("destination", destination)
                put("created_at", now)
            }
            db.insertWithOnConflict("directed_targets", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                "DELETE FROM directed_targets WHERE message_id IN (SELECT message_id FROM directed_targets ORDER BY created_at ASC LIMIT MAX(0, (SELECT COUNT(*) FROM directed_targets) - ?))",
                arrayOf(MAX_ENTRIES)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun forgetDestination(messageId: String): Int =
        writableDatabase.delete("directed_targets", "message_id = ?", arrayOf(messageId))

    /**
     * A directed message can only be retired by its intended destination.
     *
     * Group broadcasts fail closed until a cryptographically authenticated, durable
     * membership roster and per-member receipt ledger exist. A shared group key proves
     * group-key possession, not that every intended member received the message.
     */
    @Synchronized
    fun receiptMatches(messageId: String, receiptOrigin: String): Boolean {
        if (messageId.isBlank() || receiptOrigin.isBlank()) return false
        val db = writableDatabase
        quarantineExpiredOutbox(db)
        db.delete("directed_targets", "created_at < ?", arrayOf((System.currentTimeMillis() - MAX_AGE_MS).toString()))
        val hasGroupSnapshot = db.rawQuery(
            "SELECT 1 FROM delivery_snapshots WHERE message_id = ? LIMIT 1",
            arrayOf(messageId)
        ).use { it.moveToFirst() }
        if (hasGroupSnapshot) return false

        val recordedDestination = db.rawQuery(
            "SELECT destination FROM directed_targets WHERE message_id = ? LIMIT 1",
            arrayOf(messageId)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

        val encoded = db.rawQuery(
            "SELECT frame FROM outbox WHERE message_id = ? AND frame_kind = ? LIMIT 1",
            arrayOf(messageId, MeshFrame.KIND_MESSAGE)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getBlob(0) else null }
        if (encoded != null) {
            val frame = runCatching { MeshFrame.decode(encoded) }.getOrNull() ?: return false
            // The durable frame is authoritative while it exists. A stale target marker
            // must not make a broadcast eligible for a directed ACK.
            if (frame.id != messageId || frame.kind != MeshFrame.KIND_MESSAGE) return false
            val destination = frame.destination ?: return false
            if (recordedDestination != null && recordedDestination != destination) return false
            return destination == receiptOrigin
        }
        // Destination-only entries are retained for crash recovery after the outbox row
        // has already been retired. They are never sufficient while a contradictory
        // broadcast frame remains queued.
        return recordedDestination != null && recordedDestination == receiptOrigin
    }

    /**
     * ACKs have no ACK-of-ACK protocol. Retire an ACK after at least one connected peer's
     * BLE queue accepts it; a later duplicate message can regenerate the same logical receipt.
     * MESSAGE frames remain durable until an authenticated group receipt arrives.
     */
    @Synchronized
    fun retireAcknowledgement(frame: ByteArray): Boolean {
        val decoded = try { MeshFrame.decode(frame) } catch (_: Exception) { return false }
        if (decoded.kind != MeshFrame.KIND_ACK) return false
        // All receivers derive the same logical ACK ID; a retry may have a different nonce
        // or route, so retire every queued representation of that logical receipt.
        return writableDatabase.delete(
            "outbox", "message_id = ? AND frame_kind = ?",
            arrayOf(decoded.id, MeshFrame.KIND_ACK)
        ) > 0
    }

    @Synchronized
    fun containsFrame(frame: ByteArray): Boolean {
        return writableDatabase.rawQuery(
            "SELECT 1 FROM outbox WHERE frame_id = ?", arrayOf(digest(frame))
        ).use { it.moveToFirst() }
    }

    @Synchronized
    fun noteReplay(frame: ByteArray) {
        writableDatabase.execSQL(
            "UPDATE outbox SET attempts = attempts + 1 WHERE frame_id = ?",
            arrayOf(digest(frame))
        )
    }

    @Synchronized
    fun hasReceived(frameId: String): Boolean {
        val db = writableDatabase
        db.delete("received_ids", "created_at < ?", arrayOf(
            (System.currentTimeMillis() - MAX_AGE_MS).toString()
        ))
        return db.rawQuery(
            "SELECT 1 FROM received_ids WHERE frame_id = ?", arrayOf(frameId)
        ).use { it.moveToFirst() }
    }

    /** Returns true if this authenticated ID was already persisted. */
    @Synchronized
    fun markReceived(frameId: String, createdAt: Long): Boolean {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.delete("received_ids", "created_at < ?", arrayOf((now - MAX_AGE_MS).toString()))
        val values = ContentValues().apply {
            put("frame_id", frameId)
            put("created_at", createdAt)
        }
        val inserted = db.insertWithOnConflict(
            "received_ids", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
        db.execSQL(
            "DELETE FROM received_ids WHERE frame_id IN (SELECT frame_id FROM received_ids ORDER BY created_at DESC LIMIT -1 OFFSET ?)",
            arrayOf(MAX_RECEIVED_IDS)
        )
        return inserted == -1L
    }

    /** Prevents frames encrypted for a previous group key from being replayed after key rotation. */
    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Forgetting the group credentials must also remove delivery evidence bound
            // to the previous group key. Delete child rows first; the schema intentionally
            // does not rely on SQLite foreign-key cascade behavior.
            db.delete("delivery_receipt_events", null, null)
            db.delete("delivery_recipients", null, null)
            db.delete("delivery_snapshots", null, null)
            db.delete("outbox", null, null)
            db.delete("received_ids", null, null)
            db.delete("directed_targets", null, null)
            db.delete("outbox_quarantine", null, null)
            db.delete("received_ids_quarantine", null, null)
            db.delete("roadmap_blobs", null, null)
            db.delete("v7_group_receipt_events", null, null)
            db.delete("v7_group_recipients", null, null)
            db.delete("v7_group_outbox", null, null)
            db.delete("global_bridge_outbox", null, null)
            db.delete("global_bridge_seen", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    companion object {
        /**
         * Read legacy outbox state without opening it through SQLiteOpenHelper: its default
         * corruption handler may delete a damaged database. An unreadable existing file is
         * retained and treated as identity evidence so a lost device key cannot be replaced.
         */
        @JvmStatic
        internal fun hasPersistedIdentityEvidence(context: Context): Boolean {
            val file = context.getDatabasePath("meshnet-outbox.db")
            if (!file.exists() || file.length() == 0L) return false
            val database = try {
                SQLiteDatabase.openDatabase(
                    file.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                    android.database.DatabaseErrorHandler { /* Preserve damaged evidence for recovery. */ }
                )
            } catch (_: Exception) {
                return true
            }
            return try {
                val identityBoundTables = listOf(
                    "outbox",
                    "received_ids",
                    "directed_targets",
                    "outbox_quarantine",
                    "received_ids_quarantine",
                    "delivery_snapshots",
                    "delivery_recipients",
                    "delivery_receipt_events",
                    "v7_group_outbox",
                    "v7_group_recipients",
                    "v7_group_receipt_events",
                    "global_bridge_outbox",
                    "global_bridge_seen",
                    "roadmap_blobs"
                )
                identityBoundTables.any { table ->
                    val exists = database.rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
                        arrayOf(table)
                    ).use { it.moveToFirst() }
                    exists && database.rawQuery(
                        "SELECT 1 FROM $table LIMIT 1", null
                    ).use { it.moveToFirst() }
                }
            } catch (_: Exception) {
                true
            } finally {
                database.close()
            }
        }

        private const val MAX_ENTRIES = 6000
        private const val MAX_DELIVERY_SNAPSHOTS = 6000
        private const val MAX_TOTAL_DELIVERY_RECIPIENTS = 250000
        private const val MAX_RECEIVED_IDS = 8192
        private const val MAX_QUARANTINED_READ_LIMIT = 50_000
        private const val MAX_ROADMAP_BLOB_BYTES = 4 * 1024 * 1024
        private const val MAX_ROADMAP_BLOB_ROWS = 128
        private const val MAX_ROADMAP_BLOB_NAMESPACE_BYTES = 16L * 1024L * 1024L
        private const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L
        private const val MAX_GLOBAL_BRIDGE_ROWS = 256
        private const val MAX_GLOBAL_BRIDGE_SEEN = 8192
        private const val MAX_GLOBAL_BRIDGE_BYTES = 2L * 1024L * 1024L
    }
}
