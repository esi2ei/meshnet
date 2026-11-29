package com.meshnet.app

import org.junit.Assert.*
import org.junit.Test

class MeshRouteRegistryTest {
    @Test fun authenticatedRouteUsesOnlyTheVerifiedIngressAsNextHop() {
        val registry = MeshRouteRegistry()
        assertTrue(registry.observeAuthenticatedPath("local", listOf("origin", "destination"), "BLE/peer-a", 1_000L))
        assertEquals(listOf("BLE/peer-a"), registry.nextHopsFor("destination", 1_000L))
        assertEquals(listOf(listOf("local", "origin", "destination")), registry.authenticatedPathsForAdvertisement("local", 1_000L))
    }

    @Test fun disconnectedIngressFallsBackToAnotherAuthenticatedIngress() {
        val registry = MeshRouteRegistry()
        val path = listOf("origin", "destination")
        assertTrue(registry.observeAuthenticatedPath("local", path, "BLE/peer-a", 1_000L))
        registry.observeAuthenticatedPath("local", path, "WIFI/peer-b", 1_001L)
        registry.removePeer("BLE/peer-a")
        assertEquals(listOf("WIFI/peer-b"), registry.nextHopsFor("destination", 1_002L))
        assertEquals(listOf(listOf("local", "origin", "destination")), registry.authenticatedPathsForAdvertisement("local", 1_002L))
    }

    @Test fun globalBridgeIngressBecomesAnAuthenticatedVirtualNextHop() {
        val registry = MeshRouteRegistry()
        assertTrue(registry.observeAuthenticatedPath(
            "local", listOf("remote_bridge", "destination"), "GLOBAL/remote_bridge", 2_000L
        ))
        assertEquals(listOf("GLOBAL/remote_bridge"), registry.nextHopsFor("destination", 2_000L))
        assertEquals(
            listOf(listOf("local", "remote_bridge", "destination")),
            registry.authenticatedPathsForAdvertisement("local", 2_000L)
        )
    }

    @Test fun routesContainingLocalNodeOrMalformedIdentifiersAreRejected() {
        val registry = MeshRouteRegistry()
        assertFalse(registry.observeAuthenticatedPath("local", listOf("origin", "local", "destination"), "BLE/peer", 1_000L))
        assertFalse(registry.observeAuthenticatedPath("local", listOf("origin", "bad node"), "BLE/peer", 1_000L))
        assertTrue(registry.authenticatedPathsForAdvertisement("local", 1_000L).isEmpty())
    }
}
