package com.meshnet.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.content.ContentValues
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MeshQueueStoreTest {
    private lateinit var store: MeshQueueStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-outbox.db")
        store = MeshQueueStore(context)
    }

    @After
    fun tearDown() {
        store.close()
        ApplicationProvider.getApplicationContext<Context>()
            .deleteDatabase("meshnet-outbox.db")
    }

    @Test
    fun authenticatedReceiptRetiresMessageButKeepsReceiptQueuedUntilPeerAcceptsIt() {
        val message = frame("message_01", MeshFrame.KIND_MESSAGE).copy(destination = "destination_01")
        val receipt = frame("receipt_01", MeshFrame.KIND_ACK, "message_01").copy(
            origin = "destination_01",
            hops = listOf("destination_01")
        )
        store.recordDestination(message.id, "destination_01")

        assertTrue(store.enqueue(message.encode()))
        assertTrue(store.enqueue(receipt.encode()))
        assertTrue(store.receiptMatches(message.id, receipt.origin))
        assertEquals(1, store.acknowledge(message.id, receipt.origin))
        assertFalse(store.containsFrame(message.encode()))

        val pending = store.pending().map { MeshFrame.decode(it) }
        assertEquals(1, pending.size)
        assertEquals(MeshFrame.KIND_ACK, pending.single().kind)
    }

    @Test
    fun acceptedReceiptCanBeRetiredWithoutRemovingDurableMessages() {
        val message = frame("message_03", MeshFrame.KIND_MESSAGE)
        val receipt = frame("receipt_03", MeshFrame.KIND_ACK, "message_03")

        assertTrue(store.enqueue(message.encode()))
        assertTrue(store.enqueue(receipt.encode()))
        assertTrue(store.retireAcknowledgement(receipt.encode()))
        assertFalse(store.retireAcknowledgement(message.encode()))

        val pending = store.pending().map { MeshFrame.decode(it) }
        assertEquals(1, pending.size)
        assertEquals("message_03", pending.single().id)
    }

    @Test
    fun fullOutboxRejectsNewFramesWithoutEvictingOldestUnacknowledgedMessage() {
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            repeat(6000) { index ->
                val id = "queued_$index"
                db.insertOrThrow("outbox", null, ContentValues().apply {
                    put("frame_id", "seed_$index")
                    put("frame", frame(id, MeshFrame.KIND_MESSAGE).encode())
                    put("message_id", id)
                    put("frame_kind", MeshFrame.KIND_MESSAGE)
                    put("created_at", now + index)
                    put("attempts", 0)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        assertFalse(store.canAcceptBatch(1))
        assertFalse(store.enqueue(frame("new_message_01", MeshFrame.KIND_MESSAGE).encode()))
        val oldest = MeshFrame.decode(store.pending(1).single())
        assertEquals("queued_0", oldest.id)
        assertEquals(6000, store.pending().size)
    }

    @Test
    fun duplicateReceiptIdDoesNotGrowOutbox() {
        val first = frame("receipt_02", MeshFrame.KIND_ACK, "message_02")
        val retry = first.copy(nonce = "new-nonce", ciphertext = "new-ciphertext")

        assertTrue(store.enqueue(first.encode()))
        assertTrue(store.enqueue(retry.encode()))
        assertEquals(1, store.pending().size)
        assertTrue(store.retireAcknowledgement(retry.encode()))
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun everyPreV6DatabaseVersionQuarantinesIncompatibleQueuedFramesAndReplayIds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        (1..7).forEach { legacyVersion ->
            store.close()
            context.deleteDatabase("meshnet-outbox.db")

            val legacy = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
            if (legacyVersion < 3) {
                legacy.execSQL(
                    """CREATE TABLE outbox (
                        frame_id TEXT PRIMARY KEY NOT NULL,
                        frame BLOB NOT NULL,
                        created_at INTEGER NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0
                    )"""
                )
            } else {
                legacy.execSQL(
                    """CREATE TABLE outbox (
                        frame_id TEXT PRIMARY KEY NOT NULL,
                        frame BLOB NOT NULL,
                        message_id TEXT,
                        frame_kind TEXT NOT NULL DEFAULT 'MESSAGE',
                        created_at INTEGER NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0
                    )"""
                )
            }
            if (legacyVersion >= 2) {
                legacy.execSQL(
                    "CREATE TABLE received_ids (frame_id TEXT PRIMARY KEY NOT NULL, created_at INTEGER NOT NULL)"
                )
            }

            val messageId = "old_frame_$legacyVersion"
            val frameId = "legacy-row-$legacyVersion"
            val oldFrame = """{"v":5,"id":"$messageId"}""".toByteArray(Charsets.UTF_8)
            val createdAt = 1_700_000_000_000L + legacyVersion
            legacy.insertOrThrow("outbox", null, ContentValues().apply {
                put("frame_id", frameId)
                put("frame", oldFrame)
                if (legacyVersion >= 3) {
                    put("message_id", messageId)
                    put("frame_kind", MeshFrame.KIND_MESSAGE)
                }
                put("created_at", createdAt)
                put("attempts", 3)
            })
            if (legacyVersion >= 2) {
                legacy.insertOrThrow("received_ids", null, ContentValues().apply {
                    put("frame_id", messageId)
                    put("created_at", createdAt)
                })
            }
            legacy.version = legacyVersion
            legacy.close()

            store = MeshQueueStore(context)
            assertTrue("v$legacyVersion: legacy frames must not remain dispatchable", store.pending().isEmpty())
            assertFalse("v$legacyVersion: legacy replay markers must not remain active", store.hasReceived(messageId))

            val quarantined = store.quarantinedFrames().single()
            assertEquals(frameId, quarantined.frameId)
            assertTrue(oldFrame.contentEquals(quarantined.frame))
            assertEquals(if (legacyVersion >= 3) messageId else null, quarantined.messageId)
            assertEquals(MeshFrame.KIND_MESSAGE, quarantined.frameKind)
            assertEquals(createdAt, quarantined.createdAt)
            assertEquals(3, quarantined.attempts)
            assertEquals(legacyVersion, quarantined.sourceVersion)
            assertTrue(quarantined.reason.isNotBlank())

            val replayMarkers = store.quarantinedReplayIds()
            if (legacyVersion == 1) {
                assertTrue(replayMarkers.isEmpty())
            } else {
                val replayMarker = replayMarkers.single()
                assertEquals(messageId, replayMarker.frameId)
                assertEquals(createdAt, replayMarker.createdAt)
                assertEquals(legacyVersion, replayMarker.sourceVersion)
                assertTrue(replayMarker.reason.isNotBlank())
            }
        }
    }

    @Test
    fun expiredOutboxFramesAreQuarantinedAndDoNotBlockNewMessages() {
        val message = frame("expired_message_01", MeshFrame.KIND_MESSAGE)
        val encoded = message.encode()
        assertTrue(store.enqueue(encoded))

        val expiredAt = System.currentTimeMillis() - 31L * 24L * 60L * 60L * 1000L
        val expiredFrame = message.copy(createdAt = expiredAt).encode()
        store.writableDatabase.execSQL(
            "UPDATE outbox SET frame = ?, created_at = ? WHERE message_id = ?",
            arrayOf(expiredFrame, expiredAt, message.id)
        )

        // Expired frames cannot pass the receiver's v6 timestamp check; pending() must
        // archive the bytes before removing the row from active dispatch.
        assertTrue(store.pending().isEmpty())
        val quarantined = store.quarantinedFrames().single()
        assertEquals(message.id, quarantined.messageId)
        assertEquals(MeshFrame.KIND_MESSAGE, quarantined.frameKind)
        assertTrue(expiredFrame.contentEquals(quarantined.frame))
        assertEquals(expiredAt, quarantined.createdAt)
        assertEquals(MeshFrame.PROTOCOL_VERSION, quarantined.sourceVersion)
        assertTrue(quarantined.reason.contains("30-day"))

        // The archive preserves evidence but no longer consumes active outbox capacity.
        assertTrue(store.canAcceptBatch(6000))
    }

    @Test
    fun nonProtocolUpgradePreservesCompatibleProtocolV6OutboxFrames() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val currentFrame = frame("current_frame_01", MeshFrame.KIND_MESSAGE).encode()
        assertTrue(store.enqueue(currentFrame))
        store.close()

        // Simulate a database created by schema v9: the protocol-v6 outbox is compatible
        // with v10 and must not be quarantined or removed by a storage-only migration.
        val database = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
        database.version = 9
        database.close()

        store = MeshQueueStore(context)
        val pending = store.pending()
        assertEquals(1, pending.size)
        assertTrue(currentFrame.contentEquals(pending.single()))
        assertTrue(store.quarantinedFrames().isEmpty())
    }

    private fun frame(id: String, kind: String, ackFor: String? = null) = MeshFrame(
        id = id,
        origin = "node_01",
        ttl = MeshFrame.MAX_TTL,
        hops = listOf("node_01"),
        nonce = "nonce",
        ciphertext = "ciphertext",
        kind = kind,
        ackFor = ackFor
    )

    @Test
    fun directedReceiptMustMatchPersistedDestinationEvenWithoutOutboxFrame() {
        store.recordDestination("directed_message_01", "destination_01")
        assertFalse(store.receiptMatches("directed_message_01", "attacker_01"))
        assertTrue(store.receiptMatches("directed_message_01", "destination_01"))
        assertEquals(1, store.acknowledge("directed_message_01", "destination_01"))
        // Once the directed target record is retired, no later receipt may be trusted.
        assertFalse(store.receiptMatches("directed_message_01", "attacker_01"))
    }

    @Test
    fun groupBroadcastReceiptCannotRetireMessageWithoutMemberRoster() {
        val broadcast = frame("group_message_01", MeshFrame.KIND_MESSAGE)
        assertTrue(store.enqueue(broadcast.encode()))

        // A shared group key and a valid device signature do not establish the
        // intended recipient set or prove delivery to every group member.
        assertFalse(store.receiptMatches("group_message_01", "any_group_member"))
        assertEquals(1, store.pending().size)
    }

    @Test
    fun staleDirectedTargetCannotAuthorizeOrRetireQueuedBroadcast() {
        val broadcast = frame("group_message_stale_target_01", MeshFrame.KIND_MESSAGE)
        assertTrue(store.enqueue(broadcast.encode()))
        // The public writer itself must refuse to attach a directed destination to a broadcast.
        store.recordDestination(broadcast.id, "attacker_01")
        // Simulate a stale/corrupt row that predates the guard or was written externally.
        store.writableDatabase.insertOrThrow("directed_targets", null, ContentValues().apply {
            put("message_id", broadcast.id)
            put("destination", "attacker_01")
            put("created_at", System.currentTimeMillis())
        })

        assertFalse(store.receiptMatches(broadcast.id, "attacker_01"))
        assertEquals(0, store.acknowledge(broadcast.id, "attacker_01"))
        assertTrue(store.pending().any { MeshFrame.decode(it).id == broadcast.id })
    }

    @Test
    fun conflictingDestinationMarkerIsNotSilentlyReplaced() {
        val directed = frame("directed_message_conflicting_target_01", MeshFrame.KIND_MESSAGE)
            .copy(destination = "new_target_01")
        store.recordDestination(directed.id, "old_target_01")
        store.recordDestination(directed.id, "new_target_01")
        assertTrue(store.enqueue(directed.encode()))

        // A disagreement between the pre-send target marker and durable frame is
        // treated as corruption/conflict, not silently rewritten into a valid ACK.
        assertFalse(store.receiptMatches(directed.id, "new_target_01"))
        assertEquals(0, store.acknowledge(directed.id, "new_target_01"))
        assertTrue(store.pending().any { MeshFrame.decode(it).id == directed.id })
    }

    @Test
    fun queuedDirectedFrameStillRequiresItsExactDestination() {
        val directed = frame("directed_message_ack_guard_01", MeshFrame.KIND_MESSAGE)
            .copy(destination = "destination_ack_guard")
        assertTrue(store.enqueue(directed.encode()))
        assertFalse(store.receiptMatches(directed.id, "attacker_ack_guard"))
        assertTrue(store.receiptMatches(directed.id, "destination_ack_guard"))
        // The SQLite deletion boundary independently rechecks the authenticated ACK origin.
        assertEquals(0, store.acknowledge(directed.id, "attacker_ack_guard"))
        assertTrue(store.pending().any { MeshFrame.decode(it).id == directed.id })
        assertEquals(1, store.acknowledge(directed.id, "destination_ack_guard"))
        assertFalse(store.pending().any { MeshFrame.decode(it).id == directed.id })
    }

    @Test
    fun globalBridgeQueueIsDurableIdempotentAndRejectsConflictingMessageIds() {
        val group = "a".repeat(64)
        val now = System.currentTimeMillis()
        val payload = "encrypted-global-frame".toByteArray(Charsets.UTF_8)
        val expiry = now + 60_000L

        assertTrue(store.enqueueGlobalBridgeMessage("bridge_msg_001", group, null, "FRAME", payload, expiry, now))
        assertTrue(store.enqueueGlobalBridgeMessage("bridge_msg_001", group, null, "FRAME", payload.copyOf(), expiry, now))
        assertTrue(store.enqueueGlobalBridgeMessage("bridge_msg_001", group, null, "FRAME", "different".toByteArray(), expiry + 1L, now))
        assertEquals(1, store.globalBridgePendingCount(group, now))
        assertArrayEquals(payload, store.pendingGlobalBridgeMessages(group, now = now).single().payload)
        assertTrue(store.noteGlobalBridgeAttempt("bridge_msg_001"))
        assertEquals(1, store.pendingGlobalBridgeMessages(group, now = now).single().attempts)
        assertTrue(store.completeGlobalBridgeMessage("bridge_msg_001"))
        assertEquals(0, store.globalBridgePendingCount(group, now))
    }

    @Test
    fun globalBridgeQueueAndReplayMarkersSurviveStoreReopen() {
        val group = "d".repeat(64)
        val now = System.currentTimeMillis()
        val payload = "durable-global-envelope".toByteArray(Charsets.UTF_8)
        assertTrue(store.enqueueGlobalBridgeMessage(
            "bridge_msg_reopen_01", group, "0123456789abcdefghij", "FRAME", payload, now + 60_000L, now
        ))
        assertTrue(store.markGlobalBridgeSeen(group, "frame_global_reopen", now, now + 60_000L))

        store.close()
        store = MeshQueueStore(ApplicationProvider.getApplicationContext<Context>())

        assertArrayEquals(payload, store.pendingGlobalBridgeMessages(group, now = now).single().payload)
        assertTrue(store.hasGlobalBridgeSeen(group, "frame_global_reopen", now))
    }

    @Test
    fun globalBridgeReplayMarkersArePersistentAndExpire() {
        val group = "b".repeat(64)
        val now = System.currentTimeMillis()
        assertTrue(store.markGlobalBridgeSeen(group, "frame_global_001", now, now + 1_000L))
        assertTrue(store.hasGlobalBridgeSeen(group, "frame_global_001", now + 500L))
        assertFalse(store.markGlobalBridgeSeen(group, "frame_global_001", now + 500L, now + 1_000L))
        assertFalse(store.hasGlobalBridgeSeen(group, "frame_global_001", now + 1_001L))
    }

    @Test
    fun globalBridgeOutboxExpiresRowsWithoutExpandingBeyondConfiguredLifetime() {
        val group = "c".repeat(64)
        val now = System.currentTimeMillis()
        assertFalse(store.enqueueGlobalBridgeMessage(
            "bridge_msg_002", group, null, "FRAME", byteArrayOf(1), now, now
        ))
        assertFalse(store.enqueueGlobalBridgeMessage(
            "bridge_msg_003", group, null, "FRAME", byteArrayOf(1), now + 8L * 24L * 60L * 60L * 1000L, now
        ))
    }

    @Test
    fun directedDestinationIsAlsoReadFromDurableFrameWhenPresent() {
        val directed = frame("directed_message_02", MeshFrame.KIND_MESSAGE).copy(destination = "destination_02")
        assertTrue(store.enqueue(directed.encode()))
        assertFalse(store.receiptMatches("directed_message_02", "attacker_02"))
        assertTrue(store.receiptMatches("directed_message_02", "destination_02"))
    }


    @Test
    fun failedLegacyQuarantineMigrationRollsBackAndCanBeRetried() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store.close()
        context.deleteDatabase("meshnet-outbox.db")

        val legacy = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
        legacy.execSQL(
            """CREATE TABLE outbox (
                frame_id TEXT PRIMARY KEY NOT NULL,
                frame BLOB NOT NULL,
                message_id TEXT,
                frame_kind TEXT NOT NULL DEFAULT 'MESSAGE',
                created_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0
            )"""
        )
        legacy.execSQL(
            "CREATE TABLE received_ids (frame_id TEXT PRIMARY KEY NOT NULL, created_at INTEGER NOT NULL)"
        )
        legacy.execSQL(
            """CREATE TABLE outbox_quarantine (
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
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE received_ids_quarantine (
                frame_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                quarantined_at INTEGER NOT NULL,
                source_version INTEGER NOT NULL,
                reason TEXT NOT NULL,
                PRIMARY KEY(frame_id, source_version)
            )"""
        )
        legacy.execSQL(
            """CREATE TRIGGER fail_received_ids_quarantine
                BEFORE INSERT ON received_ids_quarantine
                BEGIN
                    SELECT RAISE(ABORT, 'injected migration failure');
                END"""
        )

        val messageId = "migration_retry_01"
        val frameId = "legacy-migration-retry-01"
        val oldFrame = """{"v":5,"id":"$messageId"}""".toByteArray(Charsets.UTF_8)
        val createdAt = 1_700_000_123_456L
        legacy.insertOrThrow("outbox", null, ContentValues().apply {
            put("frame_id", frameId)
            put("frame", oldFrame)
            put("message_id", messageId)
            put("frame_kind", MeshFrame.KIND_MESSAGE)
            put("created_at", createdAt)
            put("attempts", 4)
        })
        legacy.insertOrThrow("received_ids", null, ContentValues().apply {
            put("frame_id", messageId)
            put("created_at", createdAt)
        })
        legacy.version = 7
        legacy.close()

        store = MeshQueueStore(context)
        val migrationFailure = runCatching { store.writableDatabase }.exceptionOrNull()
        assertTrue(
            "An injected failure during the second quarantine copy must abort the schema upgrade",
            migrationFailure != null
        )
        store.close()

        val afterFailure = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
        fun rowCount(table: String): Int =
            afterFailure.rawQuery("SELECT COUNT(*) FROM $table", null).use {
                if (it.moveToFirst()) it.getInt(0) else -1
            }
        assertEquals("The failed migration must not advance the schema version", 7, afterFailure.version)
        assertEquals("The original outbox row must survive rollback", 1, rowCount("outbox"))
        assertEquals("The original replay marker must survive rollback", 1, rowCount("received_ids"))
        assertEquals("The first quarantine insert must roll back with the second", 0, rowCount("outbox_quarantine"))
        assertEquals(0, rowCount("received_ids_quarantine"))

        afterFailure.execSQL("DROP TRIGGER fail_received_ids_quarantine")
        afterFailure.close()

        store = MeshQueueStore(context)
        assertTrue("Incompatible legacy frames must not become dispatchable after retry", store.pending().isEmpty())
        assertFalse("Legacy replay markers must not remain active after retry", store.hasReceived(messageId))

        val quarantinedFrame = store.quarantinedFrames().single()
        assertEquals(frameId, quarantinedFrame.frameId)
        assertArrayEquals(oldFrame, quarantinedFrame.frame)
        assertEquals(messageId, quarantinedFrame.messageId)
        assertEquals(createdAt, quarantinedFrame.createdAt)
        assertEquals(4, quarantinedFrame.attempts)
        assertEquals(7, quarantinedFrame.sourceVersion)

        val quarantinedReplay = store.quarantinedReplayIds().single()
        assertEquals(messageId, quarantinedReplay.frameId)
        assertEquals(createdAt, quarantinedReplay.createdAt)
        assertEquals(7, quarantinedReplay.sourceVersion)
    }


    @Test
    fun failedPreV3QuarantineMigrationRollsBackSchemaChangesAndCanBeRetried() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store.close()
        context.deleteDatabase("meshnet-outbox.db")

        val legacy = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
        legacy.execSQL(
            """CREATE TABLE outbox (
                frame_id TEXT PRIMARY KEY NOT NULL,
                frame BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0
            )"""
        )
        legacy.execSQL(
            "CREATE TABLE received_ids (frame_id TEXT PRIMARY KEY NOT NULL, created_at INTEGER NOT NULL)"
        )
        // Leave outbox_quarantine absent so its DDL is also covered by rollback.
        legacy.execSQL(
            """CREATE TABLE received_ids_quarantine (
                frame_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                quarantined_at INTEGER NOT NULL,
                source_version INTEGER NOT NULL,
                reason TEXT NOT NULL,
                PRIMARY KEY(frame_id, source_version)
            )"""
        )
        legacy.execSQL(
            """CREATE TRIGGER fail_received_ids_quarantine
                BEFORE INSERT ON received_ids_quarantine
                BEGIN
                    SELECT RAISE(ABORT, 'injected migration failure');
                END"""
        )

        val messageId = "pre_v3_migration_retry_01"
        val frameId = "legacy-pre-v3-migration-retry-01"
        val oldFrame = """{"v":5,"id":"$messageId"}""".toByteArray(Charsets.UTF_8)
        val createdAt = 1_700_000_223_456L
        legacy.insertOrThrow("outbox", null, ContentValues().apply {
            put("frame_id", frameId)
            put("frame", oldFrame)
            put("created_at", createdAt)
            put("attempts", 2)
        })
        legacy.insertOrThrow("received_ids", null, ContentValues().apply {
            put("frame_id", messageId)
            put("created_at", createdAt)
        })
        legacy.version = 2
        legacy.close()

        store = MeshQueueStore(context)
        val migrationFailure = runCatching { store.writableDatabase }.exceptionOrNull()
        assertTrue(
            "An injected quarantine failure must abort the pre-v3 schema upgrade",
            migrationFailure != null
        )
        store.close()

        val afterFailure = context.openOrCreateDatabase("meshnet-outbox.db", Context.MODE_PRIVATE, null)
        fun rowCount(table: String): Int =
            afterFailure.rawQuery("SELECT COUNT(*) FROM $table", null).use {
                if (it.moveToFirst()) it.getInt(0) else -1
            }
        fun outboxColumns(): Set<String> =
            afterFailure.rawQuery("PRAGMA table_info(outbox)", null).use { cursor ->
                buildSet {
                    while (cursor.moveToNext()) add(cursor.getString(1))
                }
            }

        assertEquals("The failed migration must not advance the schema version", 2, afterFailure.version)
        assertEquals("The original outbox row must survive rollback", 1, rowCount("outbox"))
        assertEquals("The original replay marker must survive rollback", 1, rowCount("received_ids"))
        assertFalse(
            "The quarantine table created by the failed migration must roll back",
            afterFailure.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'outbox_quarantine'",
                null
            ).use { it.moveToFirst() }
        )
        assertFalse("The pre-v3 message_id column must not leak from the failed ALTER", "message_id" in outboxColumns())
        assertFalse("The pre-v3 frame_kind column must not leak from the failed ALTER", "frame_kind" in outboxColumns())
        assertEquals(0, rowCount("received_ids_quarantine"))

        afterFailure.execSQL("DROP TRIGGER fail_received_ids_quarantine")
        afterFailure.close()

        store = MeshQueueStore(context)
        assertTrue("Incompatible pre-v3 frames must not become dispatchable after retry", store.pending().isEmpty())
        assertFalse("Pre-v3 replay markers must not remain active after retry", store.hasReceived(messageId))

        val quarantinedFrame = store.quarantinedFrames().single()
        assertEquals(frameId, quarantinedFrame.frameId)
        assertArrayEquals(oldFrame, quarantinedFrame.frame)
        assertEquals(null, quarantinedFrame.messageId)
        assertEquals(MeshFrame.KIND_MESSAGE, quarantinedFrame.frameKind)
        assertEquals(createdAt, quarantinedFrame.createdAt)
        assertEquals(2, quarantinedFrame.attempts)
        assertEquals(2, quarantinedFrame.sourceVersion)

        val quarantinedReplay = store.quarantinedReplayIds().single()
        assertEquals(messageId, quarantinedReplay.frameId)
        assertEquals(createdAt, quarantinedReplay.createdAt)
        assertEquals(2, quarantinedReplay.sourceVersion)
    }

}
