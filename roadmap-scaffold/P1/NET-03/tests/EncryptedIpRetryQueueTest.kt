package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class EncryptedIpRetryQueueTest {
    private class TestEncryptedBlobPersistence : EncryptedRoadmapBlobPersistence {
        private val rows = linkedMapOf<String, ByteArray>()
        var failWrites = false
        var failReads = false
        var failExists = false

        override fun read(key: String): ByteArray? = if (failReads) null else rows[key]?.copyOf()
        override fun writeAtomically(key: String, value: ByteArray): Boolean {
            if (failWrites) return false
            rows[key] = value.copyOf()
            return true
        }
        override fun delete(key: String): Boolean = rows.remove(key) != null
        override fun exists(key: String): Boolean {
            if (failExists) throw IllegalStateException("SQLite presence lookup unavailable")
            return rows.containsKey(key)
        }
        fun corrupt(key: String, bytes: ByteArray) { rows[key] = bytes.copyOf() }
    }

    private val now = 100_000L
    private val persistence = TestEncryptedBlobPersistence()
    private val store = GroupScopedEncryptedIpRetryStore(persistence)

    private fun packet(
        id: String = "packet_12345678",
        createdAt: Long = now,
        attempts: Int = 1,
        nextAttemptAt: Long = createdAt + 400L,
        body: ByteArray = ByteArray(48) { (it + 1).toByte() }
    ): PersistedIpRetryPacket {
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(body)
        return PersistedIpRetryPacket(
            id = id,
            targetNodeId = "target_node_12345678",
            fragments = listOf("~IP1P|$id|0|1|$encoded"),
            createdAtWallMillis = createdAt,
            attempts = attempts,
            nextAttemptAtWallMillis = nextAttemptAt
        )
    }

    @Test fun encryptedBlobAdapterRoundTripsPacketMetadataAndFragments() {
        val row = packet()
        assertTrue(store.save(listOf(row), now + 100L))
        val loaded = store.load(now + 100L)
        assertTrue(loaded is IpRetryQueueLoadResult.Loaded)
        loaded as IpRetryQueueLoadResult.Loaded
        assertEquals(0, loaded.expiredPackets)
        assertEquals(listOf(row), loaded.packets)
    }

    @Test fun expiredPacketsArePrunedAndTheCleanSnapshotIsCommitted() {
        val savedAt = 2_000L
        val expired = packet(id = "packet_expired01", createdAt = 1_000L, nextAttemptAt = 1_400L)
        val recent = packet(id = "packet_recent001", createdAt = savedAt, nextAttemptAt = savedAt + 400L)
        assertTrue(store.save(listOf(expired, recent), savedAt))
        val loaded = store.load(16_001L)
        assertTrue(loaded is IpRetryQueueLoadResult.Loaded)
        loaded as IpRetryQueueLoadResult.Loaded
        assertEquals(1, loaded.expiredPackets)
        assertEquals(listOf(recent), loaded.packets)
        val secondLoad = store.load(16_001L) as IpRetryQueueLoadResult.Loaded
        assertEquals(0, secondLoad.expiredPackets)
        assertEquals(listOf(recent), secondLoad.packets)
    }

    @Test fun completedPacketLedgerRoundTripsAndExpiresAfterTheDedupeWindow() {
        val row = PersistedIpCompletedPacket("packet_identifier_01", "remote_node_12345678", now)
        assertTrue(store.saveCompletedPackets(listOf(row), now))
        val loaded = store.loadCompletedPackets(now + 100L)
        assertTrue(loaded is IpCompletedPacketsLoadResult.Loaded)
        loaded as IpCompletedPacketsLoadResult.Loaded
        assertEquals(listOf(row), loaded.packets)

        val expired = store.loadCompletedPackets(now + IpRetryQueuePolicy.COMPLETED_PACKET_TTL_MS + 1L)
        assertTrue(expired is IpCompletedPacketsLoadResult.Loaded)
        expired as IpCompletedPacketsLoadResult.Loaded
        assertTrue(expired.packets.isEmpty())
        assertEquals(1, expired.expiredPackets)
    }

    @Test fun completedPacketLedgerRejectsDuplicatesFutureTimesAndCorruptBlobs() {
        val row = PersistedIpCompletedPacket("packet_identifier_01", "remote_node_12345678", now)
        assertFalse(store.saveCompletedPackets(listOf(row, row), now))
        assertFalse(store.saveCompletedPackets(listOf(row.copy(completedAtWallMillis = now + 1L)), now))
        persistence.corrupt("vpn-received-packet-ledger-v1", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertEquals(IpCompletedPacketsLoadResult.Corrupt("completed_invalid_blob"), store.loadCompletedPackets(now))
    }

    @Test fun corruptBlobFailsClosedInsteadOfBecomingAnEmptyQueue() {
        persistence.corrupt("vpn-retry-queue-v1", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val result = store.load(now)
        assertTrue(result is IpRetryQueueLoadResult.Corrupt)
    }

    @Test fun persistencePresenceFailureIsCorruptionNotAnEmptyFirstRun() {
        persistence.failExists = true
        assertEquals(
            IpRetryQueueLoadResult.Corrupt("presence_unavailable"),
            store.load(now)
        )
        assertEquals(
            IpCompletedPacketsLoadResult.Corrupt("completed_presence_unavailable"),
            store.loadCompletedPackets(now)
        )
    }

    @Test fun unreadableCompletedLedgerIsNotTreatedAsAnEmptyFirstRun() {
        val row = PersistedIpCompletedPacket("packet_identifier_01", "remote_node_12345678", now)
        assertTrue(store.saveCompletedPackets(listOf(row), now))
        persistence.failReads = true
        assertEquals(
            IpCompletedPacketsLoadResult.Corrupt("completed_unreadable_blob"),
            store.loadCompletedPackets(now)
        )
    }

    @Test fun retryFragmentMustBindPacketIdIndexAndCanonicalBase64() {
        val wrongId = packet().copy(fragments = listOf("~IP1P|other_packet_123|0|1|AQID"))
        assertFalse(store.save(listOf(wrongId), now))
        val nonCanonical = packet().copy(fragments = listOf("~IP1P|packet_12345678|0|1|AQID="))
        assertFalse(store.save(listOf(nonCanonical), now))
    }

    @Test fun duplicateIdsAndCapacityOverflowAreRejected() {
        val duplicate = packet()
        assertFalse(store.save(listOf(duplicate, duplicate), now))
        val tooMany = (0..IpRetryQueuePolicy.MAX_PENDING_PACKETS).map { index ->
            packet(id = "packet_${index.toString().padStart(8, '0')}")
        }
        assertFalse(store.save(tooMany, now))
    }

    @Test fun futureTimestampsAndInvalidAttemptCountsAreRejected() {
        assertFalse(store.save(listOf(packet(createdAt = now + 1L)), now))
        assertFalse(store.save(listOf(packet(attempts = IpRetryQueuePolicy.MAX_ATTEMPTS + 1)), now))
        assertFalse(store.save(listOf(packet(nextAttemptAt = now - 1L)), now))
    }

    @Test fun persistenceFailureIsReportedAndDoesNotPretendToSave() {
        persistence.failWrites = true
        assertFalse(store.save(listOf(packet()), now))
    }

    @Test fun unreadableExistingBlobIsCorruptionNotFirstRun() {
        persistence.corrupt("vpn-retry-queue-v1", byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0))
        persistence.failReads = true
        val result = store.load(now)
        assertEquals(IpRetryQueueLoadResult.Corrupt("unreadable_blob"), result)
    }
}
