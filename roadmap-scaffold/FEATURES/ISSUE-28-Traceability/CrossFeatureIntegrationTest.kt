package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class CrossFeatureIntegrationTest {
    @Test fun groupAclDoesNotBypassMembership() {
        val acl=ConversationAcl("g",true,"owner",setOf("owner","member"),emptySet(),null)
        assertFalse(GroupAclAndDirectAcl.allowed(acl,"outsider",MessageAction.SEND))
    }
    @Test fun noMainnetByDefaultPolicyIsFailClosed() { assertFalse(NoMainnetByDefaultGuard.canUseMainnet(false, true)) }
}
