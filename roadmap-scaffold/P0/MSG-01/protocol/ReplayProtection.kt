package com.meshnet.app.roadmap


data class ReplayKey(val groupId: String, val origin: String, val messageId: String, val snapshotDigest: String)
interface DurableReplayStore { /** Atomically inserts key once; false means duplicate or equivocation. */ fun insertIfAbsent(key: ReplayKey, canonicalDigest: String, expiresAt: Long): Boolean }

class ReplayProtection(private val store: DurableReplayStore, private val now: () -> Long = System::currentTimeMillis) {
    fun accept(frame: ProtocolV7Frame): Boolean {
        val current = now()
        if (!frame.validate(current)) return false
        val digest = RoadmapPrimitives.sha256(frame.signatureTranscript() + frame.signature)
        val expiresAt = runCatching { Math.addExact(frame.createdAt, ProtocolV7Frame.MAX_AGE_MS_FOR_REPLAY) }.getOrNull() ?: return false
        return store.insertIfAbsent(ReplayKey(frame.groupId, frame.origin, frame.messageId, frame.snapshotDigest), digest, expiresAt)
    }
}
