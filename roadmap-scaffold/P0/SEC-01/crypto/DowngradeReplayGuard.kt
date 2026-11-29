package com.meshnet.app.roadmap


class DowngradeReplayGuard(private val downgrade: DowngradePolicy, private val replay: ReplayProtection) {
    fun accept(peerId: String, fingerprint: String, version: Int, authenticated: Boolean, frame: ProtocolV7Frame): Boolean {
        if (version != ProtocolV7Frame.VERSION) return false
        if (downgrade.decide(peerId, fingerprint, version, authenticated, explicitBestEffortV6 = false) != DowngradePolicy.Result.ACCEPT_V7) return false
        return replay.accept(frame)
    }
}
