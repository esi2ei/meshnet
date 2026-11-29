package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class CapabilityAndDowngradeTest {
    @Test fun v7LeaseIsKeyBoundAndDowngradeFloorPersists() {
        val dir=Files.createTempDirectory("meshnet-capability").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val leases=FileCapabilityLeaseStore(blobs)
            val now=1_000_000L
            val group="a".repeat(64); val fingerprint="b".repeat(64)
            val lease=PeerCapabilityLease(group,"peer",fingerprint,setOf(7),setOf("group-receipt","snapshot-v7"),now+60_000,now)
            assertTrue(leases.save(lease,now))
            val restored=leases.find(group,"peer",fingerprint,now)!!
            val negotiation=CapabilityNegotiation { now }
            assertEquals(CapabilityNegotiation.State.V7_READY,negotiation.evaluate(group,"peer",fingerprint,restored,setOf("group-receipt")))
            val floors=FileProtocolFloorStore(blobs)
            val policy=DowngradePolicy(floors)
            assertEquals(DowngradePolicy.Result.ACCEPT_V7,policy.decide("peer",fingerprint,7,true,false))
            assertEquals(DowngradePolicy.Result.REJECT_DOWNGRADE,DowngradePolicy(FileProtocolFloorStore(blobs)).decide("peer",fingerprint,6,true,true))
        } finally { dir.deleteRecursively() }
    }
}

class GroupCapabilityInventoryTest {
    private class InMemoryLeases : CapabilityLeasePersistence {
        val rows = linkedMapOf<Triple<String, String, String>, PeerCapabilityLease>()
        override fun save(lease: PeerCapabilityLease, now: Long): Boolean {
            rows[Triple(lease.groupId, lease.peerId, lease.keyFingerprint)] = lease
            return true
        }
        override fun find(groupId: String, peerId: String, fingerprint: String, now: Long): PeerCapabilityLease? =
            rows[Triple(groupId, peerId, fingerprint)]?.takeIf { it.expiresAt > now }
        override fun inspect(groupId: String, peerId: String, fingerprint: String): PeerCapabilityLease? =
            rows[Triple(groupId, peerId, fingerprint)]
    }

    @Test fun inventorySeparatesUnknownV6ExpiredAndNeverEnablesDataPlane() {
        val now = 2_000_000L
        val group = "a".repeat(64)
        val local = "local_member"
        val v6Key = "A".repeat(100)
        val expiredKey = "B".repeat(100)
        val leases = InMemoryLeases()
        fun fingerprint(key: String) = RoadmapPrimitives.sha256(key.toByteArray(Charsets.UTF_8))
        leases.save(PeerCapabilityLease(group, "peer_v6", fingerprint(v6Key), setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), now + 60_000, now - 1_000), now)
        leases.save(PeerCapabilityLease(group, "peer_expired", fingerprint(expiredKey), setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), now - 1, now - 60_000), now)
        val inventory = GroupCapabilityInventory(leases) { now }.snapshot(
            group, local, listOf(
                ActiveGroupMemberIdentity(local, "C".repeat(100)),
                ActiveGroupMemberIdentity("peer_v6", v6Key),
                ActiveGroupMemberIdentity("peer_unknown", "D".repeat(100)),
                ActiveGroupMemberIdentity("peer_expired", expiredKey)
            )
        )
        assertEquals(3, inventory.activeMemberCount)
        assertEquals(1, inventory.v6OnlyCount)
        assertEquals(1, inventory.expiredCount)
        assertEquals(1, inventory.unknownCount)
        assertEquals(0, inventory.v7ReadyCount)
        assertFalse(inventory.v7DataTransfersEnabled)
        assertEquals(listOf("peer_expired", "peer_unknown", "peer_v6"), inventory.members.map { it.memberId })
    }

    @Test fun expiredStoredLeaseIsInspectableButNormalLookupRejectsIt() {
        val dir = Files.createTempDirectory("meshnet-capability-expired").toFile()
        try {
            val blobs = FileAtomicBlobPersistence(dir)
            val leases = FileCapabilityLeaseStore(blobs)
            val issuedAt = 4_000_000L
            val now = issuedAt + 2_000L
            val group = "f".repeat(64)
            val key = "Z".repeat(100)
            val fingerprint = RoadmapPrimitives.sha256(key.toByteArray(Charsets.UTF_8))
            val lease = PeerCapabilityLease(
                group, "peer_expired", fingerprint, setOf(6),
                setOf(V7CapabilityProfile.PREVIEW_FEATURE), issuedAt + 1_000L, issuedAt
            )
            assertTrue(leases.save(lease, issuedAt))
            assertNull(leases.find(group, "peer_expired", fingerprint, now))
            assertNotNull(leases.inspect(group, "peer_expired", fingerprint))
            val view = GroupCapabilityInventory(leases) { now }.snapshot(
                group, "local", listOf(ActiveGroupMemberIdentity("peer_expired", key))
            )
            assertEquals(CapabilityNegotiation.State.EXPIRED, view.members.single().state)
            assertFalse(view.v7DataTransfersEnabled)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun completeSignedV7LeaseRequiresExplicitOptInAndCanEnableDataPlane() {
        val now = 3_000_000L
        val group = "e".repeat(64)
        val key = "K".repeat(100)
        val fingerprint = RoadmapPrimitives.sha256(key.toByteArray(Charsets.UTF_8))
        val leases = InMemoryLeases()
        leases.save(
            PeerCapabilityLease(group, "peer", fingerprint, setOf(7), V7CapabilityProfile.REQUIRED_FEATURES, now + 60_000, now),
            now
        )
        val members = listOf(ActiveGroupMemberIdentity("peer", key))
        val defaultOff = GroupCapabilityInventory(leases) { now }.snapshot(group, "local", members)
        assertEquals(1, defaultOff.v7ReadyCount)
        assertFalse(defaultOff.v7DataTransfersEnabled)
        val explicitlyEnabled = GroupCapabilityInventory(leases) { now }.snapshot(
            group, "local", members, v7OptIn = true
        )
        assertEquals(1, explicitlyEnabled.v7ReadyCount)
        assertTrue(explicitlyEnabled.v7DataTransfersEnabled)
    }
}
