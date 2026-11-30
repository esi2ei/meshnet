package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Test

class PartitionMergeConvergenceTest {
    @Test fun generationAndStableTieBreakConvergeWithinOneAuthenticatedPeer() {
        val low = AuthenticatedAddressClaim(
            peerId = "peer_a",
            publicKeyFingerprint = "c".repeat(64),
            ipv4 = AddressLeaseStore.CGNAT_MIN + 20,
            generation = 4,
            issuedAt = 1,
            expiresAt = 99,
            signature = byteArrayOf(1)
        )
        val high = low.copy(generation = 5, signature = byteArrayOf(2))
        assertEquals(5L, AddressConflictResolver.winner(low, high)?.generation)
        assertEquals(5L, AddressConflictResolver.winner(high, low)?.generation)
    }
}
