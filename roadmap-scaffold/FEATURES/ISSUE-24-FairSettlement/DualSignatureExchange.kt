package com.meshnet.app.roadmap


data class SettlementConsent(
    val orderId: String,
    val partyId: String,
    val amount: Long,
    val evidenceHash: String,
    val signatureVerified: Boolean
)

fun interface SettlementSignatureVerifier {
    fun verify(partyId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

data class SignedSettlementConsent(
    val orderId: String,
    val partyId: String,
    val amount: Long,
    val evidenceHash: String,
    val signature: ByteArray,
    val createdAt: Long = 0L
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, orderId, partyId, amount.toString(), evidenceHash, createdAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.settlement.consent.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            orderId: String,
            amount: Long,
            evidenceHash: String,
            createdAt: Long
        ): SignedSettlementConsent {
            require(RoadmapPrimitives.isIdentifier(orderId, 96) && amount > 0L &&
                RoadmapPrimitives.isSha256(evidenceHash) && createdAt > 0L &&
                RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = SignedSettlementConsent(orderId, identity.nodeId, amount, evidenceHash, byteArrayOf(1), createdAt)
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

object DualSignatureExchange {
    /** Boolean flags cannot authorize escrow release. */
    @Deprecated("Use releasableVerified with both party signatures and a trusted verifier")
    fun releasable(orderId: String, buyer: SettlementConsent?, provider: SettlementConsent?): Boolean = false

    @Deprecated("Use the timestamp-bounded overload")
    fun releasableVerified(
        orderId: String,
        buyer: SignedSettlementConsent?,
        provider: SignedSettlementConsent?,
        verifier: SettlementSignatureVerifier
    ): Boolean = false

    fun releasableVerified(
        orderId: String,
        buyer: SignedSettlementConsent?,
        provider: SignedSettlementConsent?,
        now: Long,
        verifier: SettlementSignatureVerifier,
        maxConsentAgeMs: Long = MAX_CONSENT_AGE_MS
    ): Boolean {
        if (buyer == null || provider == null || !RoadmapPrimitives.isIdentifier(orderId, 96) || now <= 0L ||
            maxConsentAgeMs !in 1..MAX_CONSENT_AGE_MS || buyer.orderId != orderId || provider.orderId != orderId ||
            !RoadmapPrimitives.isIdentifier(buyer.partyId, 64) || !RoadmapPrimitives.isIdentifier(provider.partyId, 64) ||
            buyer.partyId == provider.partyId || buyer.amount <= 0L || buyer.amount != provider.amount ||
            !RoadmapPrimitives.isSha256(buyer.evidenceHash) || buyer.evidenceHash != provider.evidenceHash ||
            !fresh(buyer.createdAt, now, maxConsentAgeMs) || !fresh(provider.createdAt, now, maxConsentAgeMs) ||
            buyer.signature.size !in 8..128 || provider.signature.size !in 8..128) return false
        // The payloads deliberately differ because each one binds a distinct signer ID.
        // Shared order/amount/evidence fields were compared above; verify each signer separately.
        val buyerPayload = buyer.canonicalPayload()
        val providerPayload = provider.canonicalPayload()
        return runCatching {
            verifier.verify(buyer.partyId, buyerPayload, buyer.signature) &&
                verifier.verify(provider.partyId, providerPayload, provider.signature)
        }.getOrDefault(false)
    }

    private fun fresh(createdAt: Long, now: Long, maxAgeMs: Long): Boolean =
        createdAt > 0L &&
            (createdAt <= now || createdAt - now <= MAX_CLOCK_SKEW_MS) &&
            (createdAt >= now || now - createdAt <= maxAgeMs)

    private const val MAX_CONSENT_AGE_MS = 24L * 60L * 60L * 1000L
    private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
}
