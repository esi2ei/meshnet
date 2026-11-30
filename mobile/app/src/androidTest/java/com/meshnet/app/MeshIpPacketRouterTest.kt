package com.meshnet.app

import android.util.Base64
import com.meshnet.app.roadmap.EncryptedRoadmapBlobPersistence
import com.meshnet.app.roadmap.GroupScopedEncryptedIpRetryStore
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MeshIpPacketRouterTest {
    @Test fun reportsVpnPacketDropsImmediatelyAndRateLimitsRepeatedEvents() {
        var now = 1_000L
        val reportedCounts = mutableListOf<Long>()
        val reporter = MeshVpnPacketDropReporter(
            nowMillis = { now },
            onReport = { reportedCounts.add(it) },
            reportIntervalMillis = 5_000L
        )

        assertEquals(1L, reporter.recordDrop())
        for (expected in 2L..5L) {
            assertEquals(expected, reporter.recordDrop())
        }
        assertEquals(listOf(1L), reportedCounts)

        now += 4_999L
        assertEquals(6L, reporter.recordDrop())
        assertEquals(listOf(1L), reportedCounts)

        now += 1L
        assertEquals(7L, reporter.recordDrop())
        assertEquals(listOf(1L, 7L), reportedCounts)
    }

    @Test fun rejectsInvalidVpnPacketDropReportIntervals() {
        try {
            MeshVpnPacketDropReporter(
                nowMillis = { 0L },
                onReport = {},
                reportIntervalMillis = 0L
            )
            fail("A zero report interval must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: the diagnostic limiter must not emit an event for every packet.
        }
    }
    @Test fun nodeAddressIsStableAndInsideTheOverlayPrefix() {
        val node = "AAAAAAAAAAAAAAAAAAAAAA"
        assertEquals(MeshIpAddress.forNodeId(node), MeshIpAddress.forNodeId(node))
        assertTrue(MeshIpAddress.isOverlayAddress(MeshIpAddress.forNodeId(node)))
        assertFalse(MeshIpAddress.isOverlayAddress("8.8.8.8"))
    }

    @Test fun parsesOnlyCanonicalDottedDecimalIpv4Addresses() {
        assertArrayEquals(byteArrayOf(100, 64, 0, 1), MeshIpAddress.parse("100.64.0.1"))
        assertNull(MeshIpAddress.parse("+100.64.0.1"))
        assertNull(MeshIpAddress.parse("100.064.0.1"))
        assertNull(MeshIpAddress.parse("100.64. 0.1"))
        assertNull(MeshIpAddress.parse("100.64.-0.1"))
        assertNull(MeshIpAddress.parse("256.64.0.1"))
    }

    @Test fun fragmentsAndReassemblesIpv4PacketOutOfOrder() {
        val a = "source_node_12345678"
        val b = "target_node_12345678"
        val aIp = MeshIpAddress.forNodeId(a)
        val bIp = MeshIpAddress.forNodeId(b)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(a, aIp, { _, m -> frames.add(m); true }) { true }
        val receiver = MeshIpPacketRouter(b, bIp, { _, _ -> true }) { delivered.add(it) }
        sender.accept(b, receiver.announcement())
        receiver.accept(a, sender.announcement())
        val packet = ipv4Packet(aIp, bIp, 400)
        assertTrue(sender.send(packet))
        assertTrue(frames.size > 1)
        assertTrue(frames.all { it.toByteArray(Charsets.UTF_8).size <= MeshIpPacketRouter.MAX_PAYLOAD_BYTES })
        frames.reversed().forEach { receiver.accept(a, it) }
        assertEquals(1, delivered.size)
        assertArrayEquals(packet, delivered.single())
    }

    @Test fun rejectsPacketWhenTransportOriginDoesNotOwnItsSourceIp() {
        val a = "source_node_12345678"
        val attacker = "attacker_node_12345678"
        val b = "target_node_12345678"
        val aIp = MeshIpAddress.forNodeId(a)
        val bIp = MeshIpAddress.forNodeId(b)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(a, aIp, { _, m -> frames.add(m); true }) { true }
        val receiver = MeshIpPacketRouter(b, bIp, { _, _ -> true }) { delivered.add(it) }
        sender.accept(b, receiver.announcement())
        receiver.accept(a, sender.announcement())
        assertTrue(sender.send(ipv4Packet(aIp, bIp, 32)))
        frames.forEach { receiver.accept(attacker, it) }
        assertTrue(delivered.isEmpty())
    }

    @Test fun rejectsAddressAnnouncementThatDoesNotMatchItsDeviceIdentity() {
        val local = "local_node_12345678"
        val remote = "remote_node_12345678"
        val localIp = MeshIpAddress.forNodeId(local)
        val router = MeshIpPacketRouter(local, localIp, { _, _ -> true }) { true }
        router.accept(remote, "~IP1A|100.64.0.77")
        assertEquals(0, router.knownNodeCount())
        assertNull(router.addressForNode(remote))
    }

    @Test fun localPacketsAreLoopedBackIntoTheTunStack() {
        val local = "local_node_12345678"
        val localIp = MeshIpAddress.forNodeId(local)
        val delivered = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(local, localIp, { _, _ -> true }) { delivered.add(it) }
        val packet = ipv4Packet(localIp, localIp, 8)
        assertTrue(router.send(packet))
        assertArrayEquals(packet, delivered.single())
    }


    @Test fun acceptsAndReassemblesAnIpv4PacketAtThe1500ByteMtuBoundary() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, message -> frames.add(message); true }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { delivered.add(it) }
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())

        val packet = ipv4Packet(senderIp, receiverIp, MeshIpPacketRouter.MAX_PACKET_BYTES - 28)
        assertEquals(MeshIpPacketRouter.MAX_PACKET_BYTES, packet.size)
        assertTrue(sender.send(packet))
        frames.forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
        assertArrayEquals(packet, delivered.single())
    }

    @Test fun rejectsIpv4PacketsOutsideLengthAndHeaderBounds() {
        val node = "local_node_12345678"
        val localIp = MeshIpAddress.forNodeId(node)
        val router = MeshIpPacketRouter(node, localIp, { _, _ -> true }) { true }
        val valid = ipv4Packet(localIp, localIp, 8)

        assertFalse(router.send(ByteArray(0)))
        assertFalse(router.send(ByteArray(1)))
        assertFalse(router.send(ByteArray(19)))
        assertFalse(router.send(ByteArray(MeshIpPacketRouter.MAX_PACKET_BYTES + 1).apply {
            valid.copyInto(this)
        }))
        assertFalse(router.send(valid.copyOf().apply { this[0] = 0x65 })) // IPv6 version nibble
        assertFalse(router.send(valid.copyOf().apply { this[0] = 0x44 })) // IHL below 20 bytes
        assertFalse(router.send(valid.copyOf().apply { this[3] = (this[3].toInt() - 1).toByte() }))
    }

    @Test fun partialFragmentTransportFailureIsReportedAndDoesNotStopRemainingAttempts() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var attempts = 0
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, _ ->
            attempts += 1
            attempts != 2
        }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { true }
        sender.accept(receiverId, receiver.announcement())

        val packet = ipv4Packet(senderIp, receiverIp, 400)
        val expectedFragments = (packet.size + MeshIpPacketRouter.FRAGMENT_BYTES - 1) /
            MeshIpPacketRouter.FRAGMENT_BYTES
        assertTrue(sender.send(packet)) // accepted into the bounded retry queue
        assertEquals("Every fragment is attempted even after a partial transport failure", expectedFragments, attempts)
        assertEquals(1, sender.pendingPacketCount())
    }

    @Test fun packetIsAcknowledgedAfterDeliveryAndDuplicateFragmentsAreNotRedelivered() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 10_000L
        val outbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(
            senderId, senderIp,
            { _, message -> outbound.add(message); true },
            nowMillis = { now },
            deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp,
            { _, message -> acknowledgements.add(message); true },
            nowMillis = { now },
            deliverPacket = { delivered.add(it) }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 400)

        assertTrue(sender.send(packet))
        val firstTransmission = outbound.toList()
        firstTransmission.forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
        assertEquals(1, acknowledgements.size)
        assertTrue(acknowledgements.single().startsWith("~IP1K|"))
        sender.accept(receiverId, acknowledgements.single())
        assertEquals(0, sender.pendingPacketCount())

        // The same packet fragments may reappear after an ACK is lost. The receiver must
        // repeat the ACK without delivering the IP datagram to the TUN stack twice.
        now += 400L
        receiver.accept(senderId, firstTransmission.first())
        assertEquals(2, acknowledgements.size)
        assertEquals(1, delivered.size)
    }

    @Test fun encryptedRetryQueueRestoresAfterRouterRestartAndCommitsAckRemoval() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var monotonicNow = 30_000L
        var wallNow = 1_000_000L
        fun newPersistence(): EncryptedRoadmapBlobPersistence = object : EncryptedRoadmapBlobPersistence {
            private val rows = linkedMapOf<String, ByteArray>()
            override fun read(key: String): ByteArray? = rows[key]?.copyOf()
            override fun writeAtomically(key: String, value: ByteArray): Boolean { rows[key] = value.copyOf(); return true }
            override fun delete(key: String): Boolean = rows.remove(key) != null
            override fun exists(key: String): Boolean = rows.containsKey(key)
        }
        val retryStore = GroupScopedEncryptedIpRetryStore(newPersistence())
        val receiverStore = GroupScopedEncryptedIpRetryStore(newPersistence())
        val firstOutbound = mutableListOf<String>()
        val retryOutbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val senderBeforeRestart = MeshIpPacketRouter(
            senderId, senderIp, { _, frame -> firstOutbound.add(frame); true },
            nowMillis = { monotonicNow }, deliverPacket = { true },
            retryQueueStore = retryStore, wallClockMillis = { wallNow }
        )
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp, { _, frame -> acknowledgements.add(frame); true },
            nowMillis = { monotonicNow }, deliverPacket = { delivered.add(it) },
            retryQueueStore = receiverStore, wallClockMillis = { wallNow }
        )
        senderBeforeRestart.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, senderBeforeRestart.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 20)
        assertTrue(senderBeforeRestart.send(packet))
        val firstFragments = firstOutbound.filter { it.startsWith("~IP1P|") }
        assertEquals(1, firstFragments.size)
        firstFragments.forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
        assertEquals(1, senderBeforeRestart.pendingPacketCount())

        // Both processes die after receiver delivery but before the sender receives the ACK.
        // The receiver's encrypted ledger must suppress redelivery after its own restart.
        monotonicNow += 100L
        wallNow += 100L
        val receiverAfterRestartAcks = mutableListOf<String>()
        val receiverAfterRestart = MeshIpPacketRouter(
            receiverId, receiverIp, { _, frame -> receiverAfterRestartAcks.add(frame); true },
            nowMillis = { monotonicNow }, deliverPacket = { delivered.add(it) },
            retryQueueStore = receiverStore, wallClockMillis = { wallNow }
        )
        val senderAfterRestart = MeshIpPacketRouter(
            senderId, senderIp, { _, frame -> retryOutbound.add(frame); true },
            nowMillis = { monotonicNow }, deliverPacket = { true },
            retryQueueStore = retryStore, wallClockMillis = { wallNow }
        )
        senderAfterRestart.accept(receiverId, receiverAfterRestart.announcement())
        assertEquals(1, senderAfterRestart.pendingPacketCount())
        monotonicNow += 300L
        wallNow += 300L
        assertEquals(1, senderAfterRestart.tick(monotonicNow))
        retryOutbound.filter { it.startsWith("~IP1P|") }.forEach { receiverAfterRestart.accept(senderId, it) }
        assertEquals("Receiver restart must not redeliver an already completed packet", 1, delivered.size)
        assertTrue(receiverAfterRestartAcks.isNotEmpty())
        senderAfterRestart.accept(receiverId, receiverAfterRestartAcks.last())
        assertEquals(0, senderAfterRestart.pendingPacketCount())
        val loaded = retryStore.load(wallNow)
        assertTrue(loaded is com.meshnet.app.roadmap.IpRetryQueueLoadResult.Loaded)
        assertTrue((loaded as com.meshnet.app.roadmap.IpRetryQueueLoadResult.Loaded).packets.isEmpty())
        val received = receiverStore.loadCompletedPackets(wallNow)
        assertTrue(received is com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded)
        assertEquals(1, (received as com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded).packets.size)
    }

    @Test fun receiverWithholdsAckUntilTheCompletedPacketLedgerCommitSucceeds() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 50_000L
        var wallNow = 2_000_000L
        var failWrites = true
        val rows = linkedMapOf<String, ByteArray>()
        val persistence = object : EncryptedRoadmapBlobPersistence {
            override fun read(key: String): ByteArray? = rows[key]?.copyOf()
            override fun writeAtomically(key: String, value: ByteArray): Boolean {
                if (failWrites) return false
                rows[key] = value.copyOf()
                return true
            }
            override fun delete(key: String): Boolean = rows.remove(key) != null
            override fun exists(key: String): Boolean = rows.containsKey(key)
        }
        val receiverStore = GroupScopedEncryptedIpRetryStore(persistence)
        val outbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, frame -> outbound.add(frame); true }) { true }
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp, { _, frame -> acknowledgements.add(frame); true },
            nowMillis = { now }, deliverPacket = { delivered.add(it) },
            retryQueueStore = receiverStore, wallClockMillis = { wallNow }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 20)))
        val fragment = outbound.single { it.startsWith("~IP1P|") }

        receiver.accept(senderId, fragment)
        assertEquals(1, delivered.size)
        assertTrue("ACK must wait for durable replay-state commit", acknowledgements.isEmpty())

        now += 400L
        wallNow += 400L
        receiver.accept(senderId, fragment)
        assertEquals("Failed persistence must still suppress in-process redelivery", 1, delivered.size)
        assertTrue(acknowledgements.isEmpty())

        failWrites = false
        now += 400L
        wallNow += 400L
        receiver.accept(senderId, fragment)
        assertEquals(1, delivered.size)
        assertEquals(1, acknowledgements.size)
    }

    @Test fun receiverDoesNotAckOrPersistWhenTunWriteFailsAndRecoversOnRetry() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 70_000L
        var wallNow = 2_500_000L
        var tunWriteSucceeds = false
        val rows = linkedMapOf<String, ByteArray>()
        val persistence = object : EncryptedRoadmapBlobPersistence {
            override fun read(key: String): ByteArray? = rows[key]?.copyOf()
            override fun writeAtomically(key: String, value: ByteArray): Boolean {
                rows[key] = value.copyOf()
                return true
            }
            override fun delete(key: String): Boolean = rows.remove(key) != null
            override fun exists(key: String): Boolean = rows.containsKey(key)
        }
        val receiverStore = GroupScopedEncryptedIpRetryStore(persistence)
        val outbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val tunWriteAttempts = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(
            senderId, senderIp, { _, frame -> outbound.add(frame); true },
            nowMillis = { now }, deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp, { _, frame -> acknowledgements.add(frame); true },
            nowMillis = { now },
            wallClockMillis = { wallNow },
            retryQueueStore = receiverStore,
            deliverPacket = { packet ->
                tunWriteAttempts.add(packet.copyOf())
                tunWriteSucceeds
            }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 20)
        assertTrue(sender.send(packet))
        val firstTransmission = outbound.toList()
        assertTrue(firstTransmission.isNotEmpty())

        firstTransmission.forEach { receiver.accept(senderId, it) }
        assertEquals(1, tunWriteAttempts.size)
        assertTrue("A failed TUN write must not produce an ACK", acknowledgements.isEmpty())
        val afterFailedWrite = receiverStore.loadCompletedPackets(wallNow)
        assertTrue(afterFailedWrite is com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded)
        assertTrue(
            "A failed TUN write must not commit a completed-packet replay marker",
            (afterFailedWrite as com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded).packets.isEmpty()
        )

        // The sender's bounded retry must retain and retransmit the packet while no ACK exists.
        now += 401L
        wallNow += 401L
        assertEquals(1, sender.tick(now))
        val retryTransmission = outbound.drop(firstTransmission.size).filter { it.startsWith("~IP1P|") }
        assertTrue("A missing ACK must cause the sender to retransmit the packet", retryTransmission.isNotEmpty())

        tunWriteSucceeds = true
        retryTransmission.forEach { receiver.accept(senderId, it) }
        assertEquals(2, tunWriteAttempts.size)
        assertEquals(1, acknowledgements.size)
        sender.accept(receiverId, acknowledgements.single())
        assertEquals(0, sender.pendingPacketCount())
        val afterSuccessfulRetry = receiverStore.loadCompletedPackets(wallNow)
        assertTrue(afterSuccessfulRetry is com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded)
        assertEquals(
            1,
            (afterSuccessfulRetry as com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded).packets.size
        )

        now += 400L
        receiver.accept(senderId, retryTransmission.single())
        assertEquals("A committed duplicate must be re-ACKed without another TUN write", 2, tunWriteAttempts.size)
        assertEquals(2, acknowledgements.size)
    }

    @Test fun localLoopbackRejectsWhenTunWriteFails() {
        val nodeId = "local_node_12345678"
        val localIp = MeshIpAddress.forNodeId(nodeId)
        val router = MeshIpPacketRouter(
            nodeId, localIp, { _, _ -> true },
            deliverPacket = { false }
        )
        assertFalse(router.send(ipv4Packet(localIp, localIp, 8)))
    }

    @Test fun receiverReplayLedgerAtCapacityFailsClosedWithoutEvictingLiveRecords() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 80_000L
        val wallNow = 3_000_000L
        val rows = linkedMapOf<String, ByteArray>()
        val persistence = object : EncryptedRoadmapBlobPersistence {
            override fun read(key: String): ByteArray? = rows[key]?.copyOf()
            override fun writeAtomically(key: String, value: ByteArray): Boolean {
                rows[key] = value.copyOf()
                return true
            }
            override fun delete(key: String): Boolean = rows.remove(key) != null
            override fun exists(key: String): Boolean = rows.containsKey(key)
        }
        val receiverStore = GroupScopedEncryptedIpRetryStore(persistence)
        val outbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val status = mutableListOf<String>()
        val capacity = com.meshnet.app.roadmap.IpRetryQueuePolicy.MAX_COMPLETED_PACKETS
        val sender = MeshIpPacketRouter(
            senderId, senderIp, { _, frame -> outbound.add(frame); true },
            nowMillis = { now }, deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp, { _, frame -> acknowledgements.add(frame); true },
            nowMillis = { now }, onTransportStatus = { status.add(it) },
            retryQueueStore = receiverStore, wallClockMillis = { wallNow },
            deliverPacket = { delivered.add(it) }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())

        var firstCompletedPacketId: String? = null
        repeat(capacity) { completedCount ->
            outbound.clear()
            acknowledgements.clear()
            assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 1)))
            val fragment = outbound.single { it.startsWith("~IP1P|") }
            if (completedCount == 0) firstCompletedPacketId = fragment.split('|')[1]
            receiver.accept(senderId, fragment)
            assertEquals(completedCount + 1, delivered.size)
            assertEquals(1, acknowledgements.size)
            sender.accept(receiverId, acknowledgements.single())
        }

        val before = receiverStore.loadCompletedPackets(wallNow)
        assertTrue(before is com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded)
        before as com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded
        assertEquals(capacity, before.packets.size)
        assertTrue(before.packets.any { it.packetId == firstCompletedPacketId })

        // A full replay ledger must not evict live evidence to admit another delivery.
        outbound.clear()
        acknowledgements.clear()
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 1)))
        val overflowFragment = outbound.single { it.startsWith("~IP1P|") }
        receiver.accept(senderId, overflowFragment)
        assertEquals(capacity, delivered.size)
        assertTrue("A packet must not be ACKed without durable replay capacity", acknowledgements.isEmpty())
        assertTrue(status.any { it.contains("replay ledger is full") })

        val after = receiverStore.loadCompletedPackets(wallNow)
        assertTrue(after is com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded)
        after as com.meshnet.app.roadmap.IpCompletedPacketsLoadResult.Loaded
        assertEquals(before.packets, after.packets)
    }

    @Test fun missingFragmentIsRetriedAndCompletedWithinBoundedAttemptWindow() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 20_000L
        var firstAttempt = true
        val outbound = mutableListOf<String>()
        val acknowledgements = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(
            senderId, senderIp,
            { _, message ->
                val index = message.split('|').getOrNull(2)?.toIntOrNull()
                if (firstAttempt && index == 1) false else { outbound.add(message); true }
            },
            nowMillis = { now },
            deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp,
            { _, message -> acknowledgements.add(message); true },
            nowMillis = { now },
            deliverPacket = { delivered.add(it) }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 400)

        assertTrue(sender.send(packet))
        val initialCount = outbound.size
        assertTrue(initialCount > 1)
        outbound.toList().forEach { receiver.accept(senderId, it) }
        assertTrue(delivered.isEmpty())
        assertTrue(acknowledgements.isEmpty())
        assertEquals(1, sender.pendingPacketCount())

        firstAttempt = false
        now += 401L
        assertEquals(1, sender.tick())
        assertTrue(outbound.size > initialCount)
        outbound.drop(initialCount).forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
        assertEquals(1, acknowledgements.size)
        sender.accept(receiverId, acknowledgements.single())
        assertEquals(0, sender.pendingPacketCount())
    }

    @Test fun sendAdmissionDistinguishesQueueFullFromPermanentRejection() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val router = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        router.accept(receiverId, "~IP1A|$receiverIp")
        val packet = ipv4Packet(senderIp, receiverIp, 8)
        val capacity = com.meshnet.app.roadmap.IpRetryQueuePolicy.MAX_PENDING_PACKETS

        repeat(capacity) {
            assertEquals(MeshIpPacketSendResult.ACCEPTED, router.sendWithResult(packet))
        }
        assertEquals(MeshIpPacketSendResult.QUEUE_FULL, router.sendWithResult(packet))
        assertEquals(MeshIpPacketSendResult.REJECTED, router.sendWithResult(ByteArray(0)))

        val missingRoute = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        assertEquals(MeshIpPacketSendResult.REJECTED, missingRoute.sendWithResult(packet))
    }

    @Test fun packetAdmissionSessionNeverSendsThroughReplacementGroupRouter() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val originalRouter = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        val replacementRouter = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        originalRouter.accept(receiverId, "~IP1A|$receiverIp")
        replacementRouter.accept(receiverId, "~IP1A|$receiverIp")

        val activeRouter = AtomicReference<MeshIpPacketRouter?>(originalRouter)
        val session = MeshIpPacketAdmissionSession(originalRouter) {
            activeRouter.get() === originalRouter
        }
        val packet = ipv4Packet(senderIp, receiverIp, 8)

        // The group switch completes before this packet is admitted/retried.
        activeRouter.set(replacementRouter)
        assertEquals(MeshIpPacketSendResult.CANCELLED, session.send(packet))
        assertEquals(MeshIpPacketQueueWaitResult.CANCELLED, session.awaitCapacity(20L) { true })
        assertEquals(0, originalRouter.pendingPacketCount())
        assertEquals("A held packet must never be dispatched through the replacement group",
            0, replacementRouter.pendingPacketCount())
    }

    @Test fun queueCapacityWaitWakesAfterDurableAckRemoval() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val outbound = mutableListOf<String>()
        val router = MeshIpPacketRouter(senderId, senderIp, { _, frame -> outbound.add(frame); true }) { true }
        router.accept(receiverId, "~IP1A|$receiverIp")
        val packet = ipv4Packet(senderIp, receiverIp, 8)
        val capacity = com.meshnet.app.roadmap.IpRetryQueuePolicy.MAX_PENDING_PACKETS
        repeat(capacity) {
            assertEquals(MeshIpPacketSendResult.ACCEPTED, router.sendWithResult(packet))
        }
        val firstPacketId = outbound.first().split('|')[1]
        assertEquals(MeshIpPacketSendResult.QUEUE_FULL, router.sendWithResult(packet))

        val started = CountDownLatch(1)
        val result = AtomicReference<MeshIpPacketQueueWaitResult?>(null)
        val waiter = Thread {
            started.countDown()
            result.set(router.awaitPendingQueueCapacity(2_000L) { true })
        }
        waiter.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        while (waiter.state == Thread.State.RUNNABLE && System.nanoTime() < waitDeadline) {
            Thread.yield()
        }
        assertTrue("The TUN producer should wait while the retry queue is full",
            waiter.state == Thread.State.TIMED_WAITING || waiter.state == Thread.State.WAITING)

        assertTrue(router.accept(receiverId, "~IP1K|$firstPacketId"))
        waiter.join(2_000L)
        assertFalse("ACK removal must wake the capacity waiter", waiter.isAlive)
        assertEquals(MeshIpPacketQueueWaitResult.AVAILABLE, result.get())
        assertEquals(capacity - 1, router.pendingPacketCount())
        assertEquals(MeshIpPacketSendResult.ACCEPTED, router.sendWithResult(packet))
        assertEquals(capacity, router.pendingPacketCount())
    }

    @Test fun queueCapacityWaitTimesOutAndCanBeCancelledWithoutStayingBlocked() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val router = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        router.accept(receiverId, "~IP1A|$receiverIp")
        val packet = ipv4Packet(senderIp, receiverIp, 8)
        repeat(com.meshnet.app.roadmap.IpRetryQueuePolicy.MAX_PENDING_PACKETS) {
            assertEquals(MeshIpPacketSendResult.ACCEPTED, router.sendWithResult(packet))
        }
        assertEquals(MeshIpPacketQueueWaitResult.TIMED_OUT, router.awaitPendingQueueCapacity(20L) { true })

        val keepWaiting = AtomicBoolean(true)
        val started = CountDownLatch(1)
        val result = AtomicReference<MeshIpPacketQueueWaitResult?>(null)
        val waiter = Thread {
            started.countDown()
            result.set(router.awaitPendingQueueCapacity(5_000L) { keepWaiting.get() })
        }
        waiter.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        while (waiter.state == Thread.State.RUNNABLE && System.nanoTime() < waitDeadline) {
            Thread.yield()
        }
        assertTrue(waiter.state == Thread.State.TIMED_WAITING || waiter.state == Thread.State.WAITING)
        keepWaiting.set(false)
        router.wakePendingQueueWaiters()
        waiter.join(1_000L)
        assertFalse("Stopping the VPN must wake the capacity waiter", waiter.isAlive)
        assertEquals(MeshIpPacketQueueWaitResult.CANCELLED, result.get())
    }

    @Test fun tunAdmissionWaitsOnlyForQueueFullAndRetriesTheHeldPacket() {
        var attempts = 0
        var waits = 0
        var now = 1_000L
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = {
                attempts++
                if (attempts == 1) MeshIpPacketSendResult.QUEUE_FULL else MeshIpPacketSendResult.ACCEPTED
            },
            awaitCapacity = { remaining, keepWaiting ->
                waits++
                assertEquals(16_000L, remaining)
                now += 25L
                if (keepWaiting()) MeshIpPacketQueueWaitResult.AVAILABLE
                else MeshIpPacketQueueWaitResult.CANCELLED
            },
            isActive = { true },
            nowMillis = { now },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertTrue(accepted)
        assertEquals(2, attempts)
        assertEquals(1, waits)
        assertEquals(0, drops)
    }

    @Test fun tunAdmissionRejectsPermanentFailureImmediatelyAndReportsOneDrop() {
        var waits = 0
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = { MeshIpPacketSendResult.REJECTED },
            awaitCapacity = { _, _ ->
                waits++
                MeshIpPacketQueueWaitResult.AVAILABLE
            },
            isActive = { true },
            nowMillis = { 1_000L },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertFalse(accepted)
        assertEquals(0, waits)
        assertEquals(1, drops)
    }

    @Test fun tunAdmissionDropsOnceWhenBoundedQueueWaitExpires() {
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = { MeshIpPacketSendResult.QUEUE_FULL },
            awaitCapacity = { _, _ -> MeshIpPacketQueueWaitResult.TIMED_OUT },
            isActive = { true },
            nowMillis = { 1_000L },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertFalse(accepted)
        assertEquals(1, drops)
    }

    @Test fun tunAdmissionDoesNotReportDropWhenCapturedRouterWasReplacedBeforeSend() {
        var waits = 0
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = { MeshIpPacketSendResult.CANCELLED },
            awaitCapacity = { _, _ ->
                waits++
                MeshIpPacketQueueWaitResult.TIMED_OUT
            },
            isActive = { true },
            nowMillis = { 1_000L },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertFalse(accepted)
        assertEquals(0, waits)
        assertEquals(0, drops)
    }

    @Test fun tunAdmissionDoesNotReportDropWhenVpnStopsDuringBackpressureWait() {
        var active = true
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = { MeshIpPacketSendResult.QUEUE_FULL },
            awaitCapacity = { _, keepWaiting ->
                active = false
                if (keepWaiting()) MeshIpPacketQueueWaitResult.AVAILABLE
                else MeshIpPacketQueueWaitResult.CANCELLED
            },
            isActive = { active },
            nowMillis = { 1_000L },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertFalse(accepted)
        assertEquals(0, drops)
    }

    @Test fun tunAdmissionDoesNotReportDropWhenOverlayDetachesDuringBackpressureWait() {
        var vpnRunning = true
        var overlayActive = true
        var drops = 0
        val accepted = MeshVpnPacketAdmission.submit(
            trySend = { MeshIpPacketSendResult.QUEUE_FULL },
            awaitCapacity = { _, _ ->
                // Model group switch: the old router detaches before VPN cleanup completes.
                overlayActive = false
                MeshIpPacketQueueWaitResult.CANCELLED
            },
            isActive = { vpnRunning },
            nowMillis = { 1_000L },
            timeoutMillis = 16_000L,
            onDrop = { drops++ }
        )
        assertFalse(accepted)
        assertTrue("The VPN may still be running during overlay detach", vpnRunning)
        assertFalse(overlayActive)
        assertEquals(0, drops)
    }

    @Test fun outboundIpPacketRetriesExpireAfterTheConfiguredAttemptLimit() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 30_000L
        val statuses = mutableListOf<String>()
        val sender = MeshIpPacketRouter(
            senderId, senderIp, { _, _ -> true },
            nowMillis = { now },
            onTransportStatus = statuses::add,
            deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { true }
        sender.accept(receiverId, receiver.announcement())
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 8)))
        assertEquals(1, sender.pendingPacketCount())

        now += 401L; sender.tick() // retry 2
        now += 801L; sender.tick() // retry 3
        now += 1_601L; sender.tick() // retry 4
        assertEquals(1, sender.pendingPacketCount())
        now += 1_601L; sender.tick() // terminal expiry after four total attempts
        assertEquals(0, sender.pendingPacketCount())
        assertTrue(statuses.any { it.contains("failed after 4 bounded attempts") })
    }

    @Test fun mtuMinusOnePacketIsAccepted() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val router = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { true }
        router.accept(receiverId, receiver.announcement())
        val packet = ipv4Packet(
            senderIp, receiverIp,
            MeshIpPacketRouter.MAX_PACKET_BYTES - 1 - 28
        )
        assertEquals(MeshIpPacketRouter.MAX_PACKET_BYTES - 1, packet.size)
        assertTrue(router.send(packet))
    }

    @Test fun outboundIpPacketRetryQueueHasAHardCapacity() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, _ -> true }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { true }
        sender.accept(receiverId, receiver.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 8)

        repeat(32) { assertTrue(sender.send(packet)) }
        assertEquals(32, sender.pendingPacketCount())
        assertFalse(sender.send(packet))
        assertEquals(32, sender.pendingPacketCount())
    }

    @Test fun retryTickDispatchesAtMostOnePacketToBoundHandlerWork() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        var now = 40_000L
        val outbound = mutableListOf<String>()
        val sender = MeshIpPacketRouter(
            senderId, senderIp, { _, message -> outbound.add(message); true },
            nowMillis = { now },
            deliverPacket = { true }
        )
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { true }
        sender.accept(receiverId, receiver.announcement())
        val packet = ipv4Packet(senderIp, receiverIp, 400)
        val fragmentsPerPacket = (packet.size + MeshIpPacketRouter.FRAGMENT_BYTES - 1) /
            MeshIpPacketRouter.FRAGMENT_BYTES

        assertTrue(sender.send(packet))
        assertTrue(sender.send(packet))
        assertEquals(fragmentsPerPacket * 2, outbound.size)
        now += 401L
        assertEquals(1, sender.tick())
        assertEquals(fragmentsPerPacket * 3, outbound.size)
        assertEquals(1, sender.tick())
        assertEquals(fragmentsPerPacket * 4, outbound.size)
        assertEquals(2, sender.pendingPacketCount())
    }

    @Test fun oversizedAndEmptyFragmentsAreIgnoredWithoutCreatingDeliverablePackets() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, message -> frames.add(message); true }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { delivered.add(it) }
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())

        val oversized = Base64.encodeToString(ByteArray(MeshIpPacketRouter.FRAGMENT_BYTES + 1), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        receiver.accept(senderId, "~IP1P|fragment_invalid_01|0|1|$oversized")
        receiver.accept(senderId, "~IP1P|fragment_invalid_02|0|1|")
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 16)))
        frames.forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
    }

    private fun ipv4Packet(source: String, destination: String, payloadSize: Int): ByteArray {
        val packet = ByteArray(20 + 8 + payloadSize)
        packet[0] = 0x45
        packet[2] = ((packet.size ushr 8) and 0xff).toByte()
        packet[3] = (packet.size and 0xff).toByte()
        packet[8] = 64
        packet[9] = 17
        MeshIpAddress.parse(source)!!.copyInto(packet, 12)
        MeshIpAddress.parse(destination)!!.copyInto(packet, 16)
        packet[20] = 0x12
        packet[21] = 0x34
        packet[22] = 0x56
        packet[23] = 0x78
        val udpLength = 8 + payloadSize
        packet[24] = ((udpLength ushr 8) and 0xff).toByte()
        packet[25] = (udpLength and 0xff).toByte()
        setIpv4Checksum(packet)
        return packet
    }

    @Test fun conflictingDuplicateFragmentDiscardsItsAssembly() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, message -> frames.add(message); true }) { true }
        val receiver = MeshIpPacketRouter(receiverId, receiverIp, { _, _ -> true }) { delivered.add(it) }
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 400)))

        val first = frames.first().split('|', limit = 5)
        val alteredBytes = Base64.decode(first[4], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        alteredBytes[0] = (alteredBytes[0].toInt() xor 0x01).toByte()
        val alteredChunk = Base64.encodeToString(
            alteredBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val conflicting = "${first[0]}|${first[1]}|${first[2]}|${first[3]}|$alteredChunk"

        receiver.accept(senderId, frames.first())
        receiver.accept(senderId, conflicting)
        frames.drop(1).forEach { receiver.accept(senderId, it) }

        assertTrue(delivered.isEmpty())
    }

    @Test fun expiresIncompleteIpPacketAssembliesUsingMonotonicClock() {
        val senderId = "source_node_12345678"
        val receiverId = "target_node_12345678"
        val senderIp = MeshIpAddress.forNodeId(senderId)
        val receiverIp = MeshIpAddress.forNodeId(receiverId)
        val frames = mutableListOf<String>()
        val delivered = mutableListOf<ByteArray>()
        var now = 1_000L
        val sender = MeshIpPacketRouter(senderId, senderIp, { _, message -> frames.add(message); true }) { true }
        val receiver = MeshIpPacketRouter(
            receiverId, receiverIp, { _, _ -> true },
            nowMillis = { now },
            deliverPacket = { delivered.add(it) }
        )
        sender.accept(receiverId, receiver.announcement())
        receiver.accept(senderId, sender.announcement())
        assertTrue(sender.send(ipv4Packet(senderIp, receiverIp, 400)))

        receiver.accept(senderId, frames.first())
        now += 15_001L
        frames.drop(1).forEach { receiver.accept(senderId, it) }
        assertTrue(delivered.isEmpty())

        frames.forEach { receiver.accept(senderId, it) }
        assertEquals(1, delivered.size)
    }

    @Test fun doesNotForwardDnsResponsesOrUnsupportedOpcodesAsQueries() {
        val node = "AAAAAAAAAAAAAAAAAAAAAA"
        val localIp = MeshIpAddress.forNodeId(node)
        var forwarded = 0
        val delivered = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(
            node, localIp, { _, _ -> true },
            forwardDnsQuery = { forwarded++; ByteArray(12) },
            deliverPacket = { delivered.add(it) }
        )
        val responseShapedPacket = dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, "example.com")
            .apply { this[30] = 0x81.toByte() }
        val unsupportedOpcodePacket = dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, "example.com")
            .apply { this[30] = 0x09.toByte() }

        assertTrue(router.send(responseShapedPacket))
        assertTrue(router.send(unsupportedOpcodePacket))
        assertEquals(0, forwarded)
        assertTrue(delivered.isEmpty())
    }

    @Test fun rejectsTruncatedDnsUdpPayloadsWithoutForwardingOrDelivering() {
        val node = "AAAAAAAAAAAAAAAAAAAAAA"
        val localIp = MeshIpAddress.forNodeId(node)
        var forwarded = 0
        val delivered = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(
            node, localIp, { _, _ -> true },
            forwardDnsQuery = { forwarded++; ByteArray(12) },
            deliverPacket = { delivered.add(it) }
        )
        val query = dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, "example.com")
        val declaresMoreUdpBytesThanPresent = query.copyOf().apply {
            this[24] = 0x7f
            this[25] = 0xff.toByte()
        }
        val declaresShorterThanUdpHeader = query.copyOf().apply {
            this[24] = 0
            this[25] = 4
        }

        assertTrue(router.send(declaresMoreUdpBytesThanPresent))
        assertTrue(router.send(declaresShorterThanUdpHeader))
        assertEquals(0, forwarded)
        assertTrue(delivered.isEmpty())

        // A packet that ends before a complete UDP header is not classified as a DNS query.
        val truncatedUdpHeader = query.copyOf(24).apply {
            this[2] = (size ushr 8).toByte()
            this[3] = size.toByte()
            setIpv4Checksum(this)
        }
        assertFalse(router.send(truncatedUdpHeader))
        assertEquals(0, forwarded)
        assertTrue(delivered.isEmpty())
    }

    @Test fun resolvesMeshDnsNamesToOverlayIpv4Addresses() {
        val localNode = "AAAAAAAAAAAAAAAAAAAAAA"
        val remoteNode = "BAAAAAAAAAAAAAAAAAAAAA"
        val localIp = MeshIpAddress.forNodeId(localNode)
        val remoteIp = MeshIpAddress.forNodeId(remoteNode)
        val responses = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(
            localNode, localIp, { _, _ -> true },
            resolveName = { name ->
                when (name) {
                    MeshIpAddress.dnsNameForNodeId(localNode) -> localIp
                    MeshIpAddress.dnsNameForNodeId(remoteNode) -> remoteIp
                    else -> null
                }
            },
            deliverPacket = { responses.add(it) }
        )
        val query = dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, MeshIpAddress.dnsNameForNodeId(remoteNode))
        assertTrue(router.send(query))
        val response = responses.single()
        assertEquals(MeshIpPacketRouter.DNS_SERVICE_IP, MeshIpAddress.format(response, 12))
        assertEquals(localIp, MeshIpAddress.format(response, 16))
        assertEquals(53, u16(response, 20))
        assertEquals(50_000, u16(response, 22))
        assertEquals(remoteIp, dnsAnswerAddress(response))
    }

    private fun dnsQueryPacket(sourceIp: String, resolverIp: String, name: String): ByteArray {
        val labels = name.split('.')
        val question = ArrayList<Byte>()
        labels.forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            question.add(bytes.size.toByte())
            bytes.forEach(question::add)
        }
        question.add(0)
        question.add(0); question.add(1) // A
        question.add(0); question.add(1) // IN
        val dns = ByteArray(12 + question.size)
        dns[0] = 0x12; dns[1] = 0x34
        dns[2] = 1; dns[5] = 1
        question.toByteArray().copyInto(dns, 12)
        val packet = ByteArray(20 + 8 + dns.size)
        packet[0] = 0x45
        packet[2] = ((packet.size ushr 8) and 0xff).toByte()
        packet[3] = (packet.size and 0xff).toByte()
        packet[8] = 64; packet[9] = 17
        MeshIpAddress.parse(sourceIp)!!.copyInto(packet, 12)
        MeshIpAddress.parse(resolverIp)!!.copyInto(packet, 16)
        packet[20] = 0xC3.toByte(); packet[21] = 0x50 // 50000
        packet[22] = 0; packet[23] = 53
        val udpLength = 8 + dns.size
        packet[24] = ((udpLength ushr 8) and 0xff).toByte()
        packet[25] = (udpLength and 0xff).toByte()
        dns.copyInto(packet, 28)
        setIpv4Checksum(packet)
        return packet
    }

    private fun dnsAnswerAddress(packet: ByteArray): String {
        val dnsOffset = 28
        val dns = packet.copyOfRange(dnsOffset, packet.size)
        var cursor = 12
        while (cursor < dns.size && dns[cursor].toInt() != 0) {
            cursor += 1 + (dns[cursor].toInt() and 0xff)
        }
        cursor += 5 // zero terminator, QTYPE and QCLASS
        cursor += 2 // compressed answer name
        cursor += 8 // TYPE, CLASS, TTL
        val length = u16(dns, cursor); cursor += 2
        assertEquals(4, length)
        return MeshIpAddress.format(dns, cursor)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun setIpv4Checksum(packet: ByteArray) {
        packet[10] = 0
        packet[11] = 0
        var sum = 0L
        for (index in 0 until 20 step 2) sum += u16(packet, index).toLong()
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        val checksum = sum.inv().toInt() and 0xffff
        packet[10] = (checksum ushr 8).toByte()
        packet[11] = checksum.toByte()
    }

    @Test fun rejectsIpv4PacketWithInvalidHeaderChecksum() {
        val node = "local_node_12345678"
        val localIp = MeshIpAddress.forNodeId(node)
        val router = MeshIpPacketRouter(node, localIp, { _, _ -> true }) { true }
        val valid = ipv4Packet(localIp, localIp, 8)
        assertTrue(router.send(valid))
        val corrupted = valid.copyOf().apply { this[8] = (this[8].toInt() xor 0x01).toByte() }
        assertFalse(router.send(corrupted))
    }

    @Test fun expiresRemoteAddressConflictsAndAllowsFreshClaims() {
        val local = "local_node_12345678"
        val first = "collision_node_000403"
        val second = "collision_node_000975"
        val localIp = MeshIpAddress.forNodeId(local)
        val sharedIp = MeshIpAddress.forNodeId(first)
        assertEquals(sharedIp, MeshIpAddress.forNodeId(second))
        var now = 1_000L
        val router = MeshIpPacketRouter(local, localIp, { _, _ -> true }, nowMillis = { now }) { true }
        assertTrue(router.accept(first, "~IP1A|$sharedIp"))
        assertTrue(router.accept(second, "~IP1A|$sharedIp"))
        assertEquals(0, router.knownNodeCount())

        now += 180_001L
        assertTrue(router.accept(second, "~IP1A|$sharedIp"))
        assertEquals(sharedIp, router.addressForNode(second))
    }


    @Test fun forwardsNonMeshDnsQueriesOnlyThroughTheInjectedUpstreamResolver() {
        val node = "AAAAAAAAAAAAAAAAAAAAAA"
        val localIp = MeshIpAddress.forNodeId(node)
        var forwardedQuery: ByteArray? = null
        val upstreamAnswer = ByteArray(12).apply {
            this[0] = 0x12
            this[1] = 0x34
            this[2] = 0x81.toByte()
            this[3] = 0x80.toByte()
            this[5] = 1
        }
        val responses = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(
            node, localIp, { _, _ -> true },
            resolveName = { null },
            forwardDnsQuery = { query -> forwardedQuery = query.copyOf(); upstreamAnswer },
            deliverPacket = { responses.add(it) }
        )
        val queryPacket = dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, "example.com")
        assertTrue(router.send(queryPacket))
        assertTrue(forwardedQuery != null)
        val response = responses.single()
        assertArrayEquals(
            upstreamAnswer,
            response.copyOfRange(28, response.size)
        )
        assertEquals(MeshIpPacketRouter.DNS_SERVICE_IP, MeshIpAddress.format(response, 12))
    }

    @Test fun expiresStaleNodeAddressesAndAllowsFreshAnnouncements() {
        val local = "local_node_12345678"
        val remote = "remote_node_12345678"
        val localIp = MeshIpAddress.forNodeId(local)
        val remoteIp = MeshIpAddress.forNodeId(remote)
        var now = 1_000L
        val router = MeshIpPacketRouter(
            local,
            localIp,
            { _, _ -> true },
            nowMillis = { now },
            deliverPacket = { true }
        )

        assertTrue(router.accept(remote, "~IP1A|$remoteIp"))
        assertEquals(1, router.knownNodeCount())
        assertEquals(remoteIp, router.addressForNode(remote))

        now += 180_001L
        assertEquals(0, router.knownNodeCount())
        assertNull(router.addressForNode(remote))

        assertTrue(router.accept(remote, "~IP1A|$remoteIp"))
        assertEquals(1, router.knownNodeCount())
    }

    @Test fun returnsServFailForPublicDnsWhenNoUpstreamResolverExists() {
        val node = "AAAAAAAAAAAAAAAAAAAAAA"
        val localIp = MeshIpAddress.forNodeId(node)
        val responses = mutableListOf<ByteArray>()
        val router = MeshIpPacketRouter(node, localIp, { _, _ -> true }) { responses.add(it) }
        assertTrue(router.send(dnsQueryPacket(localIp, MeshIpPacketRouter.DNS_SERVICE_IP, "example.com")))
        val dns = responses.single().copyOfRange(28, responses.single().size)
        val flags = u16(dns, 2)
        assertTrue((flags and 0x8000) != 0)
        assertEquals(2, flags and 0x000f)
    }


    @Test fun groupAddressAllocatorProbesAroundPersistedLeasesDeterministically() {
        val group = "a".repeat(64)
        val node = "allocator_node_123456"
        val first = MeshIpAddress.selectAvailableGroupAddress(group, node, emptySet())
        assertNotNull(first)
        assertTrue(MeshIpAddress.isOverlayAddress(first!!))
        assertEquals(first, MeshIpAddress.selectAvailableGroupAddress(group, node, emptySet()))
        val firstLong = MeshIpAddress.toIpv4Long(first)!!
        val next = MeshIpAddress.selectAvailableGroupAddress(group, node, setOf(firstLong))
        assertNotNull(next)
        assertNotEquals(first, next)
        assertEquals(firstLong, MeshIpAddress.toIpv4Long(first))
        assertNull(MeshIpAddress.selectAvailableGroupAddress("bad-group", node, emptySet()))
    }

    @Test fun signedAddressAnnouncementRequiresVerificationAndDurableLeaseCommit() {
        val local = "local_node_12345678"
        val remote = "remote_node_12345678"
        val group = "b".repeat(64)
        val localIp = "100.64.0.10"
        val remoteIp = "100.64.0.11"
        var durable = false
        var verified = false
        val router = MeshIpPacketRouter(
            localNodeId = local,
            localIp = localIp,
            sendToNode = { _, _ -> true },
            verifyRemoteAddressClaim = { claimedGroup, origin, address, generation, issuedAt, expiresAt, fingerprint, signature ->
                verified = claimedGroup == group && origin == remote && address == remoteIp && generation == 2L &&
                    issuedAt == 100L && expiresAt == 200L && fingerprint == "c".repeat(64) && signature == "signed"
                verified
            },
            onRemoteAddressClaim = { origin, address, generation, expiresAt ->
                durable && origin == remote && address == remoteIp && generation == 2L && expiresAt == 200L
            },
            deliverPacket = { true }
        )
        val announcement = "~IP1A2|$group|$remoteIp|2|100|200|${"c".repeat(64)}|signed"
        assertTrue(router.accept(remote, announcement))
        assertTrue(verified)
        assertEquals(0, router.knownNodeCount()) // A signature alone is not enough without a durable lease.
        durable = true
        assertTrue(router.accept(remote, announcement))
        assertEquals(remoteIp, router.addressForNode(remote))
    }

    @Test fun signedAddressAnnouncementRejectsRollbackAndWrongGroup() {
        val local = "local_node_12345678"
        val remote = "remote_node_12345678"
        val group = "d".repeat(64)
        var nowGeneration = 3L
        var claimedGroup = group
        val router = MeshIpPacketRouter(
            localNodeId = local,
            localIp = "100.64.0.10",
            sendToNode = { _, _ -> true },
            verifyRemoteAddressClaim = { receivedGroup, origin, _, generation, _, _, _, _ ->
                receivedGroup == claimedGroup && origin == remote && generation == nowGeneration
            },
            onRemoteAddressClaim = { _, _, _, _ -> true },
            deliverPacket = { true }
        )
        fun claim(address: String, generation: Long, claimGroup: String = group) =
            "~IP1A2|$claimGroup|$address|$generation|100|200|${"e".repeat(64)}|signed"
        assertTrue(router.accept(remote, claim("100.64.0.12", 3L)))
        assertEquals("100.64.0.12", router.addressForNode(remote))
        nowGeneration = 2L
        assertTrue(router.accept(remote, claim("100.64.0.13", 2L)))
        assertEquals("100.64.0.12", router.addressForNode(remote))
        claimedGroup = "f".repeat(64)
        assertTrue(router.accept(remote, claim("100.64.0.14", 3L, group)))
        assertEquals("100.64.0.12", router.addressForNode(remote))
    }


}
