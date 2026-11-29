package com.meshnet.app.roadmap


import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test

class LoopAndAbuseTests {
    @Test fun loopContainingLocalNodeIsRejected() {
        val route = RouteAdvertisement("a", "c", listOf("a", "b", "local", "c"), 1, 999, "d".repeat(64), byteArrayOf(1), 2)
        val control = AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { 1 })
        assertFalse(control.accept(route, "local"))
    }
    @Test fun invalidSignatureIsRejected() {
        val route = RouteAdvertisement("a", "b", listOf("a", "b"), 1, 999, "d".repeat(64), byteArrayOf(1), 2)
        assertFalse(AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { false }, { 1 }).accept(route, "c"))
    }

    @Test fun routeSequenceCannotBeReplayedOrReordered() {
        val now = 10_000L
        val route = RouteAdvertisement("a", "d", listOf("a", "b", "d"), 4, now + 60_000, "d".repeat(64), ByteArray(70) { 1 }, 2)
        val control = AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { now })
        assertTrue(control.accept(route, "c"))
        assertFalse(control.accept(route, "c"))
        assertFalse(control.accept(route.copy(sequence = 3), "c"))
        assertTrue(control.accept(route.copy(sequence = 5), "c"))
    }

    @Test fun routeLeaseIsBoundedAndExpiryFailsClosed() {
        val now = 10_000L
        val base = RouteAdvertisement("a", "b", listOf("a", "b"), 1, now + 60_000, "d".repeat(64), ByteArray(70) { 1 }, 1)
        val control = AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { now })
        assertTrue(control.accept(base, "c"))
        assertFalse(control.accept(base.copy(destination = "d", path = listOf("a", "d"), sequence = 2, expiresAt = now + 5 * 60 * 1000 + 1), "c"))
        assertFalse(control.accept(base.copy(destination = "e", path = listOf("a", "e"), sequence = 3, expiresAt = now), "c"))
    }
    @Test fun signedRouteCodecRoundTripsAndBindsFingerprint() {
        val identity = com.meshnet.app.MeshDeviceIdentity.loadOrCreate(ApplicationProvider.getApplicationContext<Context>())
        val route = AuthenticatedRouteAdvertisementCodec.create(
            identity, "destination", listOf(identity.nodeId, "destination"), 1L, 10_000L
        )
        assertNotNull(route)
        val encoded = AuthenticatedRouteAdvertisementCodec.encode(route!!)
        val decoded = AuthenticatedRouteAdvertisementCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(route.origin, decoded!!.origin)
        assertEquals(route.path, decoded.path)
        assertTrue(AuthenticatedRouteAdvertisementCodec.verify(identity.publicKey, decoded))
        assertFalse(AuthenticatedRouteAdvertisementCodec.verify("different_public_key", decoded))
    }

    @Test fun malformedAndOverlongRouteAdvertisementIsRejected() {
        assertNull(AuthenticatedRouteAdvertisementCodec.decode("~RTE1|not-a-canonical-payload"))
        val identity = com.meshnet.app.MeshDeviceIdentity.loadOrCreate(ApplicationProvider.getApplicationContext<Context>())
        assertNull(AuthenticatedRouteAdvertisementCodec.create(
            identity, "destination", listOf(identity.nodeId, "a", "b", "c", "d", "e", "f", "g", "destination"), 1L, 10_000L
        ))
    }

    @Test fun replayWatermarkSurvivesControlPlaneRestart() {
        val now = 20_000L
        val rows = mutableMapOf<Pair<String, String>, Long>()
        val store = object : RouteSequenceWatermarkStore {
            override fun lastSequence(origin: String, destination: String): Long = rows[origin to destination] ?: 0L
            override fun recordSequence(origin: String, destination: String, sequence: Long): Boolean {
                val key = origin to destination
                if (sequence <= (rows[key] ?: 0L)) return false
                rows[key] = sequence
                return true
            }
        }
        val route = RouteAdvertisement("origin", "destination", listOf("origin", "destination"), 7, now + 60_000, "d".repeat(64), byteArrayOf(1), 1)
        assertTrue(AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { now }, store).accept(route, "local"))
        // A newly constructed control plane has no in-memory history; the durable store still blocks replay.
        assertFalse(AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { now }, store).accept(route, "local"))
    }

    @Test fun failedReplayWatermarkCommitRejectsRoute() {
        val now = 30_000L
        val failingStore = object : RouteSequenceWatermarkStore {
            override fun lastSequence(origin: String, destination: String): Long = 0L
            override fun recordSequence(origin: String, destination: String, sequence: Long): Boolean = false
        }
        val route = RouteAdvertisement("origin", "destination", listOf("origin", "destination"), 1, now + 60_000, "d".repeat(64), byteArrayOf(1), 1)
        assertFalse(AuthenticatedRouteControlPlane(RouteAdvertisementVerifier { true }, { now }, failingStore).accept(route, "local"))
    }

}
