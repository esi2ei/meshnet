package com.meshnet.app.roadmap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V6InteroperabilityPolicyTest {
    @Test fun bestEffortGroupBroadcastRequiresAnExplicitUserAction() {
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.BEST_EFFORT_BROADCAST, false, false))
        assertTrue(V6Interoperability.allowed(V6Interoperability.Action.BEST_EFFORT_BROADCAST, true, false))
    }

    @Test fun v6CannotCarryReliableGroupReceiptsOrReliableGroupSends() {
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.GROUP_RECEIPT, true, false))
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.RELIABLE_GROUP_SEND, true, false))
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.BEST_EFFORT_BROADCAST, true, true))
        assertFalse(V6Interoperability.genericAckCanRetireBroadcast())
    }

    @Test fun directUnicastRemainsCompatibleButRequiresUserInitiation() {
        assertFalse(V6Interoperability.allowed(V6Interoperability.Action.DIRECT_UNICAST, false, false))
        assertTrue(V6Interoperability.allowed(V6Interoperability.Action.DIRECT_UNICAST, true, false))
    }
}
