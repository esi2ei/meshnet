package com.meshnet.app.roadmap


enum class MessageMutationKind { EDIT, DELETE, EXPIRE }

data class MessageMutation(
    val messageId: String,
    val actorId: String,
    val revision: Long,
    val kind: MessageMutationKind,
    val createdAt: Long,
    /** Legacy caller hint only; never trusted by applyVerified. */
    val signatureVerified: Boolean,
    val signature: ByteArray = byteArrayOf()
) {
    fun canonicalPayload(groupId: String): ByteArray = listOf(
        DOMAIN, groupId, messageId, actorId, revision.toString(), kind.name, createdAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.message.mutation.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            groupId: String,
            messageId: String,
            revision: Long,
            kind: MessageMutationKind,
            createdAt: Long
        ): MessageMutation {
            require(RoadmapPrimitives.isSha256(groupId) && RoadmapPrimitives.isIdentifier(messageId, 96) &&
                revision > 0L && createdAt > 0L && RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = MessageMutation(messageId, identity.nodeId, revision, kind, createdAt, false, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload(groupId)))
        }
    }
}

fun interface MessageMutationSignatureVerifier {
    fun verify(
        mutation: MessageMutation,
        messageAuthorId: String,
        groupId: String,
        canonicalPayload: ByteArray,
        signature: ByteArray
    ): Boolean
}

/** Policy for append-only message revisions, used by the signed control-plane mutation path. */
class MessageEditDeleteExpiry {
    /**
     * Compatibility/policy-only entry point. The boolean is not a cryptographic proof; it must
     * not be exposed as the production network API. Both edit and delete are author-only.
     */
    @Deprecated("Use applyVerified with the active device-key verifier")
    fun apply(
        currentRevision: Long,
        authorId: String,
        mutation: MessageMutation,
        now: Long,
        expiryAt: Long
    ): Long? = null

    /** Cryptographically gated entry point for the active signed control-plane mutation transport. */
    fun applyVerified(
        currentRevision: Long,
        authorId: String,
        groupId: String,
        mutation: MessageMutation,
        now: Long,
        expiryAt: Long,
        verifier: MessageMutationSignatureVerifier
    ): Long? {
        if (!RoadmapPrimitives.isSha256(groupId) || mutation.signature.size !in 8..128) return null
        if (mutation.kind != MessageMutationKind.EXPIRE && mutation.actorId != authorId) return null
        val canonical = mutation.canonicalPayload(groupId)
        val verified = runCatching {
            verifier.verify(mutation, authorId, groupId, canonical, mutation.signature)
        }.getOrDefault(false)
        return applyInternal(currentRevision, authorId, mutation, now, expiryAt, verified)
    }

    /** Expiry is derived from the immutable expiry timestamp; it is not an arbitrary peer command. */
    fun expiryRevision(currentRevision: Long, expiryAt: Long, now: Long): Long? =
        if (currentRevision >= 0L && currentRevision < Long.MAX_VALUE && expiryAt > 0L && now >= expiryAt) {
            currentRevision + 1L
        } else null

    fun expired(expiryAt: Long, now: Long): Boolean = expiryAt > 0L && now >= expiryAt

    private fun applyInternal(
        currentRevision: Long,
        authorId: String,
        mutation: MessageMutation,
        now: Long,
        expiryAt: Long,
        proofAccepted: Boolean
    ): Long? {
        if (currentRevision < 0L || currentRevision == Long.MAX_VALUE ||
            !RoadmapPrimitives.isIdentifier(authorId, 64) ||
            !RoadmapPrimitives.isIdentifier(mutation.messageId, 96) ||
            !RoadmapPrimitives.isIdentifier(mutation.actorId, 64) ||
            mutation.createdAt <= 0L || now <= 0L || expiryAt <= 0L || !proofAccepted) return null
        if ((mutation.createdAt > now && mutation.createdAt - now > CLOCK_SKEW_MS) ||
            (mutation.createdAt < now && now - mutation.createdAt > MAX_MUTATION_AGE_MS)) return null
        if (mutation.revision != currentRevision + 1L) return null
        return when (mutation.kind) {
            MessageMutationKind.EDIT, MessageMutationKind.DELETE ->
                mutation.revision.takeIf { mutation.actorId == authorId && now < expiryAt }
            // A signed EXPIRE mutation is accepted only from the author in the compatibility
            // path; normal expiry should call expiryRevision and derive the tombstone locally.
            MessageMutationKind.EXPIRE ->
                mutation.revision.takeIf { mutation.actorId == authorId && now >= expiryAt }
        }
    }

    companion object {
        private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
        private const val MAX_MUTATION_AGE_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
