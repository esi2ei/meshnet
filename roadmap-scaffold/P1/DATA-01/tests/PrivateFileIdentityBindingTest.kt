package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class PrivateFileIdentityBindingTest {
    @Test fun stableNodeIdentityIsDeterministicAndFixedWidth() {
        val first = PrivateFileIdentityBinding.stableIdForNodeId("meshNodeIdentity_123456")
        val again = PrivateFileIdentityBinding.stableIdForNodeId("meshNodeIdentity_123456")
        val other = PrivateFileIdentityBinding.stableIdForNodeId("meshNodeIdentity_123457")
        assertEquals(first, again)
        assertTrue(first != other)
        assertTrue(PrivateFileIdentityBinding.isStableId(first))
        assertEquals(64, first.length)
    }

    @Test fun encodedPublicKeyFingerprintIsDeterministicAndDistinct() {
        val keyA = "A".repeat(122)
        val keyB = "B".repeat(122)
        val first = PrivateFileIdentityBinding.keyFingerprintForPublicKey(keyA)
        assertEquals(first, PrivateFileIdentityBinding.keyFingerprintForPublicKey(keyA))
        assertTrue(first != PrivateFileIdentityBinding.keyFingerprintForPublicKey(keyB))
        assertEquals(64, first.length)
    }

    @Test fun malformedIdentityInputsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateFileIdentityBinding.stableIdForNodeId("short")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivateFileIdentityBinding.keyFingerprintForPublicKey("not-a-key")
        }
        assertFalse(PrivateFileIdentityBinding.isStableId("aabb"))
    }
}
