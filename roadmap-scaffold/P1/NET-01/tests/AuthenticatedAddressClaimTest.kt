package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class AuthenticatedAddressClaimTest {
    private val now = 1_000_000L
    private fun claim(
        ipv4: Long = AddressLeaseStore.CGNAT_MIN + 10,
        generation: Long = 2,
        issuedAt: Long = now - 1_000,
        expiresAt: Long = now + 60_000,
        fingerprint: String = "a".repeat(64),
        signature: ByteArray = ByteArray(64) { 7 }
    ) = AuthenticatedAddressClaim(
        peerId = "device_node_12345678",
        publicKeyFingerprint = fingerprint,
        ipv4 = ipv4,
        generation = generation,
        issuedAt = issuedAt,
        expiresAt = expiresAt,
        signature = signature
    )

    @Test fun acceptsOnlyFreshBoundedClaimsAfterSignatureVerification() {
        var verified = 0
        val policy = AuthenticatedAddressClaims(AddressClaimVerifier { verified++; true }) { now }
        assertTrue(policy.accept(claim()))
        assertEquals(1, verified)
    }

    @Test fun rejectsMalformedStaleFutureAndOverlongClaimsBeforeVerifier() {
        var verified = 0
        val policy = AuthenticatedAddressClaims(AddressClaimVerifier { verified++; true }) { now }
        assertFalse(policy.accept(claim(ipv4 = 0x0A000001L)))
        assertFalse(policy.accept(claim(generation = 0)))
        assertFalse(policy.accept(claim(issuedAt = now + 300_001)))
        assertFalse(policy.accept(claim(expiresAt = now)))
        assertFalse(policy.accept(claim(expiresAt = now + AuthenticatedAddressClaims.MAX_LEASE_MS + 1)))
        assertFalse(policy.accept(claim(fingerprint = "bad")))
        assertFalse(policy.accept(claim(signature = ByteArray(0))))
        assertEquals(0, verified)
    }

    @Test fun rejectsClaimsWithInvalidSignatureAfterStructuralValidation() {
        val policy = AuthenticatedAddressClaims(AddressClaimVerifier { false }) { now }
        assertFalse(policy.accept(claim()))
    }
}
