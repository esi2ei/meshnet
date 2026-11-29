package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class SignedMemberReceiptCodecTest {
    private fun receipt(type: String = "DELIVERED", signature: ByteArray = ByteArray(64) { (it + 1).toByte() }): SignedMemberReceipt {
        val group = RoadmapPrimitives.sha256("receipt-group".toByteArray())
        val message = "message_001"
        val member = "member_01"
        val snapshot = RoadmapPrimitives.sha256("snapshot".toByteArray())
        val id = RoadmapPrimitives.sha256("meshnet-receipt-id-v7|$group|$message|$member|$type|$snapshot".toByteArray()).take(48)
        return SignedMemberReceipt(group, message, snapshot, member, "M".repeat(90), id, type, System.currentTimeMillis(), signature)
    }

    @Test fun signedReceiptEnvelopeRoundTripsAndRetainsCanonicalPayload() {
        val value = receipt()
        val encoded = SignedMemberReceiptCodec.encode(value)
        val decoded = requireNotNull(SignedMemberReceiptCodec.decode(encoded))
        assertArrayEquals(value.canonicalPayload(), decoded.canonicalPayload())
        assertArrayEquals(value.signature, decoded.signature)
        assertEquals(value.receiptId, decoded.receiptId)
    }

    @Test fun invalidDeterministicReceiptIdAndTruncatedSignatureAreRejected() {
        val good = receipt()
        assertFalse(runCatching { SignedMemberReceiptCodec.encode(good.copy(receiptId = "a".repeat(48))) }.isSuccess)
        assertFalse(runCatching { SignedMemberReceiptCodec.encode(good.copy(signature = byteArrayOf(1, 2, 3))) }.isSuccess)
    }
}
