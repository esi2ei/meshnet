package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressCollisionTest {
    @Test fun collisionWinnerRequiresTheSamePeerAndAuthenticatedKey() {
        val older = AuthenticatedAddressClaim(
            peerId = "peer_a",
            publicKeyFingerprint = "a".repeat(64),
            ipv4 = AddressLeaseStore.CGNAT_MIN + 10,
            generation = 7,
            issuedAt = 2,
            expiresAt = 99,
            signature = byteArrayOf(1)
        )
        val newer = older.copy(generation = 8, signature = byteArrayOf(2))
        assertEquals(8L, AddressConflictResolver.winner(older, newer)?.generation)
        assertNull(AddressConflictResolver.winner(
            older,
            newer.copy(publicKeyFingerprint = "b".repeat(64), generation = 9)
        ))
        assertNull(AddressConflictResolver.winner(older, newer.copy(peerId = "peer_b")))
    }
}
