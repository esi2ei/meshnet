package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class GroupDeliveryPacketCodecTest {
    private fun digestBytes(bytes: ByteArray) = RoadmapPrimitives.sha256(bytes).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun frameAndSnapshotRoundTripAsOneVerifiedPacket() {
        val now = System.currentTimeMillis()
        val group = RoadmapPrimitives.sha256("packet-group".toByteArray())
        val senderKey = "A".repeat(90)
        val memberKey = "B".repeat(90)
        val snapshotSigner = GroupSnapshotSigner { _, payload -> digestBytes(payload) }
        val snapshotVerifier = GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(digestBytes(payload)) }
        val frameVerifier = V7OriginVerifier { frame -> frame.signature.contentEquals(digestBytes(frame.signatureTranscript())) }
        val projection = MembershipProjection(group, 1, true, false, now, listOf(
            MembershipMember("sender_01", senderKey, now - 100), MembershipMember("member_01", memberKey, now - 90)
        ))
        val snapshot = requireNotNull(GroupSnapshotProvider(snapshotSigner, now = { now }).create("message_01", "sender_01", projection))
        val unsigned = ProtocolV7Frame("message_01", group, "sender_01", senderKey, snapshot.digest,
            RoadmapPrimitives.sha256("x".toByteArray()), now, now + 60_000, ByteArray(12), ByteArray(17),
            8, listOf("sender_01"), ByteArray(32))
        val frame = unsigned.copy(signature = digestBytes(unsigned.signatureTranscript()))
        val packet = GroupDeliveryPacketCodec.encode(GroupOutboundRecord(frame, snapshot), now)
        val decoded = GroupDeliveryPacketCodec.decode(packet, frameVerifier, snapshotVerifier, now)
        assertNotNull(decoded)
        assertEquals(frame.messageId, decoded?.frame?.messageId)
        assertEquals(snapshot.digest, decoded?.snapshot?.digest)
    }

    @Test fun packetRejectsCrossBoundFrameAndSnapshot() {
        val now = System.currentTimeMillis()
        val group = RoadmapPrimitives.sha256("packet-group".toByteArray())
        val projection = MembershipProjection(group, 1, true, false, now, listOf(
            MembershipMember("sender_01", "A".repeat(90), now - 100), MembershipMember("member_01", "B".repeat(90), now - 90)
        ))
        val signer = GroupSnapshotSigner { _, payload -> digestBytes(payload) }
        val provider = GroupSnapshotProvider(signer, now = { now })
        val a = requireNotNull(provider.create("message_a", "sender_01", projection))
        val b = requireNotNull(provider.create("message_b", "sender_01", projection))
        val unsigned = ProtocolV7Frame("message_a", group, "sender_01", "A".repeat(90), a.digest,
            RoadmapPrimitives.sha256("x".toByteArray()), now, now + 60_000, ByteArray(12), ByteArray(17), 8,
            listOf("sender_01"), ByteArray(32))
        val frame = unsigned.copy(signature = digestBytes(unsigned.signatureTranscript()))
        assertFalse(runCatching { GroupDeliveryPacketCodec.encode(GroupOutboundRecord(frame, b), now) }.isSuccess)
        val verifier = GroupSnapshotSignatureVerifier { _, _, _, payload, signature -> signature.contentEquals(digestBytes(payload)) }
        val validPacket = GroupDeliveryPacketCodec.encode(GroupOutboundRecord(frame, a), now)
        assertNotNull(GroupDeliveryPacketCodec.decode(validPacket, V7OriginVerifier { true }, verifier, now))
    }
}
