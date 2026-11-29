package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Test

class DoubleSpendReconciliationTest {
    @Test
    fun sameNonceWithDifferentRecipientIsConflictingSpend() {
        val now = 1_800_000_000_000L
        val common = SpendClaim(
            nonce = "voucher_nonce_01",
            walletId = "a".repeat(64),
            amount = 125L,
            createdAt = now,
            signatureVerified = false,
            signature = ByteArray(64) { 1 },
            recipientId = "b".repeat(64),
            asset = "MESH-LOCAL-UNIT",
            signedPayload = byteArrayOf(1)
        )
        val conflicting = common.copy(recipientId = "c".repeat(64))
        val result = DoubleSpendReconciliation().resolveVerified(
            claims = listOf(common, conflicting),
            now = now,
            maxClaimAgeMs = Long.MAX_VALUE,
            verifier = SpendClaimSignatureVerifier { _, _, _ -> true }
        )
        assertEquals(1, result.size)
        assertEquals(SpendClaimStatus.CONFLICTING_SPEND, result.single().status)
    }

    @Test
    fun identicalNonceAndDestinationIsClassifiedAsLocalReplay() {
        val now = 1_800_000_000_000L
        val claim = SpendClaim(
            nonce = "voucher_nonce_02",
            walletId = "a".repeat(64),
            amount = 125L,
            createdAt = now,
            signatureVerified = false,
            signature = ByteArray(64) { 2 },
            recipientId = "b".repeat(64),
            asset = "MESH-LOCAL-UNIT",
            signedPayload = byteArrayOf(2)
        )
        val result = DoubleSpendReconciliation().resolveVerified(
            claims = listOf(claim, claim.copy()),
            now = now,
            maxClaimAgeMs = Long.MAX_VALUE,
            verifier = SpendClaimSignatureVerifier { _, _, _ -> true }
        )
        assertEquals(SpendClaimStatus.DUPLICATE_REPLAY, result.single().status)
    }

    @Test
    fun farFutureTimestampCannotBypassClockSkewCheckThroughLongOverflow() {
        val now = 1_800_000_000_000L
        val claim = SpendClaim(
            nonce = "voucher_nonce_future",
            walletId = "a".repeat(64),
            amount = 125L,
            createdAt = Long.MAX_VALUE,
            signatureVerified = false,
            signature = ByteArray(64) { 3 },
            recipientId = "b".repeat(64),
            asset = "MESH-LOCAL-UNIT",
            signedPayload = byteArrayOf(3)
        )
        val result = DoubleSpendReconciliation().resolveVerified(
            claims = listOf(claim),
            now = now,
            maxClaimAgeMs = Long.MAX_VALUE,
            verifier = SpendClaimSignatureVerifier { _, _, _ -> true }
        )
        assertEquals(1, result.size)
        assertEquals(SpendClaimStatus.INVALID, result.single().status)
    }
}
