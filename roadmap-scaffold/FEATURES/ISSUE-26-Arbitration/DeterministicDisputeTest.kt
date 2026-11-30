package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeterministicDisputeTest {
    @Test fun conflictedAndPartyCandidatesAreExcludedFromOwnerRosterPanel() {
        val candidates = listOf(
            ArbitratorCandidate("buyer", true, false, emptySet(), 99),
            ArbitratorCandidate("seller", true, false, emptySet(), 99),
            ArbitratorCandidate("arb", true, false, emptySet(), 80),
            ArbitratorCandidate("conflicted", true, false, setOf("buyer"), 100),
            ArbitratorCandidate("owner", true, false, emptySet(), 70),
            ArbitratorCandidate("reviewer", true, false, emptySet(), 65)
        )
        val selected = ArbitratorEligibilityAndSelection.selectFromOwnerRoster(
            candidates = candidates,
            parties = setOf("buyer", "seller"),
            panelSize = 3,
            requiredVoter = "owner",
            registry = ArbitratorRegistryVerifier { peerId ->
                peerId in setOf("arb", "owner", "reviewer")
            }
        )
        assertEquals(listOf("arb", "owner", "reviewer"), selected)
        assertTrue("The proposing owner must remain in the frozen panel", "owner" in selected)
        assertFalse("A case party cannot arbitrate", "buyer" in selected || "seller" in selected)
        assertFalse("A conflicted candidate cannot arbitrate", "conflicted" in selected)
    }
}
