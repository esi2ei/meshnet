package com.meshnet.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.ArrayDeque

class MeshMembershipSyncProtocolTest {
    private lateinit var senderStore: MeshGroupMembershipStore
    private lateinit var receiverStore: MeshGroupMembershipStore
    private val group = "b".repeat(64)
    private lateinit var sender: MeshDeviceIdentity
    private lateinit var receiver: MeshDeviceIdentity
    private val senderDatabase = "meshnet-membership-sender-test.db"
    private val receiverDatabase = "meshnet-membership-receiver-test.db"
    private val legacyDatabase = "meshnet-membership-legacy-v1-test.db"
    private val legacyV2Database = "meshnet-membership-legacy-v2-test.db"

    private data class Packet(val from: String, val payload: String)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(senderDatabase)
        context.deleteDatabase(receiverDatabase)
        context.deleteDatabase(legacyDatabase)
        context.deleteDatabase(legacyV2Database)
        senderStore = MeshGroupMembershipStore(context, senderDatabase)
        receiverStore = MeshGroupMembershipStore(context, receiverDatabase)
        sender = MeshDeviceIdentity.generateEphemeral()
        receiver = MeshDeviceIdentity.generateEphemeral()
    }

    @After
    fun tearDown() {
        senderStore.close()
        receiverStore.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(senderDatabase)
        context.deleteDatabase(receiverDatabase)
        context.deleteDatabase(legacyDatabase)
        context.deleteDatabase(legacyV2Database)
    }

    @Test
    fun stableKeysetPagesCoverAppendOnlyLogWithoutGaps() {
        senderStore.merge((1L..130L).map { counter ->
            membershipEvent(counter)
        })
        val first = senderStore.eventsForSync(group, 0L, 64)
        val second = senderStore.eventsForSync(group, first.nextCursor, 64)
        val third = senderStore.eventsForSync(group, second.nextCursor, 64)

        assertEquals(64, first.events.size)
        assertTrue(first.hasMore)
        assertEquals(64, second.events.size)
        assertTrue(second.hasMore)
        assertEquals(2, third.events.size)
        assertEquals(first.events.last().cursor, first.nextCursor)
        assertEquals(second.events.last().cursor, second.nextCursor)
        assertEquals(third.events.last().cursor, third.nextCursor)
        assertTrue(first.events.zipWithNext().all { (a, b) -> a.cursor < b.cursor })
        assertFalse(third.hasMore)
        assertEquals(130, (first.events + second.events + third.events).size)
        assertEquals((1L..130L).toList(), (first.events + second.events + third.events).map { it.event.counter })
    }

    @Test
    fun peerCursorIsScopedToGroupAndRemoteStoreAndNeverMovesBackward() {
        val remoteStoreId = senderStore.storeId()
        receiverStore.advanceSyncCursor(group, sender.nodeId, remoteStoreId, 25L)
        receiverStore.advanceSyncCursor(group, sender.nodeId, remoteStoreId, 10L)
        assertEquals(25L, receiverStore.syncCursor(group, sender.nodeId, remoteStoreId))
        assertEquals(0L, receiverStore.syncCursor(group, sender.nodeId, "f".repeat(24)))
    }

    @Test
    fun peerCursorIsIsolatedByGroupAndNeverMovesBackward() {
        val remoteStoreId = senderStore.storeId()
        val otherGroup = "c".repeat(64)
        receiverStore.advanceSyncCursor(group, sender.nodeId, remoteStoreId, 25L)
        receiverStore.advanceSyncCursor(group, sender.nodeId, remoteStoreId, 10L)
        receiverStore.advanceSyncCursor(otherGroup, sender.nodeId, remoteStoreId, 3L)

        assertEquals(25L, receiverStore.syncCursor(group, sender.nodeId, remoteStoreId))
        assertEquals(3L, receiverStore.syncCursor(otherGroup, sender.nodeId, remoteStoreId))
    }

    @Test
    fun versionTwoUnscopedCursorIsQuarantinedAndDoesNotSkipGroupHistory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val remoteStoreId = "d".repeat(24)
        val legacy = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(legacyV2Database), null)
        try {
            legacy.execSQL("CREATE TABLE membership_events (group_id TEXT NOT NULL, event_id TEXT NOT NULL, member_id TEXT NOT NULL, public_key TEXT NOT NULL, counter INTEGER NOT NULL, event_type TEXT NOT NULL, created_at INTEGER NOT NULL, signature TEXT NOT NULL, encoded TEXT NOT NULL, PRIMARY KEY(group_id, event_id))")
            legacy.execSQL("CREATE TABLE membership_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
            legacy.insertOrThrow("membership_meta", null, ContentValues().apply {
                put("key", "store_id"); put("value", "e".repeat(24))
            })
            legacy.execSQL("CREATE TABLE membership_sync_cursors (peer_id TEXT PRIMARY KEY NOT NULL, remote_store_id TEXT NOT NULL, cursor INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
            legacy.insertOrThrow("membership_sync_cursors", null, ContentValues().apply {
                put("peer_id", sender.nodeId); put("remote_store_id", remoteStoreId)
                put("cursor", 77L); put("updated_at", 123L)
            })
            legacy.version = 2
        } finally { legacy.close() }

        val upgraded = MeshGroupMembershipStore(context, legacyV2Database)
        try {
            assertEquals(0L, upgraded.syncCursor(group, sender.nodeId, remoteStoreId))
            assertEquals(0L, upgraded.syncCursor("c".repeat(64), sender.nodeId, remoteStoreId))
            val quarantined = upgraded.writableDatabase.rawQuery(
                "SELECT cursor, reason FROM membership_sync_cursors_quarantine WHERE peer_id = ? AND remote_store_id = ?",
                arrayOf(sender.nodeId, remoteStoreId)
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getLong(0) to cursor.getString(1)
            }
            assertEquals(77L, quarantined.first)
            assertTrue(quarantined.second.contains("no group scope"))
        } finally {
            upgraded.close()
            context.deleteDatabase(legacyV2Database)
        }
    }

    @Test
    fun handshakeSynchronizesMoreThanOnePageAndPersistsCursor() {
        senderStore.merge((1L..130L).map { membershipEvent(it) })
        val queue = ArrayDeque<Packet>()
        val senderProtocol = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore,
            send = { destination, payload ->
                if (destination == null || destination == receiver.nodeId) {
                    queue.addLast(Packet(sender.nodeId, payload)); true
                } else false
            }
        )
        val receiverProtocol = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore,
            send = { destination, payload ->
                if (destination == null || destination == sender.nodeId) {
                    queue.addLast(Packet(receiver.nodeId, payload)); true
                } else false
            }
        )

        assertTrue(receiverProtocol.requestSync(force = true))
        drainTwoPeerQueue(queue, senderProtocol, receiverProtocol)

        assertEquals(130, receiverStore.events(group).size)
        assertEquals((1L..130L).toList(), receiverStore.events(group).map { it.counter })
        assertTrue(receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()) > 0L)

        // A fresh protocol instance simulates process recreation. The durable cursor means
        // the responder returns an empty final page instead of replaying the full history.
        val secondQueue = ArrayDeque<Packet>()
        val senderAfterRestart = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore,
            send = { _, payload -> secondQueue.addLast(Packet(sender.nodeId, payload)); true }
        )
        val receiverAfterRestart = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore,
            send = { _, payload -> secondQueue.addLast(Packet(receiver.nodeId, payload)); true }
        )
        receiverAfterRestart.requestSync(force = true)
        drainTwoPeerQueue(secondQueue, senderAfterRestart, receiverAfterRestart)
        assertEquals(130, receiverStore.events(group).size)
    }

    @Test
    fun oneHandshakeSynchronizesBothReplicas() {
        senderStore.append(MeshMembershipEvent.create(sender, group, 1, MeshMembershipEvent.JOIN))
        receiverStore.append(MeshMembershipEvent.create(receiver, group, 1, MeshMembershipEvent.JOIN))
        val queue = ArrayDeque<Packet>()
        val senderProtocol = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore,
            send = { _, payload -> queue.addLast(Packet(sender.nodeId, payload)); true }
        )
        val receiverProtocol = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore,
            send = { _, payload -> queue.addLast(Packet(receiver.nodeId, payload)); true }
        )

        receiverProtocol.requestSync(force = true)
        drainTwoPeerQueue(queue, senderProtocol, receiverProtocol)

        assertEquals(2, senderStore.events(group).size)
        assertEquals(2, receiverStore.events(group).size)
        assertTrue(senderStore.events(group).any { it.memberId == receiver.nodeId })
        assertTrue(receiverStore.events(group).any { it.memberId == sender.nodeId })
        assertTrue(senderStore.syncCursor(group, receiver.nodeId, receiverStore.storeId()) > 0L)
        assertTrue(receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()) > 0L)
    }

    @Test
    fun outOfOrderChunksAreReassembledAndDuplicatePagesAreIdempotent() {
        senderStore.append(membershipEvent(1L))
        val senderPackets = mutableListOf<String>()
        val receiverPackets = mutableListOf<String>()
        val senderProtocol = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore, send = { _, payload -> senderPackets.add(payload); true }
        )
        val receiverProtocol = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore, send = { _, payload -> receiverPackets.add(payload); true }
        )

        senderProtocol.accept(receiver.nodeId, "~GM2|S|${group.take(24)}")
        receiverProtocol.accept(sender.nodeId, senderPackets.removeAt(0))
        senderProtocol.accept(receiver.nodeId, receiverPackets.removeAt(0))
        val response = senderPackets.filter { it.startsWith("~GM2|P|") || it.startsWith("~GM2|C|") }
        assertTrue(response.first().startsWith("~GM2|P|"))
        assertTrue(response.all { it.toByteArray(Charsets.UTF_8).size <= 120 })
        receiverProtocol.accept(sender.nodeId, response.first())
        response.drop(1).reversed().forEach { receiverProtocol.accept(sender.nodeId, it) }

        assertEquals(1, receiverStore.events(group).size)
        assertTrue(receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()) > 0L)
    }

    @Test
    fun fragmentsWithDifferentSourceRowCursorsCannotBeMixed() {
        senderStore.append(membershipEvent(1L))
        senderStore.append(membershipEvent(2L))
        val senderPackets = mutableListOf<String>()
        val receiverPackets = mutableListOf<String>()
        val senderProtocol = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore, send = { _, payload -> senderPackets.add(payload); true }
        )
        val receiverProtocol = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore, send = { _, payload -> receiverPackets.add(payload); true }
        )

        senderProtocol.accept(receiver.nodeId, "~GM2|S|${group.take(24)}")
        receiverProtocol.accept(sender.nodeId, senderPackets.first { it.startsWith("~GM2|H|") })
        senderProtocol.accept(receiver.nodeId, receiverPackets.first { it.startsWith("~GM2|Q|") })
        val response = senderPackets.filter { it.startsWith("~GM2|P|") || it.startsWith("~GM2|C|") }
        receiverProtocol.accept(sender.nodeId, response.first { it.startsWith("~GM2|P|") })

        val firstToken = response.first { it.startsWith("~GM2|C|") }.split('|')[5]
        val firstEventChunks = response.filter {
            it.startsWith("~GM2|C|") && it.split('|')[5] == firstToken
        }
        assertTrue(firstEventChunks.size > 1)
        firstEventChunks.forEachIndexed { index, payload ->
            val fields = payload.split('|').toMutableList()
            if (index == firstEventChunks.lastIndex) fields[4] = "2"
            receiverProtocol.accept(sender.nodeId, fields.joinToString("|"))
        }

        assertTrue(receiverStore.events(group).isEmpty())
        assertEquals(0L, receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()))
    }

    @Test
    fun incompletePageCanResumeAfterProtocolAndDatabaseRestart() {
        senderStore.merge((1L..70L).map { membershipEvent(it) })
        val firstQueue = ArrayDeque<Packet>()
        val senderProtocol = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore,
            send = { _, payload -> firstQueue.addLast(Packet(sender.nodeId, payload)); true }
        )
        val receiverProtocol = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore,
            send = { _, payload -> firstQueue.addLast(Packet(receiver.nodeId, payload)); true }
        )
        receiverProtocol.requestSync(force = true)
        // Process handshake and page request, then intentionally lose the response tail.
        while (firstQueue.isNotEmpty()) {
            val packet = firstQueue.removeFirst()
            if (packet.from == sender.nodeId) receiverProtocol.accept(sender.nodeId, packet.payload)
            else senderProtocol.accept(receiver.nodeId, packet.payload)
            if (packet.payload.startsWith("~GM2|C|")) break
        }
        assertEquals(0L, receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()))

        receiverStore.close()
        receiverStore = MeshGroupMembershipStore(
            ApplicationProvider.getApplicationContext(), receiverDatabase
        )

        val retryQueue = ArrayDeque<Packet>()
        val senderAfterRestart = MeshMembershipSyncProtocol(
            group, sender.nodeId, senderStore,
            send = { _, payload -> retryQueue.addLast(Packet(sender.nodeId, payload)); true }
        )
        val receiverAfterRestart = MeshMembershipSyncProtocol(
            group, receiver.nodeId, receiverStore,
            send = { _, payload -> retryQueue.addLast(Packet(receiver.nodeId, payload)); true }
        )
        receiverAfterRestart.requestSync(force = true)
        drainTwoPeerQueue(retryQueue, senderAfterRestart, receiverAfterRestart)

        assertEquals(70, receiverStore.events(group).size)
        assertEquals((1L..70L).toList(), receiverStore.events(group).map { it.counter })
        assertTrue(receiverStore.syncCursor(group, sender.nodeId, senderStore.storeId()) > 0L)
    }

    @Test
    fun wrongGroupAndMalformedChunksAreIgnored() {
        val receiverProtocol = MeshMembershipSyncProtocol(group, receiver.nodeId, receiverStore, send = { _, _ -> true })
        assertTrue(receiverProtocol.accept(sender.nodeId, "~GM2|S|${"c".repeat(24)}"))
        assertTrue(receiverProtocol.accept(sender.nodeId, "~GM2|C|${group.take(24)}|0|bad|0|1|not_base64!"))
        assertEquals(0, receiverStore.events(group).size)
    }

    @Test
    fun upgradesVersionOneMembershipDatabaseWithoutLosingEvents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val event = membershipEvent(1L)
        val legacy = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(legacyDatabase), null)
        try {
            legacy.execSQL(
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
                )"""
            )
            legacy.execSQL("CREATE INDEX membership_member_order ON membership_events(group_id, member_id, counter)")
            legacy.insertOrThrow(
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
                    put("encoded", event.encode())
                }
            )
            legacy.version = 1
        } finally {
            legacy.close()
        }

        val upgraded = MeshGroupMembershipStore(context, legacyDatabase)
        try {
            assertEquals(listOf(event), upgraded.events(group))
            val storeId = upgraded.storeId()
            assertTrue(storeId.matches(Regex("[a-f0-9]{24}")))
            assertEquals(0L, upgraded.syncCursor(group, receiver.nodeId, storeId))
        } finally {
            upgraded.close()
            context.deleteDatabase(legacyDatabase)
        }
    }

    @Test
    fun syncRequestIsRateLimitedUnlessForced() {
        val protocol = MeshMembershipSyncProtocol(group, receiver.nodeId, receiverStore, send = { _, _ -> true })
        assertTrue(protocol.requestSync(force = true))
        assertFalse(protocol.requestSync())
        assertFalse(protocol.requestSync(force = true))
    }

    private fun membershipEvent(counter: Long): MeshMembershipEvent =
        MeshMembershipEvent.create(
            sender, group, counter,
            if (counter == 1L) MeshMembershipEvent.JOIN else MeshMembershipEvent.LEAVE,
            createdAt = 1_700_000_000_000L + counter
        )

    private fun drainTwoPeerQueue(
        queue: ArrayDeque<Packet>,
        senderProtocol: MeshMembershipSyncProtocol,
        receiverProtocol: MeshMembershipSyncProtocol
    ) {
        var steps = 0
        while (queue.isNotEmpty()) {
            check(++steps <= 20_000) { "Membership sync did not converge; queued packets=${queue.size}" }
            val packet = queue.removeFirst()
            if (packet.from == sender.nodeId) receiverProtocol.accept(sender.nodeId, packet.payload)
            else senderProtocol.accept(receiver.nodeId, packet.payload)
        }
    }
}
