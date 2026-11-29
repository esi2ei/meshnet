package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class GroupMessageEnqueuerTest {
    private fun digestBytes(value: ByteArray): ByteArray = RoadmapPrimitives.sha256(value)
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun frameBuilderReceivesTheSingleSnapshotThatIsAtomicallyEnqueued() {
        val now = System.currentTimeMillis()
        val group = RoadmapPrimitives.sha256("group".toByteArray())
        val senderKey = "A".repeat(90)
        val receiverKey = "B".repeat(90)
        val projection = MembershipProjection(group, 1, true, false, now, listOf(
            MembershipMember("sender_01", senderKey, now - 100),
            MembershipMember("receiver_01", receiverKey, now - 90)
        ))
        val signer = GroupSnapshotSigner { _, payload -> digestBytes(payload) }
        val snapshotVerifier = GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(digestBytes(payload)) }
        val frameVerifier = V7OriginVerifier { frame -> frame.signature.contentEquals(digestBytes(frame.signatureTranscript())) }
        val provider = GroupSnapshotProvider(signer, { now })
        var saved: GroupOutboundRecord? = null
        val outbox = object : AtomicGroupOutbox {
            override fun enqueue(record: GroupOutboundRecord): Boolean { saved = record; return true }
        }
        val enqueuer = GroupMessageEnqueuer(provider, frameVerifier, snapshotVerifier, outbox)
        var builderSnapshot: ImmutableGroupSnapshot? = null
        val frame = enqueuer.enqueue("message_001", "sender_01", projection) { snapshot ->
            builderSnapshot = snapshot
            val unsigned = ProtocolV7Frame(
                "message_001", group, "sender_01", senderKey, snapshot.digest,
                RoadmapPrimitives.sha256("body".toByteArray()), now, now + 60_000,
                ByteArray(12), ByteArray(17), 8, listOf("sender_01"), ByteArray(32)
            )
            unsigned.copy(signature = digestBytes(unsigned.signatureTranscript()))
        }
        assertNotNull(frame)
        assertSame(builderSnapshot, saved?.snapshot)
        assertEquals(builderSnapshot?.digest, saved?.frame?.snapshotDigest)
        assertEquals("message_001", saved?.snapshot?.messageId)
    }

    @Test fun invalidSnapshotSignaturePreventsAnyOutboxWrite() {
        val now = System.currentTimeMillis()
        val group = RoadmapPrimitives.sha256("group".toByteArray())
        val projection = MembershipProjection(group, 1, true, false, now, listOf(
            MembershipMember("sender_01", "A".repeat(90), now - 10),
            MembershipMember("receiver_01", "B".repeat(90), now - 9)
        ))
        var writes = 0
        val outbox = object : AtomicGroupOutbox { override fun enqueue(record: GroupOutboundRecord): Boolean { writes++; return true } }
        val provider = GroupSnapshotProvider(GroupSnapshotSigner { _, _ -> ByteArray(64) { 7 } }, { now })
        val enqueuer = GroupMessageEnqueuer(provider, V7OriginVerifier { true }, GroupSnapshotSignatureVerifier { _,_,_,_,_ -> false }, outbox)
        assertNull(enqueuer.enqueue("message_002", "sender_01", projection) { null })
        assertEquals(0, writes)
    }
}
