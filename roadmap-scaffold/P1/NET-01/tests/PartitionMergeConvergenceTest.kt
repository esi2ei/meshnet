package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class PartitionMergeConvergenceTest {
    @Test fun generationAndStableTieBreakConverge() {
        val low = AuthenticatedAddressClaim("b", "c".repeat(64), 10, 4, 1, 99, byteArrayOf(1))
        val high = low.copy(peerId = "a", generation = 5)
        assertEquals("a", AddressConflictResolver.winner(low, high)?.peerId)
    }
}
