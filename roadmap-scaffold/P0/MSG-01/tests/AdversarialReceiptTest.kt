package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class AdversarialReceiptTest {
    @Test fun staleOrIncompleteSnapshotCannotBeUsed() {
        val signer = GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() }
        val provider = GroupSnapshotProvider(signer, now = { 10_000_000L })
        val stale = MembershipProjection("a".repeat(64), 1, true, false, 1L, listOf(MembershipMember("m1", "K".repeat(90), 1)))
        assertNull(provider.create("message_1", "m1", stale))
        val conflicted = stale.copy(observedAt = 10_000_000L, conflicted = true)
        assertNull(provider.create("message_1", "m1", conflicted))
    }
    @Test fun aV6PeerCannotBeSilentlyDowngradedForReliableGroupSend() {
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.RELIABLE_GROUP_SEND, true, true))
    }
}
