package com.meshnet.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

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
    fun rejectsPublicAndLoopbackAddressesFromUntrustedDiscoveryRecords() {
        assertTrue(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("192.168.43.1")))
        assertTrue(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("169.254.1.1")))
        assertTrue(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("fc00::1")))
        assertTrue(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("fd12:3456::1")))
        assertFalse(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("2001:db8::1")))
        assertFalse(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(MeshWifiLanPolicy.isLocalAddress(InetAddress.getByName("::1")))
    }

    @Test
    fun acceptsTheUrlSafeNodeIdAlphabetUsedByDeviceFingerprints() {
        assertTrue(MeshWifiLanPolicy.isValidNodeId("Abcdef_0123456789-"))
        assertFalse(MeshWifiLanPolicy.isValidNodeId("node id"))
        assertFalse(MeshWifiLanPolicy.isValidNodeId("node/other"))
    }

    @Test
    fun lanHandshakeAdmissionRequiresAnActiveKeyBoundMember() {
        assertTrue(MeshWifiLanPolicy.mayAdmitLanHandshake("ACTIVE", true))
        assertFalse(MeshWifiLanPolicy.mayAdmitLanHandshake("ACTIVE", false))
        assertFalse(MeshWifiLanPolicy.mayAdmitLanHandshake("INCOMPLETE", true))
        assertFalse(MeshWifiLanPolicy.mayAdmitLanHandshake("REVOKED", true))
        assertFalse(MeshWifiLanPolicy.mayAdmitLanHandshake(null, true))
    }

    @Test
    fun boundsConcurrentOutboundConnectionAttempts() {
        assertTrue(MeshWifiLanPolicy.canStartConnectionAttempt(true, 0))
        assertTrue(MeshWifiLanPolicy.canStartConnectionAttempt(true, 7))
        assertFalse(MeshWifiLanPolicy.canStartConnectionAttempt(true, 8))
        assertFalse(MeshWifiLanPolicy.canStartConnectionAttempt(false, 0))
    }
}
