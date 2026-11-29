package com.meshnet.app.roadmap

object AddressConflictResolver {
    /**
     * Resolves only competing observations of the same peer and the same authenticated key.
     * Lease generations are local to a peer and must never be compared across different peers.
     * Distinct peers claiming one IPv4 address remain an explicit conflict (no automatic winner).
     */
    fun winner(a: AuthenticatedAddressClaim, b: AuthenticatedAddressClaim): AuthenticatedAddressClaim? {
        if (a.ipv4 != b.ipv4 || a.peerId != b.peerId ||
            a.publicKeyFingerprint != b.publicKeyFingerprint) return null
        if (a.generation != b.generation) return if (a.generation > b.generation) a else b
        if (a.issuedAt != b.issuedAt) return if (a.issuedAt > b.issuedAt) a else b
        if (a.expiresAt != b.expiresAt) return if (a.expiresAt > b.expiresAt) a else b
        return if (a.signature.contentEquals(b.signature)) a else null
    }

    fun conflicts(claims: Collection<AuthenticatedAddressClaim>): Map<Long, List<AuthenticatedAddressClaim>> =
        claims.groupBy { it.ipv4 }.filterValues { entries -> entries.map { it.peerId }.distinct().size > 1 }
}
