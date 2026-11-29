package com.meshnet.app.roadmap


data class RelayOffer(
    val offerId: String,
    val providerId: String,
    val maxBytes: Long,
    val expiresAt: Long,
    val consentedByUser: Boolean,
    val legalPolicyVersion: String,
    val consentReceiptId: String = "",
    val consentedAt: Long = 0L,
    val withdrawnAt: Long? = null
)

fun interface RelayConsentVerifier {
    fun verify(offer: RelayOffer, canonicalConsent: ByteArray, signature: ByteArray): Boolean
}

data class SignedRelayOfferConsent(val offer: RelayOffer, val signature: ByteArray) {
    companion object {
        internal fun create(identity: com.meshnet.app.MeshDeviceIdentity, offer: RelayOffer): SignedRelayOfferConsent {
            require(identity.nodeId == offer.providerId && offer.consentedByUser && offer.consentedAt > 0L &&
                offer.expiresAt > offer.consentedAt)
            val canonical = ServiceOffersAndConsent.consentCanonicalPayload(offer, offer.consentedAt)
                ?: throw IllegalArgumentException("Relay consent offer is invalid")
            return SignedRelayOfferConsent(
                offer, identity.signDetachedBytes(ServiceOffersAndConsent.CONSENT_DOMAIN_PUBLIC, canonical)
            )
        }
    }
}

data class RelayConsentWithdrawal(
    val offerId: String,
    val providerId: String,
    val consentReceiptId: String,
    val withdrawnAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, offerId, providerId, consentReceiptId, withdrawnAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.relay.consent.withdraw.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            offer: RelayOffer,
            withdrawnAt: Long
        ): RelayConsentWithdrawal {
            require(RoadmapPrimitives.isIdentifier(offer.offerId, 96) &&
                RoadmapPrimitives.isIdentifier(offer.consentReceiptId, 96) &&
                offer.providerId == identity.nodeId && withdrawnAt >= offer.consentedAt && withdrawnAt > 0L &&
                RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = RelayConsentWithdrawal(
                offer.offerId, identity.nodeId, offer.consentReceiptId, withdrawnAt, byteArrayOf(1)
            )
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface RelayConsentWithdrawalVerifier {
    fun verify(providerId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

fun interface RelayConsentRevocationLookup {
    /** Must be backed by durable group-scoped state, not an in-memory caller assertion. */
    fun isRevoked(offerId: String, consentReceiptId: String): Boolean
}

object ServiceOffersAndConsent {
    const val CONSENT_DOMAIN_PUBLIC = "meshnet.relay.consent.v1"
    /** Boolean-only consent cannot authorize public relay service. */
    @Deprecated("Use usableVerified with an authenticated, revocable consent receipt")
    fun usable(offer: RelayOffer, now: Long): Boolean = false

    private fun validOfferShape(offer: RelayOffer, now: Long): Boolean =
        RoadmapPrimitives.isIdentifier(offer.offerId, 96) &&
            RoadmapPrimitives.isIdentifier(offer.providerId, 64) &&
            offer.maxBytes > 0L && now > 0L && offer.expiresAt > now &&
            offer.legalPolicyVersion.matches(Regex("[A-Za-z0-9._-]{1,64}"))

    @Deprecated("A durable revocation lookup is required; use the five-argument overload")
    fun usableVerified(
        offer: RelayOffer,
        now: Long,
        consentSignature: ByteArray,
        verifier: RelayConsentVerifier
    ): Boolean = false

    fun usableVerified(
        offer: RelayOffer,
        now: Long,
        consentSignature: ByteArray,
        verifier: RelayConsentVerifier,
        revocations: RelayConsentRevocationLookup
    ): Boolean {
        val canonical = consentCanonicalPayload(offer, now) ?: return false
        if (consentSignature.size !in 8..128 || runCatching {
                revocations.isRevoked(offer.offerId, offer.consentReceiptId)
            }.getOrDefault(true)) return false
        return runCatching { verifier.verify(offer, canonical, consentSignature) }.getOrDefault(false)
    }

    fun usableVerified(
        signedConsent: SignedRelayOfferConsent,
        now: Long,
        verifier: RelayConsentVerifier,
        revocations: RelayConsentRevocationLookup
    ): Boolean = usableVerified(signedConsent.offer, now, signedConsent.signature, verifier, revocations)

    /** Canonical bytes shared by the consent signer and verifier. */
    fun consentCanonicalPayload(offer: RelayOffer, now: Long): ByteArray? {
        if (!validOfferShape(offer, now) || !offer.consentedByUser ||
            !RoadmapPrimitives.isIdentifier(offer.consentReceiptId, 96) ||
            offer.consentedAt !in 1..now || offer.withdrawnAt != null) return null
        return listOf(
            CONSENT_DOMAIN_PUBLIC, offer.offerId, offer.providerId, offer.maxBytes.toString(),
            offer.expiresAt.toString(), offer.legalPolicyVersion, offer.consentReceiptId, offer.consentedAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
    }


    /** Signed withdrawal; persist the returned receipt revocation before exposing the offer as withdrawn. */
    fun withdrawVerified(
        offer: RelayOffer,
        withdrawal: RelayConsentWithdrawal,
        now: Long,
        verifier: RelayConsentWithdrawalVerifier
    ): RelayOffer? {
        if (!RoadmapPrimitives.isIdentifier(offer.offerId, 96) ||
            !RoadmapPrimitives.isIdentifier(offer.providerId, 64) ||
            !RoadmapPrimitives.isIdentifier(offer.consentReceiptId, 96) ||
            !offer.legalPolicyVersion.matches(Regex("[A-Za-z0-9._-]{1,64}")) ||
            !offer.consentedByUser || offer.consentedAt <= 0L ||
            withdrawal.offerId != offer.offerId || withdrawal.providerId != offer.providerId ||
            withdrawal.consentReceiptId != offer.consentReceiptId || withdrawal.withdrawnAt < offer.consentedAt ||
            withdrawal.withdrawnAt <= 0L || now <= 0L ||
            (withdrawal.withdrawnAt > now && withdrawal.withdrawnAt - now > CLOCK_SKEW_MS) ||
            (withdrawal.withdrawnAt < now && now - withdrawal.withdrawnAt > MAX_WITHDRAWAL_AGE_MS) ||
            withdrawal.signature.size !in 8..128 || offer.withdrawnAt != null) return null
        val canonical = withdrawal.canonicalPayload()
        if (!runCatching { verifier.verify(withdrawal.providerId, canonical, withdrawal.signature) }.getOrDefault(false)) return null
        return offer.copy(consentedByUser = false, withdrawnAt = withdrawal.withdrawnAt)
    }

    @Deprecated("A boolean is not a signed withdrawal; use withdrawVerified")
    fun withdraw(offer: RelayOffer, actorId: String, now: Long, signatureVerified: Boolean): RelayOffer? = null

    private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
    private const val MAX_WITHDRAWAL_AGE_MS = 24L * 60L * 60L * 1000L
}
