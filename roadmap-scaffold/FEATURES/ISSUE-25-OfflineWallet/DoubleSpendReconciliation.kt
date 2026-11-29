package com.meshnet.app.roadmap

data class SpendClaim(
    val nonce: String,
    val walletId: String,
    val amount: Long,
    val createdAt: Long,
    /** Compatibility hint only; never trusted by resolveVerified. */
    val signatureVerified: Boolean,
    val signature: ByteArray = byteArrayOf(),
    /** Optional signed-voucher bindings used by the Android offline-wallet adapter. */
    val recipientId: String = "",
    val asset: String = "",
    /** Exact canonical bytes covered by the voucher signature, when adapting an existing voucher protocol. */
    val signedPayload: ByteArray = byteArrayOf()
) {
    fun canonicalPayload(): ByteArray = if (signedPayload.isNotEmpty()) {
        signedPayload.copyOf()
    } else {
        listOf(DOMAIN, nonce, walletId, amount.toString(), createdAt.toString())
            .joinToString("|").toByteArray(Charsets.UTF_8)
    }

    companion object {
        const val DOMAIN = "meshnet.offline.spend-claim.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            nonce: String,
            amount: Long,
            createdAt: Long
        ): SpendClaim {
            require(RoadmapPrimitives.isIdentifier(nonce, 96) && amount in 1..DoubleSpendReconciliation.MAX_LOCAL_VOUCHER_AMOUNT &&
                createdAt > 0L && RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = SpendClaim(nonce, identity.nodeId, amount, createdAt, false, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface SpendClaimSignatureVerifier {
    fun verify(walletId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

enum class SpendClaimStatus { UNIQUE_LOCAL_CLAIM, DUPLICATE_REPLAY, CONFLICTING_SPEND, INVALID }
data class SpendClaimResolution(val nonce: String, val status: SpendClaimStatus, val accepted: SpendClaim?)

class DoubleSpendReconciliation {
    /**
     * Local deterministic de-duplication only. A matching nonce seen on one device does not
     * establish global uniqueness across disconnected peers.
     */
    @Deprecated("Use uniqueClaimsVerified; signatureVerified is not cryptographic proof")
    fun uniqueClaims(claims: List<SpendClaim>): List<SpendClaim> = emptyList()

    /**
     * Verifies each device signature and claim timestamp before local reconciliation.
     * This still cannot establish global uniqueness while peers are disconnected.
     */
    fun uniqueClaimsVerified(
        claims: List<SpendClaim>,
        now: Long,
        maxClaimAgeMs: Long,
        verifier: SpendClaimSignatureVerifier
    ): List<SpendClaim> = resolveVerified(claims, now, maxClaimAgeMs, verifier).mapNotNull { it.accepted }

    fun resolveVerified(
        claims: List<SpendClaim>,
        now: Long,
        maxClaimAgeMs: Long,
        verifier: SpendClaimSignatureVerifier
    ): List<SpendClaimResolution> {
        if (claims.size > MAX_CLAIMS_PER_BATCH || now <= 0L || maxClaimAgeMs <= 0L) {
            return claims.groupBy { it.nonce }.toSortedMap().map { (nonce, _) ->
                SpendClaimResolution(nonce, SpendClaimStatus.INVALID, null)
            }
        }
        // Derive closed timestamp bounds without subtracting attacker-controlled future values.
        // Direct (createdAt - now) can overflow for Long.MAX_VALUE and incorrectly accept a far-future claim.
        val earliestAcceptedAt = (now - maxClaimAgeMs).coerceAtLeast(1L)
        val latestAcceptedAt = if (now > Long.MAX_VALUE - MAX_CLOCK_SKEW_MS) {
            Long.MAX_VALUE
        } else {
            now + MAX_CLOCK_SKEW_MS
        }
        val verifiedClaims = claims.map { claim ->
            val timestampValid = claim.createdAt in earliestAcceptedAt..latestAcceptedAt
            val voucherBindingPresent = claim.recipientId.isNotEmpty() || claim.asset.isNotEmpty() || claim.signedPayload.isNotEmpty()
            val voucherBindingValid = !voucherBindingPresent ||
                (RoadmapPrimitives.isSha256(claim.recipientId) &&
                    claim.asset.matches(Regex("[A-Za-z0-9._-]{1,32}")) &&
                    claim.signedPayload.size in 1..MAX_SIGNED_PAYLOAD_BYTES)
            val signatureValid = timestampValid && RoadmapPrimitives.isIdentifier(claim.nonce, 96) &&
                RoadmapPrimitives.isIdentifier(claim.walletId, 64) &&
                claim.amount in 1..MAX_LOCAL_VOUCHER_AMOUNT &&
                claim.signature.size in 8..128 && voucherBindingValid &&
                runCatching { verifier.verify(claim.walletId, claim.canonicalPayload(), claim.signature) }.getOrDefault(false)
            claim.copy(signatureVerified = signatureValid)
        }
        return resolveVerifiedClaims(verifiedClaims)
    }

    @Deprecated("Use resolveVerified with a trusted wallet-key verifier")
    fun resolve(claims: List<SpendClaim>): List<SpendClaimResolution> = claims
        .groupBy { it.nonce }
        .toSortedMap()
        .map { (nonce, _) -> SpendClaimResolution(nonce, SpendClaimStatus.INVALID, null) }

    private fun resolveVerifiedClaims(claims: List<SpendClaim>): List<SpendClaimResolution> = claims
        .groupBy { it.nonce }
        .toSortedMap()
        .map { (nonce, candidates) ->
            if (!RoadmapPrimitives.isIdentifier(nonce, 96) || candidates.any { !valid(it) }) {
                SpendClaimResolution(nonce, SpendClaimStatus.INVALID, null)
            } else {
                // Recipient and asset are part of the spend identity too. Reusing one nonce
                // for a different destination or asset is a conflict, even when amount matches.
                val spendIdentity = candidates.map {
                    listOf(it.walletId, it.amount.toString(), it.recipientId, it.asset)
                }.distinct()
                if (spendIdentity.size != 1) {
                    SpendClaimResolution(nonce, SpendClaimStatus.CONFLICTING_SPEND, null)
                } else {
                    val canonical = candidates.minWithOrNull(compareBy<SpendClaim> { it.createdAt }.thenBy { it.walletId })
                    SpendClaimResolution(
                        nonce,
                        if (candidates.size == 1) SpendClaimStatus.UNIQUE_LOCAL_CLAIM else SpendClaimStatus.DUPLICATE_REPLAY,
                        canonical
                    )
                }
            }
        }

    private fun valid(claim: SpendClaim): Boolean {
        val voucherBindingPresent = claim.recipientId.isNotEmpty() || claim.asset.isNotEmpty() || claim.signedPayload.isNotEmpty()
        return claim.signatureVerified && RoadmapPrimitives.isIdentifier(claim.nonce, 96) &&
            RoadmapPrimitives.isIdentifier(claim.walletId, 64) && claim.amount in 1..MAX_LOCAL_VOUCHER_AMOUNT &&
            claim.createdAt > 0L && (!voucherBindingPresent ||
            (RoadmapPrimitives.isSha256(claim.recipientId) &&
                claim.asset.matches(Regex("[A-Za-z0-9._-]{1,32}")) &&
                claim.signedPayload.size in 1..MAX_SIGNED_PAYLOAD_BYTES))
    }

    companion object {
        const val MAX_LOCAL_VOUCHER_AMOUNT = 9_000_000_000_000L
        private const val MAX_CLAIMS_PER_BATCH = 4096
        private const val MAX_SIGNED_PAYLOAD_BYTES = 16 * 1024
        private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
    }
}
