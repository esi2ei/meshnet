package com.meshnet.app.roadmap

/** Permissions are deliberately explicit; knowing a content digest is never a grant. */
enum class FilePermission { READ, DOWNLOAD, FORWARD, DELETE }

data class FileAccessGrant(
    val fileId: String,
    val groupId: String,
    val ownerId: String,
    val recipientId: String,
    val recipientKeyFingerprint: String,
    val permissions: Set<FilePermission>,
    val issuedAt: Long,
    val expiresAt: Long,
    val version: Long,
    val revoked: Boolean,
    val signature: ByteArray
) {
    /** Stable, domain-separated payload. The signature itself is intentionally excluded. */
    fun canonicalPayload(): ByteArray = buildString {
        append("meshnet-private-file-grant-v1\n")
        append(fileId).append('\n')
        append(groupId).append('\n')
        append(ownerId).append('\n')
        append(recipientId).append('\n')
        append(recipientKeyFingerprint).append('\n')
        append(permissions.map { it.name }.sorted().joinToString(",")).append('\n')
        append(issuedAt).append('\n')
        append(expiresAt).append('\n')
        append(version).append('\n')
        append(if (revoked) "1" else "0").append('\n')
    }.toByteArray(Charsets.UTF_8)

    fun immutableCopy(): FileAccessGrant = copy(
        permissions = permissions.toSet(),
        signature = signature.copyOf()
    )
}

fun interface FileAccessGrantVerifier {
    /** Verify the owner signature over [canonicalPayload] using the trusted owner identity. */
    fun verify(ownerId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

/**
 * Stateless authorization gate. It is intentionally separate from UI/catalogue visibility:
 * every private read, download, forward or delete must call this policy at its enforcement point.
 */
class PrivateFileAuthorization(
    private val verifier: FileAccessGrantVerifier,
    private val clock: RoadmapClock = SystemRoadmapClock
) {
    fun verifyGrant(grant: FileAccessGrant?): Boolean {
        if (grant == null || !hasValidShape(grant)) return false
        val now = clock.nowMillis()
        if (now <= 0 || grant.issuedAt > now + MAX_CLOCK_SKEW_MS || grant.expiresAt <= now) return false
        if (grant.expiresAt - grant.issuedAt > MAX_GRANT_LIFETIME_MS) return false
        return runCatching {
            verifier.verify(grant.ownerId, grant.canonicalPayload(), grant.signature.copyOf())
        }.getOrDefault(false)
    }

    fun authorize(
        grant: FileAccessGrant?,
        fileId: String,
        groupId: String,
        ownerId: String,
        recipientId: String,
        recipientKeyFingerprint: String,
        permission: FilePermission
    ): Boolean {
        if (grant == null || grant.revoked || !verifyGrant(grant)) return false
        return grant.fileId == fileId && grant.groupId == groupId && grant.ownerId == ownerId &&
            grant.recipientId == recipientId && grant.recipientKeyFingerprint == recipientKeyFingerprint &&
            permission in grant.permissions
    }

    companion object {
        const val MAX_GRANT_LIFETIME_MS = 90L * 24 * 60 * 60 * 1000
        const val MAX_CLOCK_SKEW_MS = 2L * 60 * 1000
        const val MAX_SIGNATURE_BYTES = 128

        fun hasValidShape(grant: FileAccessGrant): Boolean =
            RoadmapPrimitives.isSha256(grant.fileId) &&
                RoadmapPrimitives.isSha256(grant.groupId) &&
                RoadmapPrimitives.isSha256(grant.ownerId) &&
                RoadmapPrimitives.isSha256(grant.recipientId) &&
                RoadmapPrimitives.isSha256(grant.recipientKeyFingerprint) &&
                grant.permissions.isNotEmpty() && grant.permissions.size <= FilePermission.values().size &&
                grant.issuedAt > 0 && grant.expiresAt > grant.issuedAt && grant.version > 0 &&
                grant.signature.isNotEmpty() && grant.signature.size <= MAX_SIGNATURE_BYTES
    }
}

interface PrivateFileGrantPersistence {
    /** Replace a record only with a strictly newer owner-signed version. */
    fun putIfNewer(grant: FileAccessGrant): Boolean
    fun get(fileId: String, ownerId: String, recipientId: String): FileAccessGrant?
}

/** Validates the owner signature before durable storage and checks it again at use time. */
class PrivateFileGrantRepository(
    private val persistence: PrivateFileGrantPersistence,
    private val authorization: PrivateFileAuthorization
) {
    fun install(grant: FileAccessGrant): Boolean =
        authorization.verifyGrant(grant) && persistence.putIfNewer(grant.immutableCopy())

    fun authorize(
        fileId: String,
        groupId: String,
        ownerId: String,
        recipientId: String,
        recipientKeyFingerprint: String,
        permission: FilePermission
    ): Boolean = authorization.authorize(
        persistence.get(fileId, ownerId, recipientId), fileId, groupId, ownerId,
        recipientId, recipientKeyFingerprint, permission
    )
}
