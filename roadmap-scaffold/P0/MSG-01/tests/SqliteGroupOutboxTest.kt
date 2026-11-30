package com.meshnet.app.roadmap

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.meshnet.app.MeshQueueStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SqliteGroupOutboxTest {
    private lateinit var context: Context
    private lateinit var store: MeshQueueStore
    private lateinit var outbox: SqliteAtomicGroupOutbox
    private lateinit var record: GroupOutboundRecord
    private val now = System.currentTimeMillis()
    private val groupId = RoadmapPrimitives.sha256("sqlite-outbox-group".toByteArray())
    private val senderKey = "A".repeat(90)
    private val memberOneKey = "B".repeat(90)
    private val memberTwoKey = "C".repeat(90)

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("meshnet-outbox.db")
        store = MeshQueueStore(context)
        val testSnapshotVerifier = GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(testDigestBytes(payload)) }
        val testFrameVerifier = V7OriginVerifier { frame -> frame.signature.contentEquals(testDigestBytes(frame.signatureTranscript())) }
        outbox = SqliteAtomicGroupOutbox(store, testSnapshotVerifier, testFrameVerifier) { now }
        val projection = MembershipProjection(groupId, 4, true, false, now, listOf(
            MembershipMember("sender_01", senderKey, now - 1000),
            MembershipMember("member_01", memberOneKey, now - 900),
            MembershipMember("member_02", memberTwoKey, now - 800)
        ))
        val provider = GroupSnapshotProvider(GroupSnapshotSigner { _, payload -> testDigestBytes(payload) }, { now })
        val messageId = "group_message_001"
        val snapshot = requireNotNull(provider.create(messageId, "sender_01", projection))
        val frame = ProtocolV7Frame(
            messageId, groupId, "sender_01", senderKey, snapshot.digest,
            RoadmapPrimitives.sha256("payload".toByteArray()), now, now + 60_000,
            ByteArray(12) { it.toByte() }, ByteArray(32) { it.toByte() }, 8,
            listOf("sender_01"), ByteArray(32)
        )
        record = GroupOutboundRecord(frame.copy(signature = testDigestBytes(frame.signatureTranscript())), snapshot)
    }

    @After fun tearDown() {
        store.close()
        context.deleteDatabase("meshnet-outbox.db")
    }

    @Test fun frameSnapshotAndRecipientsCommitAtomicallyAndCanBeReadAfterRestart() {
        assertTrue(outbox.enqueue(record))
        assertEquals(1, outbox.pending().size)
        assertEquals(record.snapshot.digest, outbox.pending().single().snapshot.digest)
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_OPEN, outbox.status(record.frame.messageId))
        store.close()
        store = MeshQueueStore(context)
        val testSnapshotVerifier = GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(testDigestBytes(payload)) }
        val testFrameVerifier = V7OriginVerifier { frame -> frame.signature.contentEquals(testDigestBytes(frame.signatureTranscript())) }
        outbox = SqliteAtomicGroupOutbox(store, testSnapshotVerifier, testFrameVerifier) { now + 2 }
        val restored = outbox.pending().single()
        assertEquals(record.frame.messageId, restored.frame.messageId)
        assertEquals(2, restored.snapshot.recipients.size)
    }

    @Test fun recipientInsertFailureRollsBackFrameSnapshotAndAllRecipientRows() {
        store.writableDatabase.execSQL("""CREATE TRIGGER fail_v7_recipient BEFORE INSERT ON v7_group_recipients BEGIN SELECT RAISE(ABORT, 'injected recipient insert failure'); END""")
        assertFalse(outbox.enqueue(record))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_outbox"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_recipients"))
    }

    @Test fun messageIdCannotBeReboundToDifferentFrameOrSnapshot() {
        assertTrue(outbox.enqueue(record))
        val altered = record.copy(frame = record.frame.copy(payloadHash = RoadmapPrimitives.sha256("different".toByteArray())))
        assertFalse(outbox.enqueue(altered))
        assertEquals(1, scalar("SELECT COUNT(*) FROM v7_group_outbox"))
    }

    @Test fun onlyVerifiedPerMemberProgressCanCompleteTheGroupOutbox() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        val receipts = SqliteMemberReceiptStore(store)
        val digestA = RoadmapPrimitives.sha256("receipt-a".toByteArray())
        val digestB = RoadmapPrimitives.sha256("receipt-b".toByteArray())
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance("receipt_001", digestA, groupId, record.frame.messageId, "member_01", "DELIVERED"))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_OPEN, outbox.status(record.frame.messageId))
        val partial = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.PARTIAL, partial.state)
        assertEquals(1, partial.deliveredRecipients)
        assertEquals(2, partial.totalRecipients)
        assertTrue(partial.truthfulLabel().contains("1 of 2"))
        assertEquals(ReceiptStateCommit.DUPLICATE, receipts.recordAndAdvance("receipt_001", digestA, groupId, record.frame.messageId, "member_01", "DELIVERED"))
        assertEquals(ReceiptStateCommit.EQUIVOCATION, receipts.recordAndAdvance("receipt_001", digestB, groupId, record.frame.messageId, "member_01", "DELIVERED"))
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance("receipt_002", digestB, groupId, record.frame.messageId, "member_02", "DELIVERED"))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_COMPLETE, outbox.status(record.frame.messageId))
        assertEquals("DELIVERED", receipts.progress(groupId, record.frame.messageId, "member_02"))
        val progress = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.DELIVERED_TO_SNAPSHOT, progress.state)
        assertEquals(2, progress.totalRecipients)
        assertEquals(2, progress.deliveredRecipients)
    }

    @Test fun expiryRetainsPartialDeliveryEvidenceWithoutClaimingCompleteDelivery() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        val receipts = SqliteMemberReceiptStore(store)
        val digest = RoadmapPrimitives.sha256("expired-partial-receipt".toByteArray())
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance(
            "receipt_expired_01", digest, groupId, record.frame.messageId, "member_01", "DELIVERED"
        ))
        val afterExpiry = SqliteAtomicGroupOutbox(store,
            GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(testDigestBytes(payload)) },
            V7OriginVerifier { frame -> frame.signature.contentEquals(testDigestBytes(frame.signatureTranscript())) }
        ) { now + 61_000 }
        val progress = afterExpiry.deliveryProgress(groupId).single()
        assertEquals(SqliteAtomicGroupOutbox.STATUS_EXPIRED, afterExpiry.status(record.frame.messageId))
        assertEquals(GroupDeliveryState.EXPIRED, progress.state)
        assertEquals(1, progress.deliveredRecipients)
        assertEquals(2, progress.totalRecipients)
        assertTrue(progress.truthfulLabel().contains("Expired after partial delivery"))
    }

    @Test fun cancelBeforeDispatchIsTerminalAndNeverReportedAsDelivered() {
        assertTrue(outbox.enqueue(record))
        val queued = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.QUEUED, queued.state)
        assertEquals(2, queued.totalRecipients)
        assertEquals(0, queued.deliveredRecipients)

        assertTrue(outbox.cancel(groupId, record.frame.messageId, now + 2))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_CANCELLED, outbox.status(record.frame.messageId))
        assertEquals(
            GroupDeliveryState.CANCELLED,
            outbox.deliveryProgress(groupId).single().state
        )
        assertTrue(outbox.pending().isEmpty())
        assertEquals(
            "A pending-queue read must not prune a fresh cancelled history row",
            1,
            scalar("SELECT COUNT(*) FROM v7_group_outbox WHERE message_id = 'group_message_001' AND status = 'CANCELLED'")
        )
        val cancelled = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.CANCELLED, cancelled.state)
        assertEquals(0, cancelled.deliveredRecipients)
        assertTrue(cancelled.truthfulLabel().contains("no delivery receipt confirmed"))
        assertFalse(outbox.cancel(groupId, record.frame.messageId, now + 3))
    }

    @Test fun cancellationCannotRaceAnAlreadyClaimedDispatch() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        assertFalse(outbox.cancel(groupId, record.frame.messageId, now + 2))
        val progress = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.SENDING, progress.state)
        assertEquals(1, progress.attempts)
        assertEquals(SqliteAtomicGroupOutbox.STATUS_OPEN, outbox.status(record.frame.messageId))
    }

    @Test fun unknownMemberAndProgressRegressionAreRejected() {
        assertTrue(outbox.enqueue(record))
        val receipts = SqliteMemberReceiptStore(store)
        assertEquals(ReceiptStateCommit.PERSISTENCE_FAILED, receipts.recordAndAdvance("receipt_003", RoadmapPrimitives.sha256("x".toByteArray()), groupId, record.frame.messageId, "intruder_01", "DELIVERED"))
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance("receipt_004", RoadmapPrimitives.sha256("y".toByteArray()), groupId, record.frame.messageId, "member_01", "READ"))
        assertEquals(ReceiptStateCommit.REGRESSION, receipts.recordAndAdvance("receipt_005", RoadmapPrimitives.sha256("z".toByteArray()), groupId, record.frame.messageId, "member_01", "DELIVERED"))
    }

    @Test fun expiredPartialDeliveryEvidenceIsNeverPrunedByTerminalRetentionCleanup() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        val receipts = SqliteMemberReceiptStore(store)
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance(
            "receipt_partial_retention", RoadmapPrimitives.sha256("partial-retention".toByteArray()),
            groupId, record.frame.messageId, "member_01", "DELIVERED"
        ))

        // The 90-day cleanup runs during a pending-queue read. Expiry is terminal for dispatch,
        // but the partial recipient evidence must remain available for reconciliation/export.
        val retentionTime = now + 91L * 24 * 60 * 60 * 1000
        assertTrue(outbox.pendingReady(16, retentionTime, 0).isEmpty())
        assertEquals(SqliteAtomicGroupOutbox.STATUS_EXPIRED, outbox.status(record.frame.messageId))
        assertEquals(1, scalar("SELECT COUNT(*) FROM v7_group_outbox WHERE message_id = 'group_message_001'"))
        assertEquals(2, scalar("SELECT COUNT(*) FROM v7_group_recipients WHERE message_id = 'group_message_001'"))
        assertEquals(1, scalar("SELECT COUNT(*) FROM v7_group_receipt_events WHERE message_id = 'group_message_001'"))
        val progress = outbox.deliveryProgress(groupId).single()
        assertEquals(GroupDeliveryState.EXPIRED, progress.state)
        assertEquals(1, progress.deliveredRecipients)
        assertEquals(2, progress.totalRecipients)
    }

    @Test fun quarantinedGroupDeliveryEvidenceIsNeverPrunedByTerminalRetentionCleanup() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        val receipts = SqliteMemberReceiptStore(store)
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance(
            "receipt_quarantine_retention", RoadmapPrimitives.sha256("quarantine-retention".toByteArray()),
            groupId, record.frame.messageId, "member_01", "DELIVERED"
        ))
        store.writableDatabase.execSQL(
            "UPDATE v7_group_outbox SET status = 'QUARANTINED' WHERE message_id = ?",
            arrayOf(record.frame.messageId)
        )

        val retentionTime = now + 91L * 24 * 60 * 60 * 1000
        assertTrue(outbox.pendingReady(16, retentionTime, 0).isEmpty())
        assertEquals(SqliteAtomicGroupOutbox.STATUS_QUARANTINED, outbox.status(record.frame.messageId))
        assertEquals(1, scalar("SELECT COUNT(*) FROM v7_group_outbox WHERE message_id = 'group_message_001'"))
        assertEquals(2, scalar("SELECT COUNT(*) FROM v7_group_recipients WHERE message_id = 'group_message_001'"))
        assertEquals(1, scalar("SELECT COUNT(*) FROM v7_group_receipt_events WHERE message_id = 'group_message_001'"))
    }

    @Test fun fullyDeliveredGroupEvidenceRemainsEligibleForNinetyDayRetention() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.noteDispatchAttempt(record.frame.messageId, now + 1))
        val receipts = SqliteMemberReceiptStore(store)
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance(
            "receipt_complete_a", RoadmapPrimitives.sha256("complete-a".toByteArray()),
            groupId, record.frame.messageId, "member_01", "DELIVERED"
        ))
        assertEquals(ReceiptStateCommit.ACCEPTED, receipts.recordAndAdvance(
            "receipt_complete_b", RoadmapPrimitives.sha256("complete-b".toByteArray()),
            groupId, record.frame.messageId, "member_02", "READ"
        ))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_COMPLETE, outbox.status(record.frame.messageId))

        assertTrue(outbox.pendingReady(16, now + 91L * 24 * 60 * 60 * 1000, 0).isEmpty())
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_outbox WHERE message_id = 'group_message_001'"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_recipients WHERE message_id = 'group_message_001'"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_receipt_events WHERE message_id = 'group_message_001'"))
    }

    @Test fun preDispatchCancelledGroupEvidenceRemainsEligibleForNinetyDayRetention() {
        assertTrue(outbox.enqueue(record))
        assertTrue(outbox.cancel(groupId, record.frame.messageId, now + 2))
        assertEquals(SqliteAtomicGroupOutbox.STATUS_CANCELLED, outbox.status(record.frame.messageId))

        // Cancellation is only allowed before the first dispatch attempt. Its evidence is
        // therefore eligible for the same 90-day terminal retention policy as COMPLETE rows.
        assertTrue(outbox.pendingReady(16, now + 91L * 24 * 60 * 60 * 1000, 0).isEmpty())
        assertNull(outbox.status(record.frame.messageId))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_outbox WHERE message_id = 'group_message_001'"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_recipients WHERE message_id = 'group_message_001'"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_receipt_events WHERE message_id = 'group_message_001'"))
    }

    private fun testDigestBytes(bytes: ByteArray): ByteArray = RoadmapPrimitives.sha256(bytes).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun scalar(sql: String): Int = store.readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else -1 }
}
