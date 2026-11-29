package com.meshnet.app

import org.junit.Assert.*
import org.junit.Test

class MeshGlobalBridgeInboxGateTest {
    @Test fun dispatchesBeforePersistingSeenMarkerAndAcknowledging() {
        val calls = mutableListOf<String>()
        val result = MeshGlobalBridgeInboxGate.consume(
            isSeen = { calls += "read"; false },
            dispatch = { calls += "dispatch"; true },
            markSeen = { calls += "mark"; true },
            acknowledge = { calls += "ack" }
        )
        assertEquals(MeshGlobalBridgeInboxGate.Result.DELIVERED, result)
        assertEquals(listOf("read", "dispatch", "mark", "ack"), calls)
    }

    @Test fun doesNotAcknowledgeWhenSeenMarkerCannotBeCommitted() {
        val calls = mutableListOf<String>()
        val result = MeshGlobalBridgeInboxGate.consume(
            isSeen = { false },
            dispatch = { calls += "dispatch"; true },
            markSeen = { calls += "mark"; false },
            acknowledge = { calls += "ack" }
        )
        assertEquals(MeshGlobalBridgeInboxGate.Result.RETRY_LATER, result)
        assertEquals(listOf("dispatch", "mark"), calls)
    }

    @Test fun duplicateOnlyAcknowledgesWithoutRedispatch() {
        val calls = mutableListOf<String>()
        val result = MeshGlobalBridgeInboxGate.consume(
            isSeen = { true },
            dispatch = { calls += "dispatch"; true },
            markSeen = { calls += "mark"; true },
            acknowledge = { calls += "ack" }
        )
        assertEquals(MeshGlobalBridgeInboxGate.Result.ALREADY_SEEN, result)
        assertEquals(listOf("ack"), calls)
    }

    @Test fun permanentlyRejectedFrameIsAcknowledgedButNotMarkedSeen() {
        val calls = mutableListOf<String>()
        val result = MeshGlobalBridgeInboxGate.consume(
            isSeen = { false },
            dispatch = { calls += "dispatch"; false },
            markSeen = { calls += "mark"; true },
            acknowledge = { calls += "ack" }
        )
        assertEquals(MeshGlobalBridgeInboxGate.Result.REJECTED, result)
        assertEquals(listOf("dispatch", "ack"), calls)
    }

    @Test fun storageReadFailureKeepsInboxEventPending() {
        var acknowledged = false
        val result = MeshGlobalBridgeInboxGate.consume(
            isSeen = { error("database unavailable") },
            dispatch = { fail("must not dispatch without dedup state"); false },
            markSeen = { fail("must not mark"); true },
            acknowledge = { acknowledged = true }
        )
        assertEquals(MeshGlobalBridgeInboxGate.Result.RETRY_LATER, result)
        assertFalse(acknowledged)
    }
}
