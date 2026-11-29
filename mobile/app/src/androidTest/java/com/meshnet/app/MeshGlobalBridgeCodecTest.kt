package com.meshnet.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MeshGlobalBridgeCodecTest {
    private val groupId = "a".repeat(64)
    private val publisher = "publisher_01"

    @Test
    fun encryptedMeshFrameRoundTripsWithGroupAndPublisherBinding() {
        val frame = MeshFrame(
            origin = "origin_01",
            ttl = MeshFrame.MAX_TTL,
            hops = listOf("origin_01"),
            nonce = "nonce_value",
            ciphertext = "ciphertext_value",
            id = "frame_001"
        )
        val now = System.currentTimeMillis()
        val bytes = MeshGlobalBridgeCodec.encodeFrame(groupId, publisher, frame.encode(), now)
        val decoded = MeshGlobalBridgeCodec.decode(bytes, groupId, publisher, now)

        assertNotNull(decoded)
        assertEquals(MeshGlobalBridgeCodec.FRAME, decoded?.payloadType)
        assertArrayEquals(frame.encode(), requireNotNull(decoded).payload)
        assertNull(MeshGlobalBridgeCodec.decode(bytes, "b".repeat(64), publisher, now))
        assertNull(MeshGlobalBridgeCodec.decode(bytes, groupId, "another_publisher", now))
    }

    @Test
    fun codecRejectsEphemeralFramesAndTamperedPayloadDigests() {
        val ephemeral = MeshFrame(
            origin = "origin_01",
            ttl = MeshFrame.MAX_TTL,
            hops = listOf("origin_01"),
            nonce = "nonce_value",
            ciphertext = "ciphertext_value",
            id = "frame_002",
            kind = MeshFrame.KIND_EPHEMERAL
        )
        assertThrows(IllegalArgumentException::class.java) {
            MeshGlobalBridgeCodec.encodeFrame(groupId, publisher, ephemeral.encode())
        }

        val durable = ephemeral.copy(kind = MeshFrame.KIND_MESSAGE, id = "frame_003")
        val encoded = MeshGlobalBridgeCodec.encodeFrame(groupId, publisher, durable.encode())
        val json = JSONObject(encoded.toString(Charsets.UTF_8)).put("sha256", "0".repeat(64))
        assertNull(MeshGlobalBridgeCodec.decode(json.toString().toByteArray(Charsets.UTF_8), groupId, publisher))
    }

    @Test
    fun signedRouteAdvertisementRoundTripsWithPublisherBinding() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val identity = MeshDeviceIdentity.loadOrCreate(context)
        val destination = "destination_01"
        val route = com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.create(
            identity, destination, listOf(identity.nodeId, destination), 1L
        )
        assertNotNull(route)
        val encodedRoute = com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.encode(requireNotNull(route))
        val now = System.currentTimeMillis()
        val encodedEnvelope = MeshGlobalBridgeCodec.encodeRoute(groupId, identity.nodeId, encodedRoute, now)
        val decoded = MeshGlobalBridgeCodec.decode(encodedEnvelope, groupId, identity.nodeId, now)

        assertNotNull(decoded)
        assertEquals(MeshGlobalBridgeCodec.ROUTE, decoded?.payloadType)
        val decodedRoute = com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.decode(
            requireNotNull(decoded).payload.toString(Charsets.UTF_8)
        )
        assertNotNull(decodedRoute)
        assertTrue(com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.verify(identity.publicKey, requireNotNull(decodedRoute)))
        assertNull("Expired signed leases must not cross the bridge decode boundary",
            MeshGlobalBridgeCodec.decode(encodedEnvelope, groupId, identity.nodeId, requireNotNull(decodedRoute).expiresAt + 1L))
        assertThrows(IllegalArgumentException::class.java) {
            MeshGlobalBridgeCodec.encodeRoute(groupId, "another_publisher", encodedRoute, now)
        }
    }

    @Test
    fun codecRejectsExpiredAndOversizedEnvelopes() {
        val frame = MeshFrame(
            origin = "origin_01",
            ttl = MeshFrame.MAX_TTL,
            hops = listOf("origin_01"),
            nonce = "nonce_value",
            ciphertext = "ciphertext_value",
            id = "frame_004"
        )
        val now = System.currentTimeMillis()
        val encoded = MeshGlobalBridgeCodec.encodeFrame(groupId, publisher, frame.encode(), now - 8L * 24L * 60L * 60L * 1000L)
        assertNull(MeshGlobalBridgeCodec.decode(encoded, groupId, publisher, now))
        assertNull(MeshGlobalBridgeCodec.decode(ByteArray(MeshGlobalBridgeCodec.MAX_ENVELOPE_BYTES + 1), groupId, publisher, now))
    }
}
