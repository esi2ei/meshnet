package com.meshnet.app

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MeshGroupMembershipStoreTest {
    private lateinit var store: MeshGroupMembershipStore
    private var restoredStore: MeshGroupMembershipStore? = null
    private val restoredDatabase = "meshnet-membership-restore-test.db"
    private val group = "a".repeat(64)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-group-membership.db")
        store = MeshGroupMembershipStore(context)
    }

    @After
    fun tearDown() {
        store.close()
        restoredStore?.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-group-membership.db")
        context.deleteDatabase(restoredDatabase)
    }

    @Test
    fun signedJoinAndLeaveProduceLocalActiveThenLeftState() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val join = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val leave = MeshMembershipEvent.create(identity, group, 2, MeshMembershipEvent.LEAVE)

        assertTrue(store.append(join))
        assertEquals("ACTIVE", store.roster(group).single().status)
        assertTrue(store.append(leave))
        assertEquals("LEFT", store.roster(group).single().status)
    }

    @Test
    fun exactEventRetryIsIdempotentAndDoesNotDuplicateLog() {
        val event = MeshMembershipEvent.create(
            MeshDeviceIdentity.generateEphemeral(), group, 1, MeshMembershipEvent.JOIN
        )
        assertTrue(store.append(event))
        assertFalse(store.append(event))
        assertEquals(1, store.events(group).size)
    }

    @Test
    fun invalidSignatureAndTamperedGroupBindingAreRejected() {
        val event = MeshMembershipEvent.create(
            MeshDeviceIdentity.generateEphemeral(), group, 1, MeshMembershipEvent.JOIN
        )
        assertFalse(event.copy(type = MeshMembershipEvent.LEAVE).verify())
        assertFalse(event.copy(groupId = "b".repeat(64)).verify())
    }

    @Test
    fun counterGapIsVisibleAndResolvesAfterOfflineMerge() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val join = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val leave = MeshMembershipEvent.create(identity, group, 2, MeshMembershipEvent.LEAVE)
        val rejoin = MeshMembershipEvent.create(identity, group, 3, MeshMembershipEvent.JOIN)

        assertTrue(store.append(join))
        assertTrue(store.append(rejoin))
        assertEquals("INCOMPLETE", store.roster(group).single().status)
        assertEquals(1, store.merge(listOf(leave, join)))
        assertEquals("ACTIVE", store.roster(group).single().status)
    }

    @Test
    fun conflictingSameCounterEventsRemainVisibleAsEquivocation() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val first = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val conflict = MeshMembershipEvent.create(
            identity, group, 1, MeshMembershipEvent.LEAVE, eventId = "conflicting_event_001"
        )
        assertTrue(store.append(first))
        assertTrue(store.append(conflict))
        assertEquals("CONFLICTED", store.roster(group).single().status)
        assertEquals(2, store.events(group).size)
    }

    @Test
    fun anotherDeviceCannotForgeMemberIdentity() {
        val member = MeshDeviceIdentity.generateEphemeral()
        val attacker = MeshDeviceIdentity.generateEphemeral()
        val valid = MeshMembershipEvent.create(member, group, 1, MeshMembershipEvent.JOIN)
        val forged = valid.copy(
            memberId = attacker.nodeId,
            publicKey = attacker.publicKey
        )
        assertTrue(valid.verify())
        assertFalse(forged.verify())
    }

    @Test
    fun signedEventsSurviveDatabaseReopen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val event = MeshMembershipEvent.create(
            MeshDeviceIdentity.generateEphemeral(), group, 1, MeshMembershipEvent.JOIN
        )
        assertTrue(store.append(event))
        store.close()
        store = MeshGroupMembershipStore(context)
        assertEquals(1, store.events(group).size)
        assertEquals("ACTIVE", store.roster(group).single().status)
    }

    @Test
    fun futureDatedMembershipEventIsRejected() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val event = MeshMembershipEvent.create(
            identity, group, 1, MeshMembershipEvent.JOIN,
            createdAt = System.currentTimeMillis() + 10 * 60 * 1000L
        )
        assertFalse(event.verify())
        assertTrue(runCatching { store.append(event) }.isFailure)
    }

    @Test
    fun clearGroupRemovesOnlyThatGroupsEventsAndSyncCursors() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val otherGroup = "c".repeat(64)
        val remoteStoreId = "d".repeat(24)
        assertTrue(store.append(MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)))
        assertTrue(store.append(MeshMembershipEvent.create(identity, otherGroup, 1, MeshMembershipEvent.JOIN)))
        store.advanceSyncCursor(group, identity.nodeId, remoteStoreId, 15L)
        store.advanceSyncCursor(otherGroup, identity.nodeId, remoteStoreId, 7L)
        store.writableDatabase.insertOrThrow("membership_sync_cursors_quarantine", null, ContentValues().apply {
            put("peer_id", identity.nodeId)
            put("remote_store_id", "f".repeat(24))
            put("cursor", 99L)
            put("updated_at", 1L)
            put("quarantined_at", 2L)
            put("reason", "legacy test row")
        })
        val oldStoreId = store.storeId()

        assertEquals(1, store.clearGroup(group))
        val quarantinedCount = store.writableDatabase.rawQuery(
            "SELECT COUNT(*) FROM membership_sync_cursors_quarantine", null
        ).use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        assertEquals(0, quarantinedCount)
        assertFalse(oldStoreId == store.storeId())
        assertTrue(store.events(group).isEmpty())
        assertEquals(1, store.events(otherGroup).size)
        assertEquals(0L, store.syncCursor(group, identity.nodeId, remoteStoreId))
        assertEquals(7L, store.syncCursor(otherGroup, identity.nodeId, remoteStoreId))
    }

    @Test
    fun clearAllRemovesMembershipHistoryAndRotatesStoreIdentity() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        assertTrue(store.append(MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)))
        val oldStoreId = store.storeId()
        store.advanceSyncCursor(group, identity.nodeId, "e".repeat(24), 9L)

        store.clearAll()

        assertTrue(store.events(group).isEmpty())
        assertEquals(0L, store.syncCursor(group, identity.nodeId, "e".repeat(24)))
        assertFalse(oldStoreId == store.storeId())
    }

    @Test
    fun allEventsSnapshotCanRestoreMembershipAfterAGroupTransitionRollback() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val otherGroup = "c".repeat(64)
        val first = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val leave = MeshMembershipEvent.create(identity, group, 2, MeshMembershipEvent.LEAVE)
        val other = MeshMembershipEvent.create(identity, otherGroup, 1, MeshMembershipEvent.JOIN)
        assertTrue(store.append(first))
        assertTrue(store.append(leave))
        assertTrue(store.append(other))

        val backup = store.allEvents()
        assertEquals(3, backup.size)
        store.clearAll()
        assertTrue(store.allEvents().isEmpty())

        assertEquals(3, store.merge(backup))
        assertEquals(2, store.events(group).size)
        assertEquals("LEFT", store.roster(group).single().status)
        assertEquals(1, store.events(otherGroup).size)
        assertEquals(3, store.allEvents().size)
    }

    @Test
    fun encryptedGroupBackupRestoresOnlyVerifiedHistoryAndIsIdempotent() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val join = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val leave = MeshMembershipEvent.create(identity, group, 2, MeshMembershipEvent.LEAVE)
        assertTrue(store.append(join))
        assertTrue(store.append(leave))

        val backup = store.exportGroupBackup(group, "meshnet history backup phrase".toCharArray())
        assertTrue(backup.copyOfRange(0, 8).contentEquals("MNETMEM1".toByteArray(Charsets.US_ASCII)))
        assertFalse(String(backup, Charsets.UTF_8).contains(group))
        assertFalse(String(backup, Charsets.UTF_8).contains(join.signature))

        val context = ApplicationProvider.getApplicationContext<Context>()
        restoredStore = MeshGroupMembershipStore(context, restoredDatabase)
        val target = requireNotNull(restoredStore)
        assertEquals(2, target.restoreGroupBackup(group, backup, "meshnet history backup phrase".toCharArray()))
        assertEquals(listOf(join.encode(), leave.encode()), target.events(group).map { it.encode() })
        assertEquals("LEFT", target.roster(group).single().status)
        assertEquals(0, target.restoreGroupBackup(group, backup, "meshnet history backup phrase".toCharArray()))
        assertEquals(2, target.events(group).size)
    }

    @Test
    fun membershipBackupRejectsWrongPassphraseTamperingAndForeignGroupWithoutWrites() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val event = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        assertTrue(store.append(event))
        val backup = store.exportGroupBackup(group, "meshnet history backup phrase".toCharArray())

        val context = ApplicationProvider.getApplicationContext<Context>()
        restoredStore = MeshGroupMembershipStore(context, restoredDatabase)
        val target = requireNotNull(restoredStore)
        assertFalse(runCatching {
            target.restoreGroupBackup(group, backup, "a completely wrong passphrase".toCharArray())
        }.isSuccess)
        assertTrue(target.events(group).isEmpty())

        val tampered = backup.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertFalse(runCatching {
            target.restoreGroupBackup(group, tampered, "meshnet history backup phrase".toCharArray())
        }.isSuccess)
        assertTrue(target.events(group).isEmpty())

        assertFalse(runCatching {
            target.restoreGroupBackup("b".repeat(64), backup, "meshnet history backup phrase".toCharArray())
        }.isSuccess)
        assertTrue(target.events("b".repeat(64)).isEmpty())
    }

    @Test
    fun membershipBackupConflictDoesNotPartiallyRestoreOtherEvents() {
        val firstIdentity = MeshDeviceIdentity.generateEphemeral()
        val secondIdentity = MeshDeviceIdentity.generateEphemeral()
        val first = MeshMembershipEvent.create(firstIdentity, group, 1, MeshMembershipEvent.JOIN)
        val second = MeshMembershipEvent.create(secondIdentity, group, 1, MeshMembershipEvent.JOIN)
        assertTrue(store.append(first))
        assertTrue(store.append(second))
        val backup = store.exportGroupBackup(group, "meshnet history backup phrase".toCharArray())

        val context = ApplicationProvider.getApplicationContext<Context>()
        restoredStore = MeshGroupMembershipStore(context, restoredDatabase)
        val target = requireNotNull(restoredStore)
        val unsignedConflict = second.copy(type = MeshMembershipEvent.LEAVE, signature = "")
        val conflict = unsignedConflict.copy(
            signature = secondIdentity.signDetached(
                "meshnet.group.membership.v1",
                unsignedConflict.canonicalPayload()
            )
        )
        assertTrue(target.append(conflict))
        val before = target.events(group).map { it.encode() }
        assertFalse(runCatching {
            target.restoreGroupBackup(group, backup, "meshnet history backup phrase".toCharArray())
        }.isSuccess)
        assertEquals(before, target.events(group).map { it.encode() })
    }

    @Test
    fun offlineReplicaMergeIsIdempotentAcrossGroups() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val first = MeshMembershipEvent.create(identity, group, 1, MeshMembershipEvent.JOIN)
        val otherGroup = "c".repeat(64)
        val other = MeshMembershipEvent.create(identity, otherGroup, 1, MeshMembershipEvent.JOIN)
        assertEquals(2, store.merge(listOf(first, other)))
        assertEquals(1, store.events(group).size)
        assertEquals(1, store.events(otherGroup).size)
        assertEquals(0, store.merge(listOf(first, other)))
    }
}
