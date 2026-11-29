package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class PeerChurnAndDuplicateIdentityTest {
    @Test fun duplicatePeerIdWithDifferentKeyDoesNotResolveAutomatically() {
        val a = AuthenticatedAddressClaim("peer", "a".repeat(64), 42, 3, 1, 999, byteArrayOf(1))
        val b = a.copy(publicKeyFingerprint = "b".repeat(64))
        assertNull(AddressConflictResolver.winner(a,b))
    }
}
