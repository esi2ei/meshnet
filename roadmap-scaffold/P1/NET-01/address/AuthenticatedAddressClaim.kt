package com.meshnet.app.roadmap


data class AuthenticatedAddressClaim(val peerId: String, val publicKeyFingerprint: String, val ipv4: Long, val generation: Long, val issuedAt: Long, val expiresAt: Long, val signature: ByteArray)
fun interface AddressClaimVerifier { fun verify(claim: AuthenticatedAddressClaim): Boolean }
class AuthenticatedAddressClaims(private val verifier: AddressClaimVerifier, private val now: () -> Long = System::currentTimeMillis) {
    fun accept(claim: AuthenticatedAddressClaim): Boolean {
        val current = now()
        if (!RoadmapPrimitives.isIdentifier(claim.peerId, 64) ||
            !RoadmapPrimitives.isSha256(claim.publicKeyFingerprint) ||
            claim.ipv4 !in AddressLeaseStore.CGNAT_MIN..AddressLeaseStore.CGNAT_MAX ||
            claim.generation <= 0 || claim.issuedAt <= 0 || claim.issuedAt > current + 300_000 ||
            claim.expiresAt <= current || claim.expiresAt <= claim.issuedAt ||
            claim.expiresAt - claim.issuedAt > MAX_LEASE_MS || claim.signature.isEmpty() || claim.signature.size > 128
        ) return false
        return runCatching { verifier.verify(claim) }.getOrDefault(false)
    }

    companion object { const val MAX_LEASE_MS = 15L * 60L * 1000L }
}
