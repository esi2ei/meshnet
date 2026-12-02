package com.meshnet.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshWifiLanTransportTest {
    @Test
    fun onlyOneDeviceInitiatesTheSamePeerConnection() {
        val first = "A-device-node"
        val second = "B-device-node"

        assertTrue(MeshWifiLanPolicy.shouldInitiateConnection(first, second))
        assertFalse(MeshWifiLanPolicy.shouldInitiateConnection(second, first))
    }

    @Test
    fun doesNotConnectToItselfOrAnInvalidDiscoveryIdentity() {
        assertFalse(MeshWifiLanPolicy.shouldInitiateConnection("same-node", "same-node"))
        assertFalse(MeshWifiLanPolicy.shouldInitiateConnection("", "remote-node"))
        assertFalse(MeshWifiLanPolicy.shouldInitiateConnection("local-node", "remote:node"))
        assertFalse(MeshWifiLanPolicy.shouldInitiateConnection("local-node", "x".repeat(33)))
    }

    @Test
    fun acceptsTheUrlSafeNodeIdAlphabetUsedByDeviceFingerprints() {
        assertTrue(MeshWifiLanPolicy.isValidNodeId("Abcdef_0123456789-"))
        assertFalse(MeshWifiLanPolicy.isValidNodeId("node id"))
        assertFalse(MeshWifiLanPolicy.isValidNodeId("node/other"))
    }
}
