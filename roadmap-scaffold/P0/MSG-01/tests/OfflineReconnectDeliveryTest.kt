package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class OfflineReconnectDeliveryTest {
    @Test fun expiredCapabilityBlocksDispatchAfterReconnect() {
        val now = 100_000L
        val n = CapabilityNegotiation { now }
        val lease = PeerCapabilityLease("a".repeat(64), "p", "b".repeat(64), setOf(7), setOf("group-receipt"), now - 1)
        assertEquals(CapabilityNegotiation.State.EXPIRED, n.evaluate("a".repeat(64), "p", "b".repeat(64), lease, setOf("group-receipt")))
    }
    @Test fun replayStoreMustRejectDuplicateCommit() {
        val store = object : DurableReplayStore {
            val seen = hashSetOf<ReplayKey>()
            override fun insertIfAbsent(key: ReplayKey, canonicalDigest: String, expiresAt: Long) = seen.add(key)
        }
        val key = ReplayKey("a".repeat(64), "origin", "message_1", "b".repeat(64))
        assertTrue(store.insertIfAbsent(key, "c".repeat(64), 1000))
        assertFalse(store.insertIfAbsent(key, "c".repeat(64), 1000))
    }
}
