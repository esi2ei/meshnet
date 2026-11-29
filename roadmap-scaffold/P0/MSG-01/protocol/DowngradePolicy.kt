package com.meshnet.app.roadmap

interface ProtocolFloorStore { fun floor(peerId: String, keyFingerprint: String): Int?; fun raise(peerId: String, keyFingerprint: String, version: Int): Boolean }

/** Refuses implicit downgrade after a peer has advertised a stronger authenticated version. */
class DowngradePolicy(private val floors: ProtocolFloorStore) {
    enum class Result { ACCEPT_V6_BEST_EFFORT, ACCEPT_V7, REJECT_DOWNGRADE, REJECT_UNAUTHENTICATED }
    fun decide(peerId: String, fingerprint: String, advertised: Int, authenticated: Boolean, explicitBestEffortV6: Boolean): Result {
        if (!authenticated || !RoadmapPrimitives.isIdentifier(peerId, 64) || !RoadmapPrimitives.isSha256(fingerprint)) return Result.REJECT_UNAUTHENTICATED
        val floor = floors.floor(peerId, fingerprint) ?: return Result.REJECT_UNAUTHENTICATED
        if (advertised < floor) return Result.REJECT_DOWNGRADE
        if (advertised >= 7) return if (floors.raise(peerId, fingerprint, advertised)) Result.ACCEPT_V7 else Result.REJECT_UNAUTHENTICATED
        return if (advertised == 6 && explicitBestEffortV6 && floor <= 6) Result.ACCEPT_V6_BEST_EFFORT else Result.REJECT_DOWNGRADE
    }
}
