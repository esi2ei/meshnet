package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class MultiNetworkDnsTransitionTest {
    @Test fun oldNetworkResponseIsDiscardedAfterGenerationChanges() {
        val tracker = NetworkGenerationTracker()
        val old = tracker.current(); tracker.onNetworkChanged()
        assertFalse(tracker.isCurrent(old))
    }
}
