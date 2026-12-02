package com.meshnet.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

private const val MEMBERSHIP_MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L

/**
 * Self-authenticating membership event. A signature proves control of one device key only;
 * it does not prove that the signer is authorized by a group owner or that this roster is global.
 */
internal data class MeshMembershipEvent(
    val groupId: String,
    val eventId: String,
    val memberId: String,
    val publicKey: String,
    val counter: Long,
    val type: String,
    val createdAt: Long,
    val signature: String
) {
    fun canonicalPayload(): ByteArray =
        listOf(
            "meshnet-membership-event-v1", groupId, eventId, memberId,
            publicKey, counter.toString(), type, createdAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)

    fun verify(): Boolean {
        if (!groupId.matches(Regex("[a-f0-9]{64}"))) return false
        if (!eventId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) return false
        if (!memberId.matches(Regex("[A-Za-z0-9_-]{20,32}"))) return false
        if (!publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}"))) return false
        if (counter <= 0L || createdAt <= 0L) return false
        if (createdAt > System.currentTimeMillis() + MEMBERSHIP_MAX_CLOCK_SKEW_MS) return false
        if (type != JOIN && type != LEAVE) return false
        return MeshDeviceIdentity.verifyDetached(
            publicKey, memberId, SIGNATURE_DOMAIN, canonicalPayload(), signature
        )
    }

    fun encode(): String = JSONObject()
        .put("groupId", groupId)
        .put("eventId", eventId)
        .put("memberId", memberId)
        .put("publicKey", publicKey)
        .put("counter", counter)
        .put("type", type)
        .put("createdAt", createdAt)
        .put("signature", signature)
        .toString()

    val digest: String
        get() = MessageDigest.getInstance("SHA-256")
            .digest(encode().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        const val JOIN = "JOIN"
        const val LEAVE = "LEAVE"
        private const val SIGNATURE_DOMAIN = "meshnet.group.membership.v1"

        fun create(
            identity: MeshDeviceIdentity,
            groupId: String,
            counter: Long,
            type: String,
            createdAt: Long = System.currentTimeMillis(),
            eventId: String = UUID.randomUUID().toString()
        ): MeshMembershipEvent {
            require(groupId.matches(Regex("[a-f0-9]{64}"))) { "Invalid group ID" }
            require(counter > 0L && createdAt > 0L) { "Invalid membership event counter or timestamp" }
            require(type == JOIN || type == LEAVE) { "Invalid membership event type" }
            require(eventId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid membership event ID" }
            val unsigned = MeshMembershipEvent(
                groupId, eventId, identity.nodeId, identity.publicKey,
                counter, type, createdAt, ""
            )
            return unsigned.copy(
                signature = identity.signDetached(SIGNATURE_DOMAIN, unsigned.canonicalPayload())
            )
        }

        fun decode(encoded: String): MeshMembershipEvent {
            require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_EVENT_BYTES) {
                "Membership event exceeds size limit"
            }
            val json = JSONObject(encoded)
            return MeshMembershipEvent(
                groupId = json.getString("groupId"),
                eventId = json.getString("eventId"),
                memberId = json.getString("memberId"),
                publicKey = json.getString("publicKey"),
                counter = json.getLong("counter"),
                type = json.getString("type"),
                createdAt = json.getLong("createdAt"),
                signature = json.getString("signature")
            )
        }

        private const val MAX_EVENT_BYTES = 4096
    }
}

internal data class MeshMembershipSyncRecord(
    val cursor: Long,
    val event: MeshMembershipEvent
)

internal data class MeshMembershipSyncPage(
    val events: List<MeshMembershipSyncRecord>,
    val nextCursor: Long,
    val hasMore: Boolean
)

internal data class MeshMembershipState(
    val memberId: String,
    val publicKey: String,
    val status: String,
    val lastCounter: Long
)

/**
 * Durable append-only local replica of signed JOIN/LEAVE events.
 *
 * The log is mergeable across offline partitions, but a local replica is not a globally
 * authoritative roster. Counter gaps and equivocation are exposed rather than guessed away.
 */
internal class MeshGroupMembershipStore(
    context: Context,
    databaseName: String = DATABASE_NAME
) : SQLiteOpenHelper(
    context.applicationContext, databaseName, null, DATABASE_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE membership_events (
                group_id TEXT NOT NULL,
                event_id TEXT NOT NULL,
                member_id TEXT NOT NULL,
                public_key TEXT NOT NULL,
                counter INTEGER NOT NULL,
                event_type TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                signature TEXT NOT NULL,
                encoded TEXT NOT NULL,
                PRIMARY KEY(group_id, event_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX membership_member_order ON membership_events(group_id, member_id, counter)")
        createSyncTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 had only the membership log. Version 2 introduced cursors keyed by
        // peer/store but accidentally omitted groupId. A cursor cannot safely be assigned
        // to one group after the fact, so quarantine those rows and restart anti-entropy.
        if (oldVersion < 2) createLegacySyncTables(db)
        if (oldVersion < 3) migrateUnscopedSyncCursors(db)
    }

    private fun createMetadataTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS membership_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
    }

    private fun ensureStoreId(db: SQLiteDatabase) {
        val existing = db.rawQuery("SELECT value FROM membership_meta WHERE key = 'store_id'", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (existing == null) {
            db.insertOrThrow("membership_meta", null, ContentValues().apply {
                put("key", "store_id")
                put("value", newStoreId())
            })
        }
    }

    private fun newStoreId(): String = UUID.randomUUID().toString().replace("-", "").take(24)

    private fun createLegacySyncTables(db: SQLiteDatabase) {
        createMetadataTable(db)
        db.execSQL("CREATE TABLE IF NOT EXISTS membership_sync_cursors (peer_id TEXT PRIMARY KEY NOT NULL, remote_store_id TEXT NOT NULL, cursor INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        ensureStoreId(db)
    }

    private fun createSyncTables(db: SQLiteDatabase) {
        createMetadataTable(db)
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS membership_sync_cursors (
                group_id TEXT NOT NULL,
                peer_id TEXT NOT NULL,
                remote_store_id TEXT NOT NULL,
                cursor INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(group_id, peer_id, remote_store_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS membership_sync_cursor_peer ON membership_sync_cursors(peer_id, remote_store_id)")
        createCursorQuarantineTable(db)
        ensureStoreId(db)
    }

    private fun createCursorQuarantineTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS membership_sync_cursors_quarantine (
                peer_id TEXT NOT NULL,
                remote_store_id TEXT NOT NULL,
                cursor INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                quarantined_at INTEGER NOT NULL,
                reason TEXT NOT NULL,
                PRIMARY KEY(peer_id, remote_store_id)
            )""".trimIndent()
        )
    }

    private fun migrateUnscopedSyncCursors(db: SQLiteDatabase) {
        createMetadataTable(db)
        createCursorQuarantineTable(db)
        val hasLegacyTable = db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'membership_sync_cursors'", null
        ).use { it.moveToFirst() }
        if (hasLegacyTable) {
            db.execSQL(
                """INSERT OR REPLACE INTO membership_sync_cursors_quarantine(
                    peer_id, remote_store_id, cursor, updated_at, quarantined_at, reason
                ) SELECT peer_id, remote_store_id, cursor, updated_at, ?, ? FROM membership_sync_cursors""".trimIndent(),
                arrayOf<Any?>(System.currentTimeMillis(), "Legacy cursor had no group scope; replay from cursor zero is required.")
            )
            db.execSQL("DROP TABLE membership_sync_cursors")
        }
        createSyncTables(db)
    }

    @Synchronized
    fun storeId(): String = readableDatabase.rawQuery(
        "SELECT value FROM membership_meta WHERE key = 'store_id'", null
    ).use { cursor ->
        require(cursor.moveToFirst()) { "Membership store identity is missing" }
        cursor.getString(0)
    }

    /** Cursor is a rowid in the remote append-only event log, scoped by group and store identity. */
    @Synchronized
    fun syncCursor(groupId: String, peerId: String, remoteStoreId: String): Long {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        require(peerId.matches(Regex("[A-Za-z0-9_-]{20,32}")))
        require(remoteStoreId.matches(Regex("[a-f0-9]{24}")))
        return readableDatabase.rawQuery(
            "SELECT cursor FROM membership_sync_cursors WHERE group_id = ? AND peer_id = ? AND remote_store_id = ?",
            arrayOf(groupId, peerId, remoteStoreId)
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    /** Advances a peer cursor only after every event in that group's page is durably appended. */
    @Synchronized
    fun advanceSyncCursor(groupId: String, peerId: String, remoteStoreId: String, cursor: Long) {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        require(peerId.matches(Regex("[A-Za-z0-9_-]{20,32}")))
        require(remoteStoreId.matches(Regex("[a-f0-9]{24}")) && cursor >= 0L)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val previous = db.rawQuery(
                "SELECT cursor FROM membership_sync_cursors WHERE group_id = ? AND peer_id = ? AND remote_store_id = ?",
                arrayOf(groupId, peerId, remoteStoreId)
            ).use { if (it.moveToFirst()) it.getLong(0) else -1L }
            if (cursor > previous) {
                db.insertWithOnConflict("membership_sync_cursors", null, ContentValues().apply {
                    put("group_id", groupId)
                    put("peer_id", peerId)
                    put("remote_store_id", remoteStoreId)
                    put("cursor", cursor)
                    put("updated_at", System.currentTimeMillis())
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /**
     * Remove one group's local membership and sync state without touching other groups.
     * Unscoped legacy cursor quarantine is discarded because it cannot be attributed safely.
     */
    @Synchronized
    fun clearGroup(groupId: String): Int {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        val db = writableDatabase
        db.beginTransaction()
        try {
            val removed = db.delete("membership_events", "group_id = ?", arrayOf(groupId))
            val removedCursors = db.delete("membership_sync_cursors", "group_id = ?", arrayOf(groupId))
            // These v2 cursors have no group_id and are never active after the schema upgrade.
            db.delete("membership_sync_cursors_quarantine", null, null)
            if (removed > 0 || removedCursors > 0) {
                // Row IDs may be reused after deleting a group's last event. Rotate the
                // store identity so remote peers cannot continue from an obsolete cursor.
                db.update(
                    "membership_meta",
                    ContentValues().apply { put("value", newStoreId()) },
                    "key = 'store_id'",
                    null
                )
            }
            db.setTransactionSuccessful()
            return removed
        } finally { db.endTransaction() }
    }

    /** Forget all group membership history and rotate store identity so peers restart safely. */
    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("membership_events", null, null)
            db.delete("membership_sync_cursors", null, null)
            db.delete("membership_sync_cursors_quarantine", null, null)
            db.update(
                "membership_meta",
                ContentValues().apply { put("value", newStoreId()) },
                "key = 'store_id'",
                null
            )
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun insertEventInTransaction(db: SQLiteDatabase, event: MeshMembershipEvent): Boolean {
        require(event.verify()) { "Invalid membership event signature or identity binding" }
        val encoded = event.encode()
        val existing = db.rawQuery(
            "SELECT encoded FROM membership_events WHERE group_id = ? AND event_id = ?",
            arrayOf(event.groupId, event.eventId)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        if (existing != null) {
            require(existing == encoded) { "Membership event ID equivocation detected" }
            return false
        }
        val count = db.rawQuery(
            "SELECT COUNT(*) FROM membership_events WHERE group_id = ?",
            arrayOf(event.groupId)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else MAX_EVENTS_PER_GROUP }
        val totalCount = db.rawQuery("SELECT COUNT(*) FROM membership_events", null).use {
            if (it.moveToFirst()) it.getInt(0) else MAX_TOTAL_EVENTS
        }
        require(count < MAX_EVENTS_PER_GROUP && totalCount < MAX_TOTAL_EVENTS) {
            "Membership log is full; export or reconcile before accepting more events"
        }
        db.insertOrThrow(
            "membership_events", null,
            ContentValues().apply {
                put("group_id", event.groupId)
                put("event_id", event.eventId)
                put("member_id", event.memberId)
                put("public_key", event.publicKey)
                put("counter", event.counter)
                put("event_type", event.type)
                put("created_at", event.createdAt)
                put("signature", event.signature)
                put("encoded", encoded)
            }
        )
        return true
    }

    /** Returns true for a new event and false for an exact idempotent retry. */
    @Synchronized
    fun append(event: MeshMembershipEvent): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = insertEventInTransaction(db, event)
            db.setTransactionSuccessful()
            return inserted
        } finally {
            db.endTransaction()
        }
    }

    /** Merge is intentionally per-event and idempotent; invalid entries fail closed. */
    @Synchronized
    fun merge(events: List<MeshMembershipEvent>): Int {
        require(events.size <= MAX_MERGE_BATCH) { "Membership merge batch is too large" }
        var inserted = 0
        events.forEach { if (append(it)) inserted++ }
        return inserted
    }

    @Synchronized
    fun events(groupId: String): List<MeshMembershipEvent> {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        return readableDatabase.rawQuery(
            "SELECT encoded FROM membership_events WHERE group_id = ? ORDER BY member_id, counter, event_id",
            arrayOf(groupId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val event = MeshMembershipEvent.decode(cursor.getString(0))
                    require(event.verify()) { "Stored membership event failed signature verification" }
                    add(event)
                }
            }
        }
    }

    /** Snapshot every verified membership event before a multi-store group transition. */
    @Synchronized
    fun allEvents(): List<MeshMembershipEvent> =
        readableDatabase.rawQuery(
            "SELECT encoded FROM membership_events ORDER BY group_id, member_id, counter, event_id",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val event = MeshMembershipEvent.decode(cursor.getString(0))
                    require(event.verify()) { "Stored membership event failed signature verification" }
                    add(event)
                }
            }
        }

    /**
     * Creates a portable, passphrase-encrypted snapshot of one group's signed JOIN/LEAVE history.
     * Device keys, group credentials, message data, sync cursors and authorization are excluded.
     */
    @Synchronized
    fun exportGroupBackup(groupId: String, passphrase: CharArray): ByteArray =
        MeshGroupMembershipBackupCodec.export(groupId, events(groupId), passphrase)

    /**
     * Restores only verified history for the currently selected group. All inserts share one
     * SQLite transaction; a conflict, capacity error or process-level failure leaves no partial
     * restore. Repeating the same import is safe and inserts zero additional rows.
     */
    @Synchronized
    fun restoreGroupBackup(groupId: String, encryptedBundle: ByteArray, passphrase: CharArray): Int {
        require(groupId.matches(Regex("[a-f0-9]{64}"))) { "Invalid current group ID" }
        val imported = MeshGroupMembershipBackupCodec.import(groupId, encryptedBundle, passphrase)
        val current = events(groupId).associateBy { it.eventId }
        imported.forEach { event ->
            val existing = current[event.eventId]
            require(existing == null || existing.encode() == event.encode()) {
                "Membership backup conflicts with an existing event ID"
            }
        }
        val additions = imported.count { it.eventId !in current }
        require(current.size + additions <= MAX_EVENTS_PER_GROUP) {
            "Restored membership history exceeds this group's event limit"
        }
        val totalCount = allEvents().size
        require(totalCount + additions <= MAX_TOTAL_EVENTS) {
            "Restored membership history exceeds the local event limit"
        }
        if (additions == 0) return 0

        val db = writableDatabase
        db.beginTransaction()
        try {
            var inserted = 0
            imported.forEach { event ->
                if (insertEventInTransaction(db, event)) inserted++
            }
            db.setTransactionSuccessful()
            return inserted
        } finally {
            db.endTransaction()
        }
    }

    /** Stable keyset page over the append-only SQLite rowid sequence. */
    @Synchronized
    fun eventsForSync(groupId: String, afterCursor: Long = 0L, limit: Int = MAX_SYNC_PAGE): MeshMembershipSyncPage {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        require(afterCursor >= 0L && limit in 1..MAX_SYNC_PAGE)
        val rows = readableDatabase.rawQuery(
            "SELECT rowid, encoded FROM membership_events WHERE group_id = ? AND rowid > ? ORDER BY rowid ASC LIMIT ?",
            arrayOf(groupId, afterCursor.toString(), (limit + 1).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val event = MeshMembershipEvent.decode(cursor.getString(1))
                    require(event.verify()) { "Stored membership event failed signature verification" }
                    add(cursor.getLong(0) to event)
                }
            }
        }
        val hasMore = rows.size > limit
        val selected = rows.take(limit)
        return MeshMembershipSyncPage(
            events = selected.map { MeshMembershipSyncRecord(it.first, it.second) },
            nextCursor = selected.lastOrNull()?.first ?: afterCursor,
            hasMore = hasMore
        )
    }

    @Synchronized
    fun eventCount(groupId: String): Int {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        return readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM membership_events WHERE group_id = ?",
            arrayOf(groupId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /**
     * Computes only the locally observed state. Gaps and same-counter conflicts are not
     * resolved by timestamp; they remain INCOMPLETE or CONFLICTED until reconciled.
     */
    @Synchronized
    fun roster(groupId: String): List<MeshMembershipState> =
        events(groupId).groupBy { it.memberId }.map { (memberId, memberEvents) ->
            val keyConflict = memberEvents.map { it.publicKey }.distinct().size != 1
            val byCounter = memberEvents.groupBy { it.counter }.toSortedMap()
            val counterConflict = byCounter.values.any { it.map { event -> event.digest }.distinct().size > 1 }
            val ordered = byCounter.values.mapNotNull { it.singleOrNull() }
            val maxCounter = byCounter.keys.maxOrNull() ?: 0L
            val hasGap = byCounter.keys.sorted().withIndex().any { (index, value) -> value != index + 1L }
            val status = when {
                keyConflict || counterConflict -> "CONFLICTED"
                hasGap -> "INCOMPLETE"
                ordered.isEmpty() -> "INCOMPLETE"
                ordered.first().type != MeshMembershipEvent.JOIN -> "INCOMPLETE"
                ordered.last().type == MeshMembershipEvent.JOIN -> "ACTIVE"
                else -> "LEFT"
            }
            MeshMembershipState(memberId, memberEvents.first().publicKey, status, maxCounter)
        }.sortedBy { it.memberId }

    companion object {
        private const val DATABASE_NAME = "meshnet-group-membership.db"
        private const val DATABASE_VERSION = 3
        private const val MAX_EVENTS_PER_GROUP = 10000
        private const val MAX_TOTAL_EVENTS = 50000
        private const val MAX_MERGE_BATCH = 512
        private const val MAX_SYNC_PAGE = 64
    }
}
