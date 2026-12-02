package com.meshnet.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshRouterReceiptTest {
    @Test
    fun lanHandshakeRequiresSignedTargetedEphemeralFrameAndAuthorizedMembership() {
        val passphrase = "a sufficiently long group passphrase"
        val senderIdentity = MeshDeviceIdentity.generateEphemeral()
        val receiverIdentity = MeshDeviceIdentity.generateEphemeral()
        val nonce = Base64.encodeToString(ByteArray(16) { it.toByte() }, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val requestPayload = MeshWifiLanHandshake.REQUEST_PREFIX + nonce
        val responsePayload = MeshWifiLanHandshake.RESPONSE_PREFIX + nonce
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val authorizeHandshake: (MeshFrame, String, String?) -> Boolean = { frame, plaintext, ingress ->
            frame.origin == senderIdentity.nodeId &&
                plaintext == requestPayload && ingress == "LAN/192.168.43.2"
        }
        val sender = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = senderIdentity
        )
        val receiver = MeshRouter(
            nodeId = receiverIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = {},
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ -> !receiverSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = receiverIdentity,
            authorizeInboundFrame = authorizeHandshake
        )
        val valid = sender.createEphemeralFrame(requestPayload, destination = receiverIdentity.nodeId, ttl = MeshFrame.MAX_TTL)
        val decodedHandshake = MeshFrame.decode(valid)
        assertEquals("handshake frame kind", MeshFrame.KIND_EPHEMERAL, decodedHandshake.kind)
        assertEquals("handshake destination", receiverIdentity.nodeId, decodedHandshake.destination)
        assertEquals("handshake TTL follows frame route invariant", MeshFrame.MAX_TTL, decodedHandshake.ttl)
        assertEquals("handshake route", listOf(senderIdentity.nodeId), decodedHandshake.hops)
        val decryptedHandshake = MeshCrypto(passphrase.toCharArray()).decrypt(
            decodedHandshake.nonce, decodedHandshake.ciphertext, MeshFrame.aad(decodedHandshake)
        )
        assertEquals("handshake plaintext/AAD", requestPayload, decryptedHandshake)
        assertTrue("handshake origin signature", MeshDeviceIdentity.verify(decodedHandshake, requestPayload))
        assertTrue("handshake roster authorization",
            authorizeHandshake(decodedHandshake, decryptedHandshake, "LAN/192.168.43.2"))
        assertTrue("router handshake preflight",
            receiver.authenticateEphemeralHandshake(valid, "LAN/192.168.43.2", requestPayload))
        val wrongChallenge = sender.createEphemeralFrame(
            MeshWifiLanHandshake.REQUEST_PREFIX + "another-fresh-challenge",
            destination = receiverIdentity.nodeId, ttl = MeshFrame.MAX_TTL
        )
        assertFalse(receiver.authenticateEphemeralHandshake(wrongChallenge, "LAN/192.168.43.2", requestPayload))
        val response = receiver.createEphemeralFrame(responsePayload, destination = senderIdentity.nodeId, ttl = MeshFrame.MAX_TTL)
        assertTrue(sender.authenticateEphemeralHandshake(response, "LAN/192.168.43.3", responsePayload))
        assertFalse(sender.authenticateEphemeralHandshake(response, "LAN/192.168.43.3",
            MeshWifiLanHandshake.RESPONSE_PREFIX + "different-session-challenge"))

        val wrongDestination = sender.createEphemeralFrame(requestPayload, destination = "other_receiver", ttl = MeshFrame.MAX_TTL)
        assertFalse(receiver.authenticateEphemeralHandshake(wrongDestination, "LAN/192.168.43.2", requestPayload))

        val unsignedSender = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = {},
            hasReceived = { false },
            markReceived = { _, _ -> false },
            acknowledge = { _, _ -> 0 }
        )
        val unsigned = unsignedSender.createEphemeralFrame(requestPayload, destination = receiverIdentity.nodeId, ttl = MeshFrame.MAX_TTL)
        assertFalse(receiver.authenticateEphemeralHandshake(unsigned, "LAN/192.168.43.2", requestPayload))

        val nonMember = MeshRouter(
            nodeId = receiverIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = {},
            hasReceived = { false },
            markReceived = { _, _ -> false },
            acknowledge = { _, _ -> 0 },
            identity = receiverIdentity,
            authorizeInboundFrame = { _, _, _ -> false }
        )
        assertFalse(nonMember.authenticateEphemeralHandshake(valid, "LAN/192.168.43.2", requestPayload))
    }

    @Test
    fun applicationPayloadHandlerReceivesRawAuthenticatedPlaintext() {
        val passphrase = "a sufficiently long group passphrase"
        val frames = mutableListOf<ByteArray>()
        val handled = mutableListOf<String>()
        val displayed = mutableListOf<String>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { frames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver1",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = { displayed.add(it) },
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ -> !receiverSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            onPayload = { handled.add(it); true }
        )
        sender.sendMessage("~F1M|transfer_01|10|1|0123456789abcdef|dGVzdA")
        val frame = frames.map { MeshFrame.decode(it) }.first { it.kind == MeshFrame.KIND_MESSAGE }
        receiver.receive(frame.encode())

        assertEquals(listOf("~F1M|transfer_01|10|1|0123456789abcdef|dGVzdA"), handled)
        assertTrue(displayed.isEmpty())
    }

    @Test
    fun receivedChatMessageUsesPrivateCallbackNotOperationalEventCallback() {
        val passphrase = "a sufficiently long group passphrase"
        val senderFrames = mutableListOf<ByteArray>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val operationalEvents = mutableListOf<String>()
        val privateMessages = mutableListOf<String>()
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver1",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = { operationalEvents.add(it) },
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ -> !receiverSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            onPrivateMessage = { privateMessages.add(it) }
        )

        assertTrue(sender.sendMessage("private-v6-group-message"))
        val frame = senderFrames.map { MeshFrame.decode(it) }
            .single { it.kind == MeshFrame.KIND_MESSAGE }

        assertTrue(receiver.receive(frame.encode()))
        assertTrue(operationalEvents.none { it.contains("private-v6-group-message") })
        assertEquals(1, privateMessages.size)
        assertTrue(privateMessages.single().contains("private-v6-group-message"))
        assertTrue(privateMessages.single().contains("sender_01"))
    }

    @Test
    fun privateDirectedSendCanSuppressDestinationStatusEvents() {
        val events = mutableListOf<String>()
        val frames = mutableListOf<ByteArray>()
        val seen = mutableSetOf<String>()
        val router = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto("a sufficiently long group passphrase".toCharArray()),
            send = { frames.add(it); true },
            onMessage = { events.add(it) },
            hasReceived = { it in seen },
            markReceived = { id, _ -> !seen.add(id) },
            acknowledge = { _, _ -> 0 }
        )

        assertTrue(router.sendMessageTo("private_peer", "~L1G|private-token", notify = false))
        assertTrue(events.isEmpty())
        assertTrue(frames.any { MeshFrame.decode(it).destination == "private_peer" })

        assertTrue(router.sendMessageTo("public_peer", "ordinary directed status"))
        assertTrue(events.any { it.contains("public_peer") })
    }

    @Test
    fun receiptIsQueuedOnlyAfterPersistentReplayMarkerCommits() {
        val passphrase = "a sufficiently long group passphrase"
        val senderFrames = mutableListOf<ByteArray>()
        val receiverReceipts = mutableListOf<MeshFrame>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val receivedEvents = mutableListOf<String>()
        var replayMarkerCommitted = false
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver1",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { bytes ->
                val frame = MeshFrame.decode(bytes)
                if (frame.kind == MeshFrame.KIND_ACK) {
                    assertTrue(
                        "A delivery receipt must not be queued before replay state is durable",
                        replayMarkerCommitted
                    )
                    receiverReceipts.add(frame)
                }
                true
            },
            onMessage = { receivedEvents.add(it) },
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ ->
                val duplicate = !receiverSeen.add(id)
                if (!duplicate) replayMarkerCommitted = true
                duplicate
            },
            acknowledge = { _, _ -> 0 }
        )

        assertTrue(sender.sendMessage("persist-before-ack"))
        val message = senderFrames.map { MeshFrame.decode(it) }
            .single { it.kind == MeshFrame.KIND_MESSAGE }

        assertTrue(receiver.receive(message.encode()))
        assertTrue(replayMarkerCommitted)
        assertEquals(1, receiverReceipts.size)
        assertEquals(message.id, receiverReceipts.single().ackFor)
        assertTrue(receivedEvents.any { it.contains("persist-before-ack") })
    }

    @Test
    fun receiptIsNotSentWhenPersistentReplayMarkerCommitFails() {
        val passphrase = "a sufficiently long group passphrase"
        val senderFrames = mutableListOf<ByteArray>()
        val receiverFrames = mutableListOf<ByteArray>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val events = mutableListOf<String>()
        var failReplayCommit = true
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver1",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { bytes -> receiverFrames.add(bytes); true },
            onMessage = { events.add(it) },
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ ->
                if (failReplayCommit) throw IllegalStateException("injected SQLite write failure")
                !receiverSeen.add(id)
            },
            acknowledge = { _, _ -> 0 }
        )
        assertTrue(sender.sendMessage("retry-after-storage-recovery"))
        val message = senderFrames.map { MeshFrame.decode(it) }
            .single { it.kind == MeshFrame.KIND_MESSAGE }

        assertFalse(receiver.receive(message.encode()))
        assertTrue(receiverFrames.none { MeshFrame.decode(it).kind == MeshFrame.KIND_ACK })
        assertTrue(events.any { it.contains("no delivery receipt was sent") })

        failReplayCommit = false
        assertTrue(receiver.receive(message.encode()))
        assertTrue(receiverFrames.any {
            val frame = MeshFrame.decode(it)
            frame.kind == MeshFrame.KIND_ACK && frame.ackFor == message.id
        })
    }

    @Test
    fun relayReencryptsPayloadForUpdatedAuthenticatedRoute() {
        val passphrase = "a sufficiently long group passphrase"
        val senderIdentity = MeshDeviceIdentity.generateEphemeral()
        val relayIdentity = MeshDeviceIdentity.generateEphemeral()
        val destinationIdentity = MeshDeviceIdentity.generateEphemeral()
        val senderQueue = mutableListOf<ByteArray>()
        val relayQueue = mutableListOf<ByteArray>()
        val destinationEvents = mutableListOf<String>()
        val relayMessages = mutableListOf<String>()
        val observedPeers = mutableListOf<String?>()
        val acceptedRouteObservations = mutableListOf<Boolean>()
        val relayRoutes = mutableListOf<List<String>>()
        val destinationRoutes = mutableListOf<List<String>>()
        val learnedRoutes = MeshRouteRegistry()
        val senderSeen = mutableSetOf<String>()
        val relaySeen = mutableSetOf<String>()
        val destinationSeen = mutableSetOf<String>()

        val sender = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderQueue.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = senderIdentity
        )
        val relay = MeshRouter(
            nodeId = relayIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { relayQueue.add(it); true },
            onMessage = { relayMessages.add(it) },
            hasReceived = { it in relaySeen },
            markReceived = { id, _ -> !relaySeen.add(id) },
            acknowledge = { _, _ -> 0 },
            onRouteObserved = { path, peer ->
                relayRoutes.add(path)
                observedPeers.add(peer)
                acceptedRouteObservations.add(learnedRoutes.observe(path, 100L, peer))
            },
            identity = relayIdentity
        )
        val destination = MeshRouter(
            nodeId = destinationIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = { destinationEvents.add(it) },
            hasReceived = { it in destinationSeen },
            markReceived = { id, _ -> !destinationSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            onRouteObserved = { path, _ -> destinationRoutes.add(path) },
            identity = destinationIdentity
        )

        sender.sendMessage("route-bound hello")
        val original = senderQueue.map { MeshFrame.decode(it) }
            .first { it.kind == MeshFrame.KIND_MESSAGE }
        // A group member can re-encrypt a frame with fabricated route metadata.
        // The relay must learn only the verified origin through its actual ingress peer.
        val forgedPath = original.copy(ttl = MeshFrame.MAX_TTL - 2, hops = listOf(senderIdentity.nodeId, relayIdentity.nodeId, "victim_01"))
        val forgedCiphertext = MeshCrypto(passphrase.toCharArray()).encrypt(
            "route-bound hello", MeshFrame.aad(forgedPath)
        )
        relay.receive(
            forgedPath.copy(nonce = forgedCiphertext.first, ciphertext = forgedCiphertext.second).encode(),
            "ble-peer-address"
        )
        assertEquals("Relay route callback was not reached: $relayMessages", listOf(listOf(senderIdentity.nodeId, relayIdentity.nodeId)), relayRoutes)
        assertEquals(listOf("ble-peer-address"), observedPeers)
        assertEquals(listOf(true), acceptedRouteObservations)
        assertTrue(learnedRoutes.nextHopsFor("victim_01", 100L).isEmpty())
        assertEquals(listOf("ble-peer-address"), learnedRoutes.nextHopsFor(senderIdentity.nodeId, 100L))

        val relayed = relayQueue.map { MeshFrame.decode(it) }
            .first { it.kind == MeshFrame.KIND_MESSAGE }
        assertEquals(original.id, relayed.id)
        assertEquals(MeshFrame.MAX_TTL - 2, relayed.ttl)
        assertEquals(listOf(senderIdentity.nodeId, "victim_01", relayIdentity.nodeId), relayed.hops)
        assertEquals(
            "route-bound hello",
            MeshCrypto(passphrase.toCharArray()).decrypt(
                relayed.nonce, relayed.ciphertext, MeshFrame.aad(relayed)
            )
        )

        destination.receive(relayed.encode(), "wifi-peer-address")
        assertTrue(destinationEvents.any { it.contains("route-bound hello") })
        assertEquals(listOf(listOf(senderIdentity.nodeId, relayIdentity.nodeId)), relayRoutes)
        assertEquals(listOf(listOf(senderIdentity.nodeId, destinationIdentity.nodeId)), destinationRoutes)
    }

    @Test
    fun unauthenticatedFrameCannotCreateRouteObservation() {
        val outgoing = mutableListOf<ByteArray>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val observedRoutes = mutableListOf<List<String>>()
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto("sender group passphrase is long enough".toCharArray()),
            send = { outgoing.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver1",
            crypto = MeshCrypto("different receiver group passphrase".toCharArray()),
            send = { true },
            onMessage = {},
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ -> !receiverSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            onRouteObserved = { path, _ -> observedRoutes.add(path) }
        )

        assertTrue(sender.sendMessage("not for this group"))
        val frame = outgoing.map { MeshFrame.decode(it) }.first { it.kind == MeshFrame.KIND_MESSAGE }
        receiver.receive(frame.encode(), "untrusted-peer")

        assertTrue(observedRoutes.isEmpty())
    }

    @Test
    fun relayForwardsDuplicateFrameOnlyOnceRegardlessOfHopMetadata() {
        val passphrase = "a sufficiently long group passphrase"
        val senderFrames = mutableListOf<ByteArray>()
        val relayFrames = mutableListOf<ByteArray>()
        val senderSeen = mutableSetOf<String>()
        val relaySeen = mutableSetOf<String>()
        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val relay = MeshRouter(
            nodeId = "relay_001",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { relayFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in relaySeen },
            markReceived = { id, _ -> !relaySeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        sender.sendMessage("shortest route")
        val original = senderFrames.map { MeshFrame.decode(it) }
            .first { it.kind == MeshFrame.KIND_MESSAGE }
        val plaintext = MeshCrypto(passphrase.toCharArray()).decrypt(
            original.nonce, original.ciphertext, MeshFrame.aad(original)
        )
        val longer = original.copy(
            ttl = original.ttl - 1,
            hops = original.hops + "other_hop"
        )
        val encryptedLonger = MeshCrypto(passphrase.toCharArray()).encrypt(
            plaintext, MeshFrame.aad(longer)
        )
        relay.receive(longer.copy(nonce = encryptedLonger.first, ciphertext = encryptedLonger.second).encode())
        assertEquals(1, relayFrames.count { MeshFrame.decode(it).kind == MeshFrame.KIND_MESSAGE })

        relay.receive(original.encode())
        assertEquals(1, relayFrames.count { MeshFrame.decode(it).kind == MeshFrame.KIND_MESSAGE })

        relay.receive(longer.copy(nonce = encryptedLonger.first, ciphertext = encryptedLonger.second).encode())
        assertEquals(1, relayFrames.count { MeshFrame.decode(it).kind == MeshFrame.KIND_MESSAGE })
    }

    @Test
    fun groupReceiptIsGeneratedButCannotRetireBroadcastWithoutRoster() {
        val senderQueue = mutableListOf<ByteArray>()
        val receiverQueue = mutableListOf<ByteArray>()
        val senderSeen = mutableSetOf<String>()
        val receiverSeen = mutableSetOf<String>()
        val acknowledged = mutableListOf<String>()

        val sender = MeshRouter(
            nodeId = "sender_01",
            crypto = MeshCrypto("a sufficiently long group passphrase".toCharArray()),
            send = { senderQueue.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { id, _ -> acknowledged.add(id); 1 }
        )
        val receiver = MeshRouter(
            nodeId = "receiver_01",
            crypto = MeshCrypto("a sufficiently long group passphrase".toCharArray()),
            send = { receiverQueue.add(it); true },
            onMessage = {},
            hasReceived = { it in receiverSeen },
            markReceived = { id, _ -> !receiverSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )

        sender.sendMessage("hello over the mesh")
        val message = senderQueue.map { MeshFrame.decode(it) }
            .first { it.kind == MeshFrame.KIND_MESSAGE }

        receiver.receive(message.encode())
        val receipt = receiverQueue.map { MeshFrame.decode(it) }
            .first { it.kind == MeshFrame.KIND_ACK }

        sender.receive(receipt.encode())

        assertEquals(message.id, receipt.ackFor)
        assertTrue(acknowledged.isEmpty())
        assertTrue(senderQueue.any { MeshFrame.decode(it).id == message.id })
    }
    @Test
    fun everyMeshNodeCanOriginateAndReceiveMessagesInBothDirections() {
        val passphrase = "a sufficiently long group passphrase"
        val aToB = mutableListOf<ByteArray>()
        val bToA = mutableListOf<ByteArray>()
        val eventsA = mutableListOf<String>()
        val eventsB = mutableListOf<String>()
        val seenA = mutableSetOf<String>()
        val seenB = mutableSetOf<String>()
        val nodeA = MeshRouter(
            nodeId = "node_A001",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { aToB.add(it); true },
            onMessage = { eventsA.add(it) },
            hasReceived = { it in seenA },
            markReceived = { id, _ -> !seenA.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val nodeB = MeshRouter(
            nodeId = "node_B001",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { bToA.add(it); true },
            onMessage = { eventsB.add(it) },
            hasReceived = { it in seenB },
            markReceived = { id, _ -> !seenB.add(id) },
            acknowledge = { _, _ -> 0 }
        )

        assertTrue(nodeA.sendMessage("from A to B"))
        val aMessage = aToB.map { MeshFrame.decode(it) }.first { it.kind == MeshFrame.KIND_MESSAGE }
        nodeB.receive(aMessage.encode())
        assertTrue(eventsB.any { it.contains("from A to B") })

        assertTrue(nodeB.sendMessage("from B to A"))
        val bMessage = bToA.map { MeshFrame.decode(it) }.first { it.kind == MeshFrame.KIND_MESSAGE && it.origin == "node_B001" }
        assertEquals("node_B001", bMessage.origin)
        assertEquals(null, bMessage.destination)
        assertEquals("from B to A", MeshCrypto(passphrase.toCharArray()).decrypt(
            bMessage.nonce, bMessage.ciphertext, MeshFrame.aad(bMessage)
        ))
        assertTrue("B-to-A frame ID unexpectedly already received: ${bMessage.id}", bMessage.id !in seenA)
        nodeA.receive(bMessage.encode())
        assertTrue("B-to-A delivery failed; node A events: $eventsA", eventsA.any { it.contains("from B to A") })
    }

    @Test
    fun directedMessagesLearnReverseRoutesAndUsePeerSpecificTransport() {
        val passphrase = "a sufficiently long group passphrase"
        val sourceFrames = mutableListOf<ByteArray>()
        val relayFloods = mutableListOf<ByteArray>()
        val targeted = mutableListOf<Pair<String, ByteArray>>()
        val sourceSeen = mutableSetOf<String>()
        val relaySeen = mutableSetOf<String>()
        val learned = MeshRouteRegistry()

        val source = MeshRouter(
            nodeId = "source_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { sourceFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in sourceSeen },
            markReceived = { id, _ -> !sourceSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )
        val relay = MeshRouter(
            nodeId = "relay_001",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { relayFloods.add(it); true },
            onMessage = {},
            hasReceived = { it in relaySeen },
            markReceived = { id, _ -> !relaySeen.add(id) },
            acknowledge = { _, _ -> 0 },
            resolveNextHops = { learned.nextHopsFor(it) },
            sendToPeer = { bytes, peer -> targeted.add(peer to bytes); true },
            onRouteObserved = { path, ingress -> learned.observe(path, ingressPeer = ingress) }
        )
        val targetSeen = mutableSetOf<String>()
        val targetFrames = mutableListOf<ByteArray>()
        val target = MeshRouter(
            nodeId = "target_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { targetFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in targetSeen },
            markReceived = { id, _ -> !targetSeen.add(id) },
            acknowledge = { _, _ -> 0 }
        )

        assertTrue(source.sendMessageTo("target_01", "direct payload"))
        val initial = sourceFrames.map { MeshFrame.decode(it) }.single { it.destination == "target_01" }
        relay.receive(initial.encode(), "BLE/peer-source")
        assertEquals(1, relayFloods.count { MeshFrame.decode(it).destination == "target_01" })
        assertEquals(listOf("BLE/peer-source"), learned.nextHopsFor("source_01"))

        assertTrue(target.sendMessage("route advertisement"))
        val advertisement = targetFrames.map { MeshFrame.decode(it) }.first { it.kind == MeshFrame.KIND_MESSAGE }
        relay.receive(advertisement.encode(), "P2P/peer-target")
        assertEquals(listOf("P2P/peer-target"), learned.nextHopsFor("target_01"))

        targeted.clear()
        assertTrue(relay.sendMessageTo("target_01", "reply over selected route"))
        assertEquals(1, targeted.size)
        assertEquals("P2P/peer-target", targeted.single().first)
        val outgoing = MeshFrame.decode(targeted.single().second)
        assertEquals("target_01", outgoing.destination)
    }


    @Test
    fun directedDestinationConsumesMessageAndReceiptWithoutForwarding() {
        val passphrase = "a sufficiently long group passphrase"
        val sourceFrames = mutableListOf<ByteArray>()
        val destinationFrames = mutableListOf<ByteArray>()
        val sourceRelays = mutableListOf<ByteArray>()
        val destinationRelays = mutableListOf<ByteArray>()
        val sourceSeen = mutableSetOf<String>()
        val destinationSeen = mutableSetOf<String>()
        val sourceEvents = mutableListOf<String>()
        val destinationEvents = mutableListOf<String>()

        val source = MeshRouter(
            nodeId = "source_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { sourceFrames.add(it); true },
            onMessage = { sourceEvents.add(it) },
            hasReceived = { it in sourceSeen },
            markReceived = { id, _ -> !sourceSeen.add(id) },
            acknowledge = { _, _ -> 1 },
            validateAcknowledgement = { _, origin -> origin == "target_01" },
            sendRelay = { bytes, _ -> sourceRelays.add(bytes); true }
        )
        val destination = MeshRouter(
            nodeId = "target_01",
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { destinationFrames.add(it); true },
            onMessage = { destinationEvents.add(it) },
            hasReceived = { it in destinationSeen },
            markReceived = { id, _ -> !destinationSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            sendRelay = { bytes, _ -> destinationRelays.add(bytes); true }
        )

        assertTrue(source.sendMessageTo("target_01", "private directed delivery"))
        val directed = sourceFrames.map { MeshFrame.decode(it) }
            .single { it.kind == MeshFrame.KIND_MESSAGE && it.destination == "target_01" }

        destination.receive(directed.encode(), "wifi-peer-source")

        assertTrue(destinationEvents.any { it.contains("private directed delivery") })
        assertTrue("The final destination re-forwarded the directed message", destinationRelays.isEmpty())
        val receipt = destinationFrames.map { MeshFrame.decode(it) }
            .single { it.kind == MeshFrame.KIND_ACK && it.ackFor == directed.id }
        assertEquals("source_01", receipt.destination)

        source.receive(receipt.encode(), "wifi-peer-target")

        assertTrue(sourceEvents.any { it.contains("Directed delivery receipt received") })
        assertFalse("A directed ACK must not be described as a group receipt", sourceEvents.any { it.contains("Group receipt received") })
        assertTrue("The ACK destination re-forwarded the receipt", sourceRelays.isEmpty())
    }


    @Test
    fun signedOriginSurvivesRelayAndCannotBeSpoofedByGroupMember() {
        val passphrase = "a sufficiently long group passphrase"
        val senderIdentity = MeshDeviceIdentity.generateEphemeral()
        val relayIdentity = MeshDeviceIdentity.generateEphemeral()
        val destinationIdentity = MeshDeviceIdentity.generateEphemeral()
        val senderFrames = mutableListOf<ByteArray>()
        val relayFrames = mutableListOf<ByteArray>()
        val events = mutableListOf<String>()
        val senderSeen = mutableSetOf<String>()
        val relaySeen = mutableSetOf<String>()
        val destinationSeen = mutableSetOf<String>()

        val sender = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { senderFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in senderSeen },
            markReceived = { id, _ -> !senderSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = senderIdentity
        )
        val relay = MeshRouter(
            nodeId = relayIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { relayFrames.add(it); true },
            onMessage = {},
            hasReceived = { it in relaySeen },
            markReceived = { id, _ -> !relaySeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = relayIdentity
        )
        val destination = MeshRouter(
            nodeId = destinationIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true },
            onMessage = { events.add(it) },
            hasReceived = { it in destinationSeen },
            markReceived = { id, _ -> !destinationSeen.add(id) },
            acknowledge = { _, _ -> 0 },
            identity = destinationIdentity
        )

        assertTrue(sender.sendMessage("signed mesh origin"))
        val original = senderFrames.map { MeshFrame.decode(it) }.single { it.kind == MeshFrame.KIND_MESSAGE }
        assertEquals(senderIdentity.nodeId, original.origin)
        assertTrue(MeshDeviceIdentity.verify(original, "signed mesh origin"))
        relay.receive(original.encode(), "radio/source")
        val relayed = relayFrames.map { MeshFrame.decode(it) }.single { it.kind == MeshFrame.KIND_MESSAGE }
        assertEquals(original.signature, relayed.signature)
        destination.receive(relayed.encode(), "radio/relay")
        assertTrue(events.any { it.contains("signed mesh origin") })

        val plaintext = MeshCrypto(passphrase.toCharArray()).decrypt(
            original.nonce, original.ciphertext, MeshFrame.aad(original)
        )
        val forgedBase = original.copy(origin = "spoofed_node", hops = listOf("spoofed_node"))
        val (nonce, ciphertext) = MeshCrypto(passphrase.toCharArray()).encrypt(
            plaintext, MeshFrame.aad(forgedBase)
        )
        val forged = forgedBase.copy(nonce = nonce, ciphertext = ciphertext)
        val deliveredBefore = events.count { it.contains("signed mesh origin") }
        assertFalse(destination.receive(forged.encode(), "radio/malicious-member"))
        assertEquals(deliveredBefore, events.count { it.contains("signed mesh origin") })
        assertTrue(events.any { it.contains("device identity signature") })
    }


    @Test
    fun sqliteBoundaryRejectsWrongAckOriginEvenWhenRouterValidatorIsPermissive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("meshnet-outbox.db")
        val store = MeshQueueStore(context)
        val senderIdentity = MeshDeviceIdentity.generateEphemeral()
        val destinationIdentity = MeshDeviceIdentity.generateEphemeral()
        val attackerIdentity = MeshDeviceIdentity.generateEphemeral()
        val passphrase = "a sufficiently long group passphrase"
        val outgoing = mutableListOf<ByteArray>()
        val events = mutableListOf<String>()
        val routerCrypto = MeshCrypto(passphrase.toCharArray())
        val router = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = routerCrypto,
            send = { bytes -> outgoing.add(bytes); store.enqueue(bytes) },
            onMessage = { events.add(it) },
            hasReceived = store::hasReceived,
            markReceived = store::markReceived,
            acknowledge = store::acknowledge,
            // Deliberately permissive to prove the SQLite owner remains an independent gate.
            validateAcknowledgement = { _, _ -> true },
            recordDestination = store::recordDestination,
            forgetDestination = store::forgetDestination,
            identity = senderIdentity
        )

        assertTrue(router.sendMessageTo(destinationIdentity.nodeId, "storage-level ACK check"))
        val message = outgoing.map { MeshFrame.decode(it) }.single { it.kind == MeshFrame.KIND_MESSAGE }

        fun signedAck(identity: MeshDeviceIdentity, id: String): ByteArray {
            val unsigned = MeshFrame(
                origin = identity.nodeId,
                ttl = MeshFrame.MAX_TTL,
                hops = listOf(identity.nodeId),
                nonce = "",
                ciphertext = "",
                id = id,
                kind = MeshFrame.KIND_ACK,
                ackFor = message.id,
                destination = senderIdentity.nodeId
            )
            val prepared = identity.prepare(unsigned, "")
            val (nonce, ciphertext) = routerCrypto.encrypt("", MeshFrame.aad(prepared))
            return identity.sign(prepared.copy(nonce = nonce, ciphertext = ciphertext)).encode()
        }

        router.receive(signedAck(attackerIdentity, "ack_wrong_origin_01"))
        assertTrue(store.pending().any { MeshFrame.decode(it).id == message.id })
        assertFalse(events.any { it.contains("Directed delivery receipt received") })

        router.receive(signedAck(destinationIdentity, "ack_correct_origin_01"))
        assertFalse(store.pending().any { MeshFrame.decode(it).id == message.id })
        assertTrue(events.any { it.contains("Directed delivery receipt received") })

        store.close()
        context.deleteDatabase("meshnet-outbox.db")
    }

    @Test
    fun directedMessageCannotBeRetiredByAnotherGroupMembersSignedReceipt() {
        val passphrase = "a sufficiently long group passphrase"
        val senderIdentity = MeshDeviceIdentity.generateEphemeral()
        val destinationIdentity = MeshDeviceIdentity.generateEphemeral()
        val attackerIdentity = MeshDeviceIdentity.generateEphemeral()
        val outgoing = mutableListOf<ByteArray>()
        val acknowledged = mutableListOf<String>()
        val events = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        val sender = MeshRouter(
            nodeId = senderIdentity.nodeId,
            crypto = MeshCrypto(passphrase.toCharArray()),
            send = { outgoing.add(it); true },
            onMessage = { events.add(it) },
            hasReceived = { it in seen },
            markReceived = { id, _ -> !seen.add(id) },
            acknowledge = { id, _ -> acknowledged.add(id); 1 },
            validateAcknowledgement = { _, origin -> origin == destinationIdentity.nodeId },
            identity = senderIdentity
        )
        assertTrue(sender.sendMessageTo(destinationIdentity.nodeId, "directed private message"))
        val message = outgoing.map { MeshFrame.decode(it) }.single { it.kind == MeshFrame.KIND_MESSAGE }

        val ack = MeshFrame(
            origin = attackerIdentity.nodeId,
            ttl = MeshFrame.MAX_TTL,
            hops = listOf(attackerIdentity.nodeId),
            nonce = "",
            ciphertext = "",
            id = "forged_ack_001",
            kind = MeshFrame.KIND_ACK,
            ackFor = message.id,
            destination = senderIdentity.nodeId
        )
        val crypto = MeshCrypto(passphrase.toCharArray())
        val prepared = attackerIdentity.prepare(ack, "")
        val (nonce, ciphertext) = crypto.encrypt("", MeshFrame.aad(prepared))
        val forgedReceipt = attackerIdentity.sign(prepared.copy(nonce = nonce, ciphertext = ciphertext))
        sender.receive(forgedReceipt.encode())

        assertTrue(acknowledged.isEmpty())
        assertTrue(events.any { it.contains("unexpected device") })
    }


    @Test
    fun directedEphemeralFramesUseOnlyBestEffortRelayAndArriveAtTarget() {
        val passphrase = "a sufficiently long group passphrase"
        val sourceIdentity = MeshDeviceIdentity.generateEphemeral()
        val relayIdentity = MeshDeviceIdentity.generateEphemeral()
        val targetIdentity = MeshDeviceIdentity.generateEphemeral()
        val sourceFrames = mutableListOf<ByteArray>()
        val relayFrames = mutableListOf<ByteArray>()
        val delivered = mutableListOf<String>()
        val sourceSeen = mutableSetOf<String>()
        val relaySeen = mutableSetOf<String>()
        val targetSeen = mutableSetOf<String>()
        val source = MeshRouter(
            nodeId = sourceIdentity.nodeId, crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true }, onMessage = {}, hasReceived = { it in sourceSeen },
            markReceived = { id, _ -> !sourceSeen.add(id) }, acknowledge = { _, _ -> 0 },
            sendEphemeralFrame = { bytes -> sourceFrames.add(bytes); true },
            identity = sourceIdentity
        )
        val relay = MeshRouter(
            nodeId = relayIdentity.nodeId, crypto = MeshCrypto(passphrase.toCharArray()),
            send = { error("Ephemeral traffic must not enter the durable outbox") },
            onMessage = {}, hasReceived = { it in relaySeen },
            markReceived = { id, _ -> !relaySeen.add(id) }, acknowledge = { _, _ -> 0 },
            sendEphemeralRelay = { bytes, _ -> relayFrames.add(bytes); true },
            identity = relayIdentity
        )
        val target = MeshRouter(
            nodeId = targetIdentity.nodeId, crypto = MeshCrypto(passphrase.toCharArray()),
            send = { true }, onMessage = {}, hasReceived = { it in targetSeen },
            markReceived = { id, _ -> !targetSeen.add(id) }, acknowledge = { _, _ -> 0 },
            onEphemeralPayload = { origin, payload -> delivered.add("$origin:$payload") },
            identity = targetIdentity
        )

        assertTrue(source.sendEphemeralTo(targetIdentity.nodeId, "~IP1A|100.64.1.2"))
        val firstHop = sourceFrames.map { MeshFrame.decode(it) }.single()
        assertEquals(targetIdentity.nodeId, firstHop.destination)
        relay.receive(firstHop.encode(), "radio/source")
        val secondHop = relayFrames.map { MeshFrame.decode(it) }.single()
        assertEquals(firstHop.signature, secondHop.signature)
        target.receive(secondHop.encode(), "radio/relay")
        assertEquals(listOf("${sourceIdentity.nodeId}:~IP1A|100.64.1.2"), delivered)
    }


    @Test
    fun directEphemeralPeerDeliveryDoesNotUseDurableOutboxSender() {
        val identity = MeshDeviceIdentity.generateEphemeral()
        val durableFrames = mutableListOf<ByteArray>()
        val ephemeralFrames = mutableListOf<ByteArray>()
        val router = MeshRouter(
            nodeId = identity.nodeId,
            crypto = MeshCrypto("a sufficiently long group passphrase".toCharArray()),
            send = { bytes -> durableFrames.add(bytes); true },
            onMessage = {},
            hasReceived = { false },
            markReceived = { _, _ -> false },
            acknowledge = { _, _ -> 0 },
            resolveNextHops = { listOf("BLE/peer") },
            sendToPeer = { bytes, _ -> durableFrames.add(bytes); true },
            sendEphemeralToPeer = { bytes, _ -> ephemeralFrames.add(bytes); true },
            identity = identity
        )
        assertTrue(router.sendEphemeralTo("target_node_12345678", "~IP1P|packet_123456|0|1|AQID"))
        assertEquals(1, ephemeralFrames.size)
        assertTrue(durableFrames.isEmpty())
    }


}
