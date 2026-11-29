package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class GroupDeliveryCrossLayerTest {
    @Test fun onlyACompleteNonConflictedSnapshotCanBeQueued() {
        val signer = GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() }
        val snapshotProvider = GroupSnapshotProvider(signer)
        val projection = MembershipProjection("a".repeat(64), 4, true, false, System.currentTimeMillis(),
            listOf(MembershipMember("sender", "K".repeat(90), 1), MembershipMember("member", "K".repeat(90), 1)))
        assertNotNull(snapshotProvider.create("message_4", "sender", projection))
        assertNull(snapshotProvider.create("message_5", "sender", projection.copy(complete = false)))
    }
    @Test fun uiNeverLabelsPartialDeliveryAsComplete() {
        val view = GroupDeliveryView("m1", GroupDeliveryState.PARTIAL, 3, 2, emptyList())
        assertTrue(view.truthfulLabel().contains("2 of 3"))
    }
}
