package com.meshnet.app.roadmap

/** Recipient-signed acknowledgement binds consent to one file, group, owner and device key. */
data class RecipientApproval(
    val fileId: String,
    val groupId: String,
    val ownerId: String,
    val recipientId: String,
    val recipientKeyFingerprint: String,
    val approvedAt: Long,
    val expiresAt: Long,
    val nonce: String,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = buildString {
        append("meshnet-recipient-file-approval-v1\n")
        append(fileId).append('\n')
        append(groupId).append('\n')
        append(ownerId).append('\n')
        append(recipientId).append('\n')
        append(recipientKeyFingerprint).append('\n')
        append(approvedAt).append('\n')
        append(expiresAt).append('\n')
        append(nonce).append('\n')
    }.toByteArray(Charsets.UTF_8)
}

fun interface RecipientApprovalVerifier {
    /** Verify with the recipient device's trusted public key, not the owner's key. */
    fun verify(recipientId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

object RecipientApprovalPolicy {
    const val MAX_APPROVAL_LIFETIME_MS = 24L * 60 * 60 * 1000
    private const val MAX_CLOCK_SKEW_MS = 2L * 60 * 1000

    fun accepts(
        approval: RecipientApproval?,
        now: Long,
        verifier: RecipientApprovalVerifier
    ): Boolean {
        if (approval == null || now <= 0) return false
        if (!RoadmapPrimitives.isSha256(approval.fileId) ||
            !RoadmapPrimitives.isSha256(approval.groupId) ||
            !RoadmapPrimitives.isSha256(approval.ownerId) ||
            !RoadmapPrimitives.isSha256(approval.recipientId) ||
            !RoadmapPrimitives.isSha256(approval.recipientKeyFingerprint) ||
            !RoadmapPrimitives.isIdentifier(approval.nonce, 96) || approval.nonce.length < 16 ||
            approval.approvedAt <= 0 || approval.approvedAt > now + MAX_CLOCK_SKEW_MS ||
            approval.expiresAt <= now || approval.expiresAt <= approval.approvedAt ||
            approval.expiresAt - approval.approvedAt > MAX_APPROVAL_LIFETIME_MS ||
            approval.signature.isEmpty() || approval.signature.size > PrivateFileAuthorization.MAX_SIGNATURE_BYTES
        ) return false
        return runCatching {
            verifier.verify(approval.recipientId, approval.canonicalPayload(), approval.signature.copyOf())
        }.getOrDefault(false)
    }
}
