package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressConflictResolverTest {
    private fun claim(peer: String, fingerprint: String, generation: Long, issuedAt: Long = 1L) =
        AuthenticatedAddressClaim(
            peerId = peer,
            publicKeyFingerprint = fingerprint,
            ipv4 = AddressLeaseStore.CGNAT_MIN + 10,
            generation = generation,
            issuedAt = issuedAt,
            expiresAt = issuedAt + 60_000,
            signature = byteArrayOf(1, 2, 3)
        )

    @Test fun peerLocalGenerationCannotChooseWinnerAcrossDifferentPeers() {
        val older = claim("peer_a", "a".repeat(64), 1)
        val newer = claim("peer_b", "b".repeat(64), 99)
        assertNull(AddressConflictResolver.winner(older, newer))
    }

    @Test fun newestGenerationWinsOnlyForTheSamePeerAndKey() {
        val older = claim("peer_a", "a".repeat(64), 1)
        val newer = claim("peer_a", "a".repeat(64), 2)
        assertEquals(2L, AddressConflictResolver.winner(older, newer)?.generation)
    }

    @Test fun keyRotationAtSamePeerIsNotResolvedAutomatically() {
        val oldKey = claim("peer_a", "a".repeat(64), 2)
        val newKey = claim("peer_a", "b".repeat(64), 3)
        assertNull(AddressConflictResolver.winner(oldKey, newKey))
    }

    @Test fun ambiguousEqualGenerationClaimsDoNotChooseByArgumentOrder() {
        val first = claim("peer_a", "a".repeat(64), 2, issuedAt = 10)
        val second = claim("peer_a", "a".repeat(64), 2, issuedAt = 10).copy(signature = byteArrayOf(9, 8, 7))
        assertNull(AddressConflictResolver.winner(first, second))
    }
}
