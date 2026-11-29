package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class GovernanceAuditTest {
    @Test fun tieDoesNotPass() { assertFalse(VotingQuorumAndTieBreak.accepted(VoteTally(5,5,0,10), 50)) }
    @Test fun suspendedManagerCannotReplaceWithoutOwnerApproval() { val old=ManagerRecord("old",1,false,10); assertNull(ManagerSuspensionAndReplacement.replace(old,"new",false)) }
}
