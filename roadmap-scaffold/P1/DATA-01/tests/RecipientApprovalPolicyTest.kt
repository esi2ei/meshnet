package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class RecipientApprovalPolicyTest {
    @Test fun requiresFreshRecipientSignatureBoundToDeviceAndFile() {
        val now = 20_000L
        val recipient = "d".repeat(64)
        val unsigned = RecipientApproval(
            "a".repeat(64), "b".repeat(64), "c".repeat(64), recipient,
            "e".repeat(64), now - 100, now + 10_000, "nonce_0123456789", byteArrayOf(0)
        )
        val approval = unsigned.copy(signature = MessageDigest.getInstance("SHA-256").digest(unsigned.canonicalPayload()))
        val verifier = RecipientApprovalVerifier { signer, payload, signature ->
            signer == recipient && signature.contentEquals(MessageDigest.getInstance("SHA-256").digest(payload))
        }
        assertTrue(RecipientApprovalPolicy.accepts(approval, now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(recipientId = "f".repeat(64)), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(fileId = "f".repeat(64)), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(groupId = "f".repeat(64)), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(recipientKeyFingerprint = "f".repeat(64)), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(expiresAt = now), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval.copy(signature = ByteArray(0)), now, verifier))
        assertFalse(RecipientApprovalPolicy.accepts(approval, now, RecipientApprovalVerifier { _, _, _ -> false }))
    }

    @Test fun rejectsOverlongApprovalAndMalformedNonce() {
        val now = 20_000L
        val approval = RecipientApproval(
            "a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64),
            "e".repeat(64), now, now + RecipientApprovalPolicy.MAX_APPROVAL_LIFETIME_MS + 1,
            "short", byteArrayOf(1)
        )
        assertFalse(RecipientApprovalPolicy.accepts(approval, now, RecipientApprovalVerifier { _, _, _ -> true }))
    }
}
