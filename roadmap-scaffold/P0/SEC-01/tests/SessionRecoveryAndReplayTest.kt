package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class SessionRecoveryAndReplayTest {
    @Test fun missingReviewedSessionProviderFailsClosed() {
        val manager = SessionKeyManager(null)
        assertFalse(manager.establish("peer", byteArrayOf(1)))
        assertNull(manager.encrypt("peer", byteArrayOf(1), byteArrayOf()))
    }
    @Test fun rotationRequiresEveryRecipientAcknowledgement() {
        val rotator = GroupKeyRotation()
        val plan = KeyRotationPlan("a".repeat(64), 2, 3, setOf("a", "b"), setOf("a"))
        assertNull(rotator.commit(plan))
        assertEquals(3L, rotator.commit(rotator.acknowledge(plan, "b")!!))
    }
}
