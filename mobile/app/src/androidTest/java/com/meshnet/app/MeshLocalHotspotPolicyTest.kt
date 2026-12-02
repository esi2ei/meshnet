package com.meshnet.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshLocalHotspotPolicyTest {
    @Test
    fun acceptsOnlyNamedWpaProtectedHotspots() {
        assertTrue(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", "12345678"))
        assertTrue(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", "a".repeat(63)))
        assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("", "12345678"))
        assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", ""))
        assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", "1234567"))
        assertFalse(MeshLocalHotspotPolicy.hasProtectedCredentials("MeshNet-Local", "a".repeat(64)))
    }
}
