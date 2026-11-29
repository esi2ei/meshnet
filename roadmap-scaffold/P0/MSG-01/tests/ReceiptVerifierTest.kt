package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ReceiptVerifierTest {
    private fun snapshot(now: Long): ImmutableGroupSnapshot {
        val signer = GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() }
        val projection = MembershipProjection("a".repeat(64), 1, true, false, now,
            listOf(MembershipMember("sender", "K".repeat(90), 1), MembershipMember("member", "M".repeat(90), 1)))
        return GroupSnapshotProvider(signer, { now }).create("msg_1", "sender", projection)!!
    }

    @Test fun nonRecipientCannotSubmitReceiptForGroupMessage() {
        val now = System.currentTimeMillis()
        val snapshot = snapshot(now)
        val verifier = PerMemberReceiptVerifier(
            MemberReceiptSignatureVerifier { _, _, _, _, _ -> true },
            AtomicMemberReceiptStore { _, _, _, _, _, _ -> ReceiptStateCommit.ACCEPTED },
            GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> RoadmapPrimitives.constantTimeEquals(RoadmapPrimitives.sha256(payload).toByteArray(), signature) },
            { now }
        )
        val unsigned = SignedMemberReceipt(snapshot.groupId, snapshot.messageId, snapshot.digest, "outsider", "outsider-key", "receipt_1", "DELIVERED", now, byteArrayOf(1))
        assertEquals(MemberReceiptResult.REJECTED, verifier.verify(unsigned, snapshot, "outsider", "outsider-key"))
    }

    @Test fun receiptReplayEquivocationAndRegressionAreDistinguished() {
        val now = System.currentTimeMillis()
        val snapshot = snapshot(now)
        val dir = Files.createTempDirectory("meshnet-receipt-state").toFile()
        try {
            val state = FileReceiptStateStore(FileAtomicBlobPersistence(dir))
            val verifier = PerMemberReceiptVerifier(
                MemberReceiptSignatureVerifier { _, _, _, _, signature -> signature.contentEquals(ByteArray(64) { 9 }) },
                state,
                GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> RoadmapPrimitives.constantTimeEquals(RoadmapPrimitives.sha256(payload).toByteArray(), signature) },
                { now }
            )
            fun receiptId(type: String) = RoadmapPrimitives.sha256(
                "meshnet-receipt-id-v7|${snapshot.groupId}|${snapshot.messageId}|member|$type|${snapshot.digest}".toByteArray()
            ).take(48)
            val receipt = SignedMemberReceipt(snapshot.groupId, snapshot.messageId, snapshot.digest, "member", "M".repeat(90), receiptId("DELIVERED"), "DELIVERED", now, ByteArray(64) { 9 })
            assertEquals(MemberReceiptResult.ACCEPTED, verifier.verify(receipt, snapshot, "member", "M".repeat(90)))
            assertEquals("DELIVERED", state.progress(snapshot.groupId,snapshot.messageId,"member"))
            assertEquals(MemberReceiptResult.DUPLICATE, verifier.verify(receipt, snapshot, "member", "M".repeat(90)))
            // Same deterministic receipt ID with a different signed timestamp is an equivocation.
            val altered = receipt.copy(createdAt = now + 1L)
            assertEquals(MemberReceiptResult.EQUIVOCATION, verifier.verify(altered, snapshot, "member", "M".repeat(90)))
            val regression = receipt.copy(receiptId = receiptId("ACCEPTED"), type = "ACCEPTED")
            assertEquals(MemberReceiptResult.REJECTED, verifier.verify(regression, snapshot, "member", "M".repeat(90)))
            assertEquals("DELIVERED", state.progress(snapshot.groupId,snapshot.messageId,"member"))
        } finally { dir.deleteRecursively() }
    }
}
