package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class ProtocolV7FrameTest {
    private fun frame(): ProtocolV7Frame {
        val now = System.currentTimeMillis()
        return ProtocolV7Frame("msg_1", "a".repeat(64), "peer_a", "K".repeat(90), "b".repeat(64), "c".repeat(64),
            now, now + 24 * 60 * 60 * 1000L, ByteArray(12) { it.toByte() }, ByteArray(32) { 7 }, 7,
            listOf("peer_a", "peer_b"), ByteArray(70) { 1 })
    }
    @Test fun codecRoundTripsCanonicalFrame() {
        val f = frame()
        val decoded = ProtocolV7Frame.decode(f.encode())
        assertEquals(f.messageId, decoded.messageId); assertEquals(f.groupId, decoded.groupId)
        assertArrayEquals(f.signatureTranscript(), decoded.signatureTranscript())
    }
    @Test fun rejectsDuplicateRouteHop() {
        assertFalse(frame().copy(hops = listOf("peer_a", "peer_a"), ttl = 7).validate())
    }
    @Test fun expiredOrDirectedFrameCannotUseGroupBroadcastCodec() {
        val f = frame()
        assertFalse(f.copy(expiresAt = f.createdAt).validate())
        assertFalse(f.copy(destination = "peer_b").validate())
    }
    @Test fun v6AckNeverCompletesReliableGroupDelivery() {
        assertFalse(V6Interoperability.genericAckCanRetireBroadcast())
    }
}
