package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class DeviceTrustPersistenceTest {
    @Test fun approvalAndSignedRevocationQueueShareDurableState() {
        val dir=Files.createTempDirectory("meshnet-device-trust").toFile()
        try {
            val persistence=FileDeviceTrustPersistence(FileAtomicBlobPersistence(dir), DeviceRevocationSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() })
            val approvals=DeviceApprovalStore(persistence)
            assertTrue(approvals.approve("device","a".repeat(64),true,100))
            assertEquals(DeviceTrustState.APPROVED,persistence.get("device")?.state)
            val revocation=DeviceRevocation(persistence)
            assertTrue(revocation.revoke("device",200,setOf("peer-a","peer-b")))
            assertEquals(DeviceTrustState.REVOKED,persistence.get("device")?.state)
            assertEquals(1,persistence.pendingRevocations(10).size)
            assertTrue(persistence.acknowledgeRevocation("device",2,"peer-a"))
            assertEquals(1,persistence.pendingRevocations(10).size)
            assertFalse(persistence.acknowledgeRevocation("device",2,"outsider"))
            assertTrue(persistence.acknowledgeRevocation("device",2,"peer-b"))
            assertTrue(persistence.pendingRevocations(10).isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
