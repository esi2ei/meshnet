package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class DeterministicDisputeTest {
    @Test fun conflictedAndPartyCandidatesAreExcluded() {
        val list=listOf(ArbitratorCandidate("buyer",true,false, emptySet(),99), ArbitratorCandidate("arb",true,false,emptySet(),80))
        assertEquals(listOf("arb"),ArbitratorEligibilityAndSelection.select(list,setOf("buyer","seller"),1))
    }
}
