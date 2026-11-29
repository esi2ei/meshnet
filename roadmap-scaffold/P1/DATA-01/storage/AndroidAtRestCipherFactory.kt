package com.meshnet.app.roadmap

/** Derives non-exportable AndroidKeyStore aliases per group; callers must fail closed on null. */
class AndroidAtRestCipherFactory(private val keys: DatabaseKeyProvider) {
    fun forGroup(groupId: String): AuthenticatedBlobCipher? {
        if (!RoadmapPrimitives.isSha256(groupId)) return null
        val alias = "meshnet-group-${RoadmapPrimitives.sha256(groupId.toByteArray()).take(24)}"
        val key = runCatching { keys.key(alias) }.getOrNull() ?: return null
        return AesGcmAuthenticatedBlobCipher(key)
    }
}
