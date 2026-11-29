package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class V7CapabilityAnnouncementTest {
    private val group = "a".repeat(64)
    private val publicKey = "K".repeat(100)
    private val memberId = "member_123456789012345678"

    private val crypto = object : CapabilityAnnouncementSigner, CapabilityAnnouncementVerifier {
        override fun sign(domain: String, canonicalPayload: ByteArray): ByteArray =
            RoadmapPrimitives.sha256(domain.toByteArray() + canonicalPayload).toByteArray()
        override fun verify(memberId: String, publicKey: String, domain: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean =
            signature.contentEquals(sign(domain, canonicalPayload))
    }

    @Test fun signedPreviewRoundTripsAndCannotClaimV7Readiness() {
        val now = 2_000_000L
        val created = V7CapabilityAnnouncement.create(
            group, memberId, publicKey, setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), crypto, now
        )!!
        val decoded = V7CapabilityAnnouncement.decode(created.encode())!!
        assertTrue(decoded.verify(crypto, now))
        assertEquals(setOf(6), decoded.versions)
        assertFalse(decoded.features.containsAll(V7CapabilityProfile.REQUIRED_FEATURES))
        val fingerprint = RoadmapPrimitives.sha256(publicKey.toByteArray())
        val lease = PeerCapabilityLease(group, memberId, fingerprint, decoded.versions, decoded.features, decoded.expiresAt, decoded.issuedAt)
        assertEquals(
            CapabilityNegotiation.State.V6_ONLY,
            CapabilityNegotiation { now }.evaluate(group, memberId, fingerprint, lease, V7CapabilityProfile.REQUIRED_FEATURES)
        )
        val tampered = decoded.copy(groupId = "b".repeat(64))
        assertFalse(tampered.verify(crypto, now))
    }

    @Test fun capabilityLeaseRejectsOlderAnnouncementReplay() {
        val dir = Files.createTempDirectory("meshnet-capability-replay").toFile()
        try {
            val blobs = FileAtomicBlobPersistence(dir)
            val leases = FileCapabilityLeaseStore(blobs)
            val fingerprint = RoadmapPrimitives.sha256(publicKey.toByteArray())
            val newer = PeerCapabilityLease(group, memberId, fingerprint, setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), 20_000, 10_000)
            val older = newer.copy(expiresAt = 19_000, issuedAt = 9_000)
            val unissued = newer.copy(issuedAt = 0L)
            assertFalse(leases.save(unissued, 11_000))
            assertTrue(leases.save(newer, 11_000))
            assertFalse(leases.save(older, 11_000))
            assertEquals(10_000L, leases.find(group, memberId, fingerprint, 11_000)!!.issuedAt)
        } finally { dir.deleteRecursively() }
    }


    @Test fun previousCapabilityLeaseBlobFormatIsReadAndUpgradedOnNextWrite() {
        val dir = Files.createTempDirectory("meshnet-capability-v1").toFile()
        try {
            val blobs = FileAtomicBlobPersistence(dir)
            val fingerprint = RoadmapPrimitives.sha256(publicKey.toByteArray())
            val legacy = ByteArrayOutputStream().also { out ->
                DataOutputStream(out).use { data ->
                    data.writeInt(0x4D4E434C); data.writeInt(1); data.writeInt(1)
                    listOf(group, memberId, fingerprint).forEach { RoadmapPrimitives.writeLengthPrefixed(data, it.toByteArray(), 64) }
                    data.writeLong(50_000L); data.writeInt(1); data.writeInt(7)
                    data.writeInt(2)
                    RoadmapPrimitives.writeLengthPrefixed(data, "group-receipt".toByteArray(), 48)
                    RoadmapPrimitives.writeLengthPrefixed(data, "snapshot-v7".toByteArray(), 48)
                }
            }.toByteArray()
            assertTrue(blobs.writeAtomically("v7-capability-leases", legacy))
            val store = FileCapabilityLeaseStore(blobs)
            val legacyLease = store.find(group, memberId, fingerprint, 1_000L)!!
            assertEquals(0L, legacyLease.issuedAt)
            assertEquals(
                CapabilityNegotiation.State.V6_ONLY,
                CapabilityNegotiation { 1_000L }.evaluate(group, memberId, fingerprint, legacyLease, setOf("group-receipt"))
            )
            val replacement = PeerCapabilityLease(
                group, memberId, fingerprint, setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), 60_000L, 2_000L
            )
            assertTrue(store.save(replacement, 3_000L))
            assertEquals(2_000L, store.find(group, memberId, fingerprint, 3_000L)!!.issuedAt)
            val version = java.io.DataInputStream(blobs.read("v7-capability-leases")!!.inputStream()).use { it.readInt(); it.readInt() }
            assertEquals(2, version)
        } finally { dir.deleteRecursively() }
    }


    @Test fun legacyOrUnissuedV7LeaseNeverPassesTheProductionNegotiationGate() {
        val now = 5_000_000L
        val fingerprint = RoadmapPrimitives.sha256(publicKey.toByteArray())
        val legacy = PeerCapabilityLease(
            group, memberId, fingerprint, setOf(7), V7CapabilityProfile.REQUIRED_FEATURES, now + 60_000L, 0L
        )
        assertEquals(
            CapabilityNegotiation.State.V6_ONLY,
            CapabilityNegotiation { now }.evaluate(group, memberId, fingerprint, legacy, V7CapabilityProfile.REQUIRED_FEATURES)
        )
    }

    @Test fun capabilityChunksReassembleAndMalformedKindIsRejected() {
        val announcement = V7CapabilityAnnouncement.create(
            group, memberId, publicKey, setOf(6), setOf(V7CapabilityProfile.PREVIEW_FEATURE), crypto, 2_000_000L
        )!!.encode()
        val chunks = V7TransferChunker.encode(V7TransferKind.CAPABILITY, announcement)!!
        val assembler = V7TransferAssembler { 2_000_001L }
        var complete: CompletedV7Transfer? = null
        chunks.reversed().forEach { chunk ->
            when (val result = assembler.accept(memberId, chunk)) {
                is V7ChunkResult.Complete -> complete = result.transfer
                else -> Unit
            }
        }
        assertNotNull(complete)
        assertEquals(V7TransferKind.CAPABILITY, complete!!.kind)
        assertArrayEquals(announcement, complete!!.bytes)
        assertTrue(assembler.accept(memberId, chunks.first().replace("|C|", "|Z|")) is V7ChunkResult.Rejected)
    }
}
