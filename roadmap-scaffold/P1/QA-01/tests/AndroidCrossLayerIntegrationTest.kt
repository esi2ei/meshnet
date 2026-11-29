package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class AndroidCrossLayerIntegrationTest {
    @Test fun groupSnapshotCannotBeCreatedFromConflictedProjection() {
        val projection=MembershipProjection("a".repeat(64),1,true,true,System.currentTimeMillis(),listOf(MembershipMember("peer", "K".repeat(90),1)))
        val signer = GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() }
        assertNull(GroupSnapshotProvider(signer).create("msg","peer",projection))
    }
    @Test fun deliveryStatePreservesTerminalSemantics() {
        assertTrue(GroupDeliveryView("m",GroupDeliveryState.CANCELLED,1,0,emptyList()).truthfulLabel().contains("not reported as delivered"))
    }
}
