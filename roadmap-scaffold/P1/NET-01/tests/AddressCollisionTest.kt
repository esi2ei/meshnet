package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class AddressCollisionTest {
    @Test fun collisionHasDeterministicWinnerOnlyWithSameIdentityKey() {
        val a = AuthenticatedAddressClaim("a", "a".repeat(64), 7, 2, 1, 99, byteArrayOf(1))
        val b = AuthenticatedAddressClaim("b", "a".repeat(64), 7, 2, 1, 99, byteArrayOf(1))
        assertEquals("a", AddressConflictResolver.winner(a,b)?.peerId)
        assertNull(AddressConflictResolver.winner(a, b.copy(publicKeyFingerprint = "b".repeat(64))))
    }
}
