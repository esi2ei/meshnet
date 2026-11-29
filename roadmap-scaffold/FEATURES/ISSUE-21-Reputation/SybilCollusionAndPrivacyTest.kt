package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class SybilCollusionAndPrivacyTest {
    @Test fun duplicateEvidenceDoesNotIncreaseScore() { val s=ReputationSignal("x","e",4,true,100); assertEquals(4,AbuseResistantScoring.score(listOf(s,s),100,1000)) }
    @Test fun unrelatedPeerCannotReadPrivateEvidence() { val r=AbuseReport("r","a","b","c".repeat(64),ReportState.OPEN,true); assertFalse(ReportsAppealsAndEvidence.canViewEvidence("mallory",r,emptySet())) }
}
