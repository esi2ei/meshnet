package com.meshnet.app.roadmap


data class ManagerRecord(val managerId: String, val generation: Long, val active: Boolean, val suspendedAt: Long?)
data class ManagerTransitionAuthorization(
    val ownerId: String,
    val targetManagerId: String,
    val expectedGeneration: Long,
    val action: String,
    val createdAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, ownerId, targetManagerId, expectedGeneration.toString(), action, createdAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.manager.transition.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            targetManagerId: String,
            expectedGeneration: Long,
            action: String,
            createdAt: Long
        ): ManagerTransitionAuthorization {
            require(RoadmapPrimitives.isIdentifier(identity.nodeId, 64) &&
                RoadmapPrimitives.isIdentifier(targetManagerId, 64) && expectedGeneration >= 0L &&
                action.matches(Regex("(?:SUSPEND|REPLACE:[A-Za-z0-9_-]{1,64})")) && createdAt > 0L)
            val unsigned = ManagerTransitionAuthorization(
                identity.nodeId, targetManagerId, expectedGeneration, action, createdAt, byteArrayOf(1)
            )
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface ManagerTransitionVerifier {
    fun verify(authorization: ManagerTransitionAuthorization, canonicalPayload: ByteArray): Boolean
}

object ManagerSuspensionAndReplacement {
    /** Legacy signatures are retained for source compatibility but cannot authorize a role change. */
    @Deprecated("An owner-signed authorization is required")
    fun suspend(manager: ManagerRecord, now: Long): ManagerRecord? = null

    @Deprecated("A boolean is not an owner signature; use the authorization overload")
    fun replace(current: ManagerRecord, newManagerId: String, ownerApproved: Boolean): ManagerRecord? = null

    /** Refuses unauthenticated role changes. */
    fun suspend(
        manager: ManagerRecord,
        now: Long,
        authorization: ManagerTransitionAuthorization,
        verifier: ManagerTransitionVerifier
    ): ManagerRecord? {
        if (!validAuthorization(manager, now, authorization, "SUSPEND", verifier) || !manager.active ||
            manager.suspendedAt != null || manager.generation < 0L || manager.generation == Long.MAX_VALUE) return null
        return manager.copy(active = false, suspendedAt = now, generation = manager.generation + 1L)
    }

    fun replace(
        current: ManagerRecord,
        newManagerId: String,
        now: Long,
        authorization: ManagerTransitionAuthorization,
        verifier: ManagerTransitionVerifier
    ): ManagerRecord? {
        if (current.active || current.suspendedAt == null || current.suspendedAt !in 1..now ||
            authorization.createdAt < current.suspendedAt || current.generation < 0L || current.generation == Long.MAX_VALUE ||
            !RoadmapPrimitives.isIdentifier(newManagerId, 64) || newManagerId == current.managerId ||
            !validAuthorization(current, now, authorization, "REPLACE:$newManagerId", verifier)) return null
        return ManagerRecord(newManagerId, current.generation + 1L, true, null)
    }

    private fun validAuthorization(
        manager: ManagerRecord,
        now: Long,
        auth: ManagerTransitionAuthorization,
        action: String,
        verifier: ManagerTransitionVerifier
    ): Boolean {
        if (now <= 0L || !RoadmapPrimitives.isIdentifier(manager.managerId, 64) ||
            !RoadmapPrimitives.isIdentifier(auth.ownerId, 64) || auth.targetManagerId != manager.managerId ||
            manager.generation < 0L || auth.expectedGeneration != manager.generation || auth.action != action ||
            auth.createdAt <= 0L ||
            (auth.createdAt > now && auth.createdAt - now > MAX_CLOCK_SKEW_MS) ||
            (auth.createdAt < now && now - auth.createdAt > MAX_AUTH_AGE_MS) || auth.signature.size !in 8..128) return false
        return runCatching { verifier.verify(auth, auth.canonicalPayload()) }.getOrDefault(false)
    }

    private const val MAX_CLOCK_SKEW_MS = 5L * 60L * 1000L
    private const val MAX_AUTH_AGE_MS = 24L * 60L * 60L * 1000L
}
