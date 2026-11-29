package com.meshnet.app.roadmap

import com.meshnet.app.MeshDeviceIdentity
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SignedGroupPolicyCommandTest {
    @Test fun signedCommandRoundTripsAndBindsGroupActorKindAndPayload() {
        val identity = MeshDeviceIdentity.loadOrCreate(ApplicationProvider.getApplicationContext<Context>())
        val group = "a".repeat(64)
        val command = SignedGroupPolicyCommand.create(
            identity, group, GroupPolicyCommandKind.PROPOSAL, "", "proposal: enable local relay discovery", 5_000_000L
        )
        assertTrue(command.verify(identity.nodeId, group, 5_000_001L))
        val decoded = SignedGroupPolicyCommand.decode(command.encode())!!
        assertEquals(command.commandId, decoded.commandId)
        assertEquals(command.kind, decoded.kind)
        assertEquals(command.payload, decoded.payload)
        assertFalse(decoded.verify("other_actor", group, 5_000_001L))
        assertFalse(decoded.verify(identity.nodeId, "b".repeat(64), 5_000_001L))
    }

    @Test fun journalIsIdempotentBoundedAndRejectsConflictingDuplicateId() {
        val directory = Files.createTempDirectory("meshnet-policy-journal").toFile()
        try {
            val persistence = FileAtomicBlobPersistence(directory)
            val group = "c".repeat(64)
            val journal = SignedGroupPolicyJournal(persistence, expectedGroupId = group, maxEntries = 2)
            val identity = MeshDeviceIdentity.loadOrCreate(ApplicationProvider.getApplicationContext<Context>())
            val first = SignedGroupPolicyCommand.create(identity, group, GroupPolicyCommandKind.VOTE, "proposal_1", "YES", 5_000_000L)
            assertTrue(journal.append(first))
            assertTrue(journal.append(first))
            assertEquals(1, journal.entries()!!.size)
            val conflicting = first.copy(payload = "NO")
            assertFalse(journal.append(conflicting))
            val second = SignedGroupPolicyCommand.create(identity, group, GroupPolicyCommandKind.REPORT, "member_2", "evidence-sha256:" + "d".repeat(64), 5_000_001L)
            assertTrue(journal.append(second))
            val third = SignedGroupPolicyCommand.create(identity, group, GroupPolicyCommandKind.APPEAL, "report_1", "appeal filed", 5_000_002L)
            assertFalse(journal.append(third))
            assertEquals(2, journal.entries()!!.size)
            val otherGroup = "e".repeat(64)
            val crossGroup = SignedGroupPolicyCommand.create(identity, otherGroup, GroupPolicyCommandKind.PROPOSAL, "", "cross group must be rejected", 5_000_003L)
            assertFalse(journal.append(crossGroup))
            assertEquals(2, journal.entries()!!.size)
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test fun appealAcceptsOnlyFiledMarkerOrEvidenceDigest() {
        val identity = MeshDeviceIdentity.loadOrCreate(ApplicationProvider.getApplicationContext<Context>())
        val group = "f".repeat(64)
        val filed = SignedGroupPolicyCommand.create(
            identity, group, GroupPolicyCommandKind.APPEAL, "report_1", SignedGroupPolicyCommand.APPEAL_FILED, 5_000_004L
        )
        assertTrue(filed.verifySignature(identity.nodeId, group))
        val digest = SignedGroupPolicyCommand.create(
            identity, group, GroupPolicyCommandKind.APPEAL, "report_1", "evidence-sha256:" + "a".repeat(64), 5_000_005L
        )
        assertTrue(digest.verifySignature(identity.nodeId, group))
        assertFalse(runCatching {
            SignedGroupPolicyCommand.create(identity, group, GroupPolicyCommandKind.APPEAL, "report_1", "private medical notes", 5_000_006L)
        }.isSuccess)
    }

}
