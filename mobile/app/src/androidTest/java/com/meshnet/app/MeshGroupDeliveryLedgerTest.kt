package com.meshnet.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MeshGroupDeliveryLedgerTest {
    private lateinit var ledger: MeshGroupDeliveryLedger
    private val group = "d".repeat(64)
    private lateinit var sender: MeshDeviceIdentity
    private lateinit var memberA: MeshDeviceIdentity
    private lateinit var memberB: MeshDeviceIdentity
    private lateinit var snapshot: MeshGroupDeliverySnapshot

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-outbox.db")
        context.deleteDatabase("meshnet-group-delivery.db")
        ledger = MeshGroupDeliveryLedger(context)
        sender = MeshDeviceIdentity.generateEphemeral()
        memberA = MeshDeviceIdentity.generateEphemeral()
        memberB = MeshDeviceIdentity.generateEphemeral()
        snapshot = MeshGroupDeliverySnapshot.create(
            sender,
            "message_snapshot_001",
            group,
            listOf(
                MeshMembershipEvent.create(memberA, group, 1, MeshMembershipEvent.JOIN),
                MeshMembershipEvent.create(memberB, group, 1, MeshMembershipEvent.JOIN),
                MeshMembershipEvent.create(sender, group, 1, MeshMembershipEvent.JOIN)
            ),
            createdAt = System.currentTimeMillis()
        )
        assertTrue(ledger.createSnapshot(snapshot))
    }

    @After
    fun tearDown() {
        ledger.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-outbox.db")
        context.deleteDatabase("meshnet-group-delivery.db")
    }

    @Test
    fun snapshotIsSignedImmutableAndIdempotent() {
        assertTrue(snapshot.verify())
        assertFalse(ledger.createSnapshot(snapshot))
        val changed = snapshot.copy(recipients = snapshot.recipients.drop(1))
        assertFalse(changed.verify())
        assertNotNull(ledger.snapshot(snapshot.messageId))
    }

    @Test
    fun oneMemberReceiptDoesNotCompleteTwoMemberDelivery() {
        val receipt = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        assertTrue(ledger.recordReceipt(receipt))
        assertEquals(1 to 2, ledger.progress(snapshot.messageId))
        assertFalse(ledger.allDelivered(snapshot.messageId))
    }

    @Test
    fun allSnapshotMembersMustProvideDeliveredOrReadReceipt() {
        assertTrue(ledger.recordReceipt(
            MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        ))
        assertTrue(ledger.recordReceipt(
            MeshMemberDeliveryReceipt.create(memberB, snapshot, MeshMemberDeliveryReceipt.READ)
        ))
        assertTrue(ledger.allDelivered(snapshot.messageId))
    }

    @Test
    fun acceptedReceiptDoesNotCountAsDeliveredAndReadIsMonotonic() {
        val accepted = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.ACCEPTED)
        val delivered = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        assertTrue(ledger.recordReceipt(accepted))
        assertFalse(ledger.allDelivered(snapshot.messageId))
        assertTrue(ledger.recordReceipt(delivered))
        assertEquals(1 to 2, ledger.progress(snapshot.messageId))
        assertEquals(2, ledger.receiptCount(snapshot.messageId))
    }

    @Test
    fun duplicateReceiptIsIdempotentAndReceiptIdEquivocationRejected() {
        val receipt = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        assertTrue(ledger.recordReceipt(receipt))
        assertFalse(ledger.recordReceipt(receipt))
        val unsignedEquivocation = receipt.copy(type = MeshMemberDeliveryReceipt.READ, signature = "")
        val equivocation = unsignedEquivocation.copy(
            signature = memberA.signDetached("meshnet.group.receipt.v1", unsignedEquivocation.canonicalPayload())
        )
        assertTrue(equivocation.verify())
        assertTrue(runCatching { ledger.recordReceipt(equivocation) }.isFailure)
        assertEquals(1, ledger.receiptCount(snapshot.messageId))
    }

    @Test
    fun nonRecipientAndWrongSnapshotReceiptsAreRejected() {
        val outsider = MeshDeviceIdentity.generateEphemeral()
        val unsignedOutsider = MeshMemberDeliveryReceipt(
            snapshot.messageId, group, outsider.nodeId, outsider.publicKey,
            snapshot.digest, "outsider_receipt_01", MeshMemberDeliveryReceipt.DELIVERED,
            System.currentTimeMillis(), ""
        )
        val notInSnapshot = unsignedOutsider.copy(
            signature = outsider.signDetached("meshnet.group.receipt.v1", unsignedOutsider.canonicalPayload())
        )
        assertTrue(notInSnapshot.verify())
        assertFalse(ledger.recordReceipt(notInSnapshot))
        val unsignedWrongSnapshot = MeshMemberDeliveryReceipt.create(
            memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED
        ).copy(snapshotDigest = "e".repeat(64), signature = "")
        val wrongSnapshot = unsignedWrongSnapshot.copy(
            signature = memberA.signDetached("meshnet.group.receipt.v1", unsignedWrongSnapshot.canonicalPayload())
        )
        assertTrue(wrongSnapshot.verify())
        assertFalse(ledger.recordReceipt(wrongSnapshot))
    }

    @Test
    fun tamperedReceiptFieldsFailSignatureVerification() {
        val receipt = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        assertFalse(receipt.copy(messageId = "another_message").verify())
        assertFalse(receipt.copy(memberId = memberB.nodeId).verify())
        assertFalse(receipt.copy(groupId = "f".repeat(64)).verify())
    }

    @Test
    fun snapshotAndReceiptLedgerSurviveDatabaseRestart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receipt = MeshMemberDeliveryReceipt.create(memberA, snapshot, MeshMemberDeliveryReceipt.DELIVERED)
        assertTrue(ledger.recordReceipt(receipt))
        ledger.close()
        ledger = MeshGroupDeliveryLedger(context)
        assertNotNull(ledger.snapshot(snapshot.messageId))
        assertEquals(1 to 2, ledger.progress(snapshot.messageId))
        assertEquals(1, ledger.receiptCount(snapshot.messageId))
    }

    @Test
    fun membersJoiningAfterSnapshotAreNotAddedRetroactively() {
        val lateMember = MeshDeviceIdentity.generateEphemeral()
        val lateJoin = MeshMembershipEvent.create(lateMember, group, 1, MeshMembershipEvent.JOIN)
        assertTrue(lateJoin.verify())
        val persisted = ledger.snapshot(snapshot.messageId) ?: error("Missing snapshot")
        assertEquals(2, persisted.recipients.size)
        assertFalse(persisted.recipients.any { it.memberId == lateMember.nodeId })
    }

    @Test
    fun snapshotRejectsForgedMembershipEvent() {
        val valid = MeshMembershipEvent.create(memberA, group, 1, MeshMembershipEvent.JOIN)
        val forged = valid.copy(memberId = memberB.nodeId)
        val result = runCatching {
            MeshGroupDeliverySnapshot.create(
                sender, "message_snapshot_003", group,
                listOf(forged, MeshMembershipEvent.create(memberB, group, 1, MeshMembershipEvent.JOIN))
            )
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun incompleteOrConflictedRosterCannotBeSnapshotted() {
        val invalid = listOf(
            MeshMembershipEvent.create(memberA, group, 1, MeshMembershipEvent.JOIN),
            MeshMembershipEvent.create(memberB, group, 1, MeshMembershipEvent.JOIN),
            MeshMembershipEvent.create(memberB, group, 3, MeshMembershipEvent.LEAVE)
        )
        val result = runCatching {
            MeshGroupDeliverySnapshot.create(sender, "message_snapshot_002", group, invalid)
        }
        assertTrue(result.isFailure)
    }

    private fun freshSnapshot(messageId: String): MeshGroupDeliverySnapshot =
        MeshGroupDeliverySnapshot.create(
            sender, messageId, group,
            listOf(
                MeshMembershipEvent.create(memberA, group, 1, MeshMembershipEvent.JOIN),
                MeshMembershipEvent.create(memberB, group, 1, MeshMembershipEvent.JOIN),
                MeshMembershipEvent.create(sender, group, 1, MeshMembershipEvent.JOIN)
            )
        )

    private fun groupFrame(messageId: String) = MeshFrame(
        id = messageId,
        origin = sender.nodeId,
        ttl = MeshFrame.MAX_TTL,
        hops = listOf(sender.nodeId),
        nonce = "nonce",
        ciphertext = "ciphertext",
        kind = MeshFrame.KIND_MESSAGE
    ).encode()

    @Test
    fun messageSnapshotAndRecipientsCommitAtomicallyAndSurviveRestart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queue = MeshQueueStore(context)
        val pendingSnapshot = freshSnapshot("atomic_message_01")

        assertTrue(queue.enqueueGroupMessage(groupFrame(pendingSnapshot.messageId), pendingSnapshot))
        assertEquals(1, queue.pending().size)
        assertNotNull(ledger.snapshot(pendingSnapshot.messageId))
        assertEquals(0 to 2, ledger.progress(pendingSnapshot.messageId))

        queue.close()
        ledger.close()
        ledger = MeshGroupDeliveryLedger(context)
        assertNotNull(ledger.snapshot(pendingSnapshot.messageId))
        assertEquals(0 to 2, ledger.progress(pendingSnapshot.messageId))
    }

    @Test
    fun recipientInsertFailureRollsBackOutboxSnapshotAndAllRecipients() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queue = MeshQueueStore(context)
        val pendingSnapshot = freshSnapshot("atomic_rollback_01")
        queue.writableDatabase.execSQL(
            """CREATE TRIGGER fail_delivery_recipient BEFORE INSERT ON delivery_recipients
               BEGIN SELECT RAISE(ABORT, 'injected recipient write failure'); END"""
        )

        val result = runCatching {
            queue.enqueueGroupMessage(groupFrame(pendingSnapshot.messageId), pendingSnapshot)
        }
        assertTrue("Injected failure must abort the transaction", result.isFailure)
        queue.writableDatabase.execSQL("DROP TRIGGER fail_delivery_recipient")
        assertTrue(queue.pending().isEmpty())
        assertTrue(ledger.snapshot(pendingSnapshot.messageId) == null)
        assertEquals(0 to 0, ledger.progress(pendingSnapshot.messageId))
        queue.close()
    }

    @Test
    fun legacyDeliveryDatabaseIsCopiedWithoutDeletingSourceAndCanRestart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ledger.close()
        context.deleteDatabase("meshnet-outbox.db")
        context.deleteDatabase("meshnet-group-delivery.db")

        val legacySnapshot = freshSnapshot("legacy_delivery_01")
        val legacyReceipt = MeshMemberDeliveryReceipt.create(
            memberA, legacySnapshot, MeshMemberDeliveryReceipt.DELIVERED
        )
        val legacy = context.openOrCreateDatabase("meshnet-group-delivery.db", Context.MODE_PRIVATE, null)
        legacy.execSQL("""CREATE TABLE delivery_snapshots (
            message_id TEXT PRIMARY KEY NOT NULL, group_id TEXT NOT NULL,
            snapshot_digest TEXT NOT NULL, encoded TEXT NOT NULL, created_at INTEGER NOT NULL)""")
        legacy.execSQL("""CREATE TABLE delivery_recipients (
            message_id TEXT NOT NULL, member_id TEXT NOT NULL, expected_public_key TEXT NOT NULL,
            highest_receipt_type TEXT, highest_receipt_at INTEGER,
            PRIMARY KEY(message_id, member_id))""")
        legacy.execSQL("""CREATE TABLE delivery_receipt_events (
            message_id TEXT NOT NULL, member_id TEXT NOT NULL, receipt_id TEXT NOT NULL,
            encoded TEXT NOT NULL, received_at INTEGER NOT NULL,
            PRIMARY KEY(message_id, member_id, receipt_id))""")
        legacy.execSQL("CREATE INDEX delivery_receipts_message ON delivery_receipt_events(message_id)")
        legacy.insertOrThrow("delivery_snapshots", null, android.content.ContentValues().apply {
            put("message_id", legacySnapshot.messageId)
            put("group_id", legacySnapshot.groupId)
            put("snapshot_digest", legacySnapshot.digest)
            put("encoded", legacySnapshot.encode())
            put("created_at", legacySnapshot.createdAt)
        })
        legacySnapshot.recipients.forEach { recipient ->
            val isDelivered = recipient.memberId == memberA.nodeId
            legacy.insertOrThrow("delivery_recipients", null, android.content.ContentValues().apply {
                put("message_id", legacySnapshot.messageId)
                put("member_id", recipient.memberId)
                put("expected_public_key", recipient.publicKey)
                if (isDelivered) {
                    put("highest_receipt_type", MeshMemberDeliveryReceipt.DELIVERED)
                    put("highest_receipt_at", legacyReceipt.createdAt)
                }
            })
        }
        legacy.insertOrThrow("delivery_receipt_events", null, android.content.ContentValues().apply {
            put("message_id", legacyReceipt.messageId)
            put("member_id", legacyReceipt.memberId)
            put("receipt_id", legacyReceipt.receiptId)
            put("encoded", legacyReceipt.encode())
            put("received_at", System.currentTimeMillis())
        })
        legacy.version = 1
        legacy.close()

        ledger = MeshGroupDeliveryLedger(context)
        assertNotNull(ledger.snapshot(legacySnapshot.messageId))
        assertEquals(1 to 2, ledger.progress(legacySnapshot.messageId))
        assertEquals(1, ledger.receiptCount(legacySnapshot.messageId))
        assertTrue("Migration must preserve the source database for recovery/export",
            context.getDatabasePath("meshnet-group-delivery.db").isFile)

        ledger.close()
        ledger = MeshGroupDeliveryLedger(context)
        assertNotNull(ledger.snapshot(legacySnapshot.messageId))
        assertEquals(1 to 2, ledger.progress(legacySnapshot.messageId))
        assertEquals(1, ledger.receiptCount(legacySnapshot.messageId))
    }

}
