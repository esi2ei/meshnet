package com.meshnet.app

import android.util.Base64
import com.meshnet.app.roadmap.FileAccessGrant
import com.meshnet.app.roadmap.FilePermission
import com.meshnet.app.roadmap.FilePrivateFileGrantPersistence
import com.meshnet.app.roadmap.PrivateFileAuthorization
import com.meshnet.app.roadmap.PrivateFileIdentityBinding
import com.meshnet.app.roadmap.PrivateFileGrantRepository
import com.meshnet.app.roadmap.RecipientApproval
import com.meshnet.app.roadmap.RecipientApprovalPolicy
import com.meshnet.app.roadmap.RecipientApprovalVerifier
import com.meshnet.app.roadmap.FileAccessGrantVerifier
import com.meshnet.app.roadmap.FileRevocation
import com.meshnet.app.roadmap.FileRevocationPersistence
import com.meshnet.app.roadmap.FileRevocationVerifier
import com.meshnet.app.roadmap.DurableRevocationQueue
import com.meshnet.app.roadmap.SqliteRoadmapBlobPersistence
import com.meshnet.app.roadmap.RoadmapPrimitives
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Active Android composition for private-file grants. Grant values are encrypted through the
 * active group's Keystore-backed SQLite roadmap blob adapter. The shortened MeshNet node ID is
 * mapped to the 32-byte stable identifier expected by the roadmap policy; mapping is accepted
 * only when the membership record's P-256 public key independently derives that node ID.
 */
internal class AndroidPrivateFileAccessRuntime(
    private val groupId: String,
    private val identity: MeshDeviceIdentity,
    blobs: SqliteRoadmapBlobPersistence,
    private val membership: MeshGroupMembershipStore
) {
    private data class TrustedDevice(
        val nodeId: String,
        val stableId: String,
        val publicKey: String,
        val keyFingerprint: String
    )

    private val persistence = FilePrivateFileGrantPersistence(blobs, groupId)
    private val revocationPersistence = FileRevocationPersistence(blobs)
    private val revocationQueue = DurableRevocationQueue(
        revocationPersistence,
        FileRevocationVerifier { record ->
            runCatching {
                val owner = trustedByStableId(record.ownerId)
                owner != null && owner.keyFingerprint == record.ownerKeyFingerprint &&
                    MeshDeviceIdentity.verifyDetachedBytes(
                        owner.publicKey, owner.nodeId, REVOCATION_SIGNATURE_DOMAIN,
                        record.canonicalPayload(), record.signature
                    )
            }.getOrDefault(false)
        }
    )
    private val authorization = PrivateFileAuthorization(
        FileAccessGrantVerifier verifier@{ ownerId, payload, signature ->
            val owner = trustedByStableId(ownerId) ?: return@verifier false
            MeshDeviceIdentity.verifyDetachedBytes(
                owner.publicKey, owner.nodeId, GRANT_SIGNATURE_DOMAIN, payload, signature
            )
        }
    )
    private val grants = PrivateFileGrantRepository(persistence, authorization)

    init {
        require(RoadmapPrimitives.isSha256(groupId))
        require(identity.nodeId.matches(Regex("[A-Za-z0-9_-]{20,32}")))
    }

    fun createGrant(
        fileId: String,
        recipientNodeId: String,
        permissions: Set<FilePermission> = setOf(FilePermission.READ, FilePermission.DOWNLOAD),
        lifetimeMs: Long = DEFAULT_GRANT_LIFETIME_MS,
        revoked: Boolean = false,
        now: Long = System.currentTimeMillis()
    ): FileAccessGrant? {
        if (!RoadmapPrimitives.isSha256(fileId) || now <= 0L ||
            lifetimeMs !in 1..PrivateFileAuthorization.MAX_GRANT_LIFETIME_MS ||
            permissions.isEmpty() || permissions.size > FilePermission.values().size) return null
        val owner = trustedByNodeId(identity.nodeId) ?: return null
        val recipient = trustedByNodeId(recipientNodeId) ?: return null
        val previous = persistence.get(fileId, owner.stableId, recipient.stableId)
        // Grant/revoke versions are monotonic for the file, not only for one recipient.
        // Otherwise revoking a lower-version recipient after a higher-version revoke would be
        // rejected by the durable file-wide revocation queue.
        val fileVersions = persistence.listForFile(fileId)
            .filter { it.ownerId == owner.stableId }
            .map { it.version }
        val nextVersion = com.meshnet.app.roadmap.FileGrantVersioning.nextVersion(previous?.version, fileVersions)
            ?: return null
        val unsigned = FileAccessGrant(
            fileId = fileId,
            groupId = groupId,
            ownerId = owner.stableId,
            recipientId = recipient.stableId,
            recipientKeyFingerprint = recipient.keyFingerprint,
            permissions = permissions.toSet(),
            issuedAt = now,
            expiresAt = now + lifetimeMs,
            version = nextVersion,
            revoked = revoked,
            signature = byteArrayOf(1)
        )
        val signed = runCatching {
            unsigned.copy(signature = identity.signDetachedBytes(GRANT_SIGNATURE_DOMAIN, unsigned.canonicalPayload()))
        }.getOrNull() ?: return null
        return signed.takeIf { grants.install(it) }
    }

    fun grantMatchesPeers(grant: FileAccessGrant, ownerNodeId: String, recipientNodeId: String): Boolean {
        val owner = trustedByNodeId(ownerNodeId) ?: return false
        val recipient = trustedByNodeId(recipientNodeId) ?: return false
        return grant.ownerId == owner.stableId && grant.recipientId == recipient.stableId &&
            grant.recipientKeyFingerprint == recipient.keyFingerprint && grant.groupId == groupId
    }

    /**
     * Advances every stored recipient grant for a file to a signed revoked generation.
     * Previously enrolled LEFT devices are included only when the old public key still maps
     * to the exact recipient fingerprint; this lets a queued revocation survive a disconnect
     * without trusting a replacement key that reused a node identifier.
     */
    fun revokeAllForFile(fileId: String, now: Long = System.currentTimeMillis()): List<Pair<String, FileAccessGrant>>? {
        if (!RoadmapPrimitives.isSha256(fileId) || now <= 0L) return null
        val owner = trustedByNodeId(identity.nodeId) ?: return null
        val previousGrants = persistence.listForFile(fileId).filter { it.ownerId == owner.stableId }
        if (previousGrants.isEmpty()) return emptyList()

        // Retry paths include already-revoked rows. If a prior process died after committing
        // grant records but before committing the owner queue, this reconstructs the exact
        // revocation record instead of silently abandoning those recipients.
        val alreadyRevokedAtOneVersion = previousGrants.all { it.revoked } &&
            previousGrants.map { it.version }.distinct().size == 1
        val targetVersion = if (alreadyRevokedAtOneVersion) {
            previousGrants.first().version
        } else {
            (previousGrants.maxOfOrNull { it.version } ?: 0L) + 1L
        }
        if (targetVersion <= 0L) return null

        val roster = membership.roster(groupId)
        val prepared = ArrayList<Pair<String, FileAccessGrant>>(previousGrants.size)
        for (previous in previousGrants) {
            val candidates = roster.filter {
                stableId(it.memberId) == previous.recipientId && it.status in setOf("ACTIVE", "LEFT")
            }
            val recipient = candidates.singleOrNull() ?: return null
            if (!MeshDeviceIdentity.verifyPublicKeyBinding(recipient.publicKey, recipient.memberId) ||
                keyFingerprint(recipient.publicKey) != previous.recipientKeyFingerprint) return null

            val signed = if (previous.revoked && previous.version == targetVersion) {
                previous.immutableCopy()
            } else {
                val unsigned = previous.copy(
                    issuedAt = now,
                    expiresAt = maxOf(now + DEFAULT_GRANT_LIFETIME_MS, previous.expiresAt),
                    version = targetVersion,
                    revoked = true,
                    signature = byteArrayOf(1)
                )
                runCatching {
                    unsigned.copy(signature = identity.signDetachedBytes(GRANT_SIGNATURE_DOMAIN, unsigned.canonicalPayload()))
                }.getOrNull() ?: return null
            }
            prepared += recipient.memberId to signed
        }

        // Prepare all signed recipient records before the first write. Writes are individually
        // atomic; any partial failure remains recoverable because a retry includes revoked rows.
        for ((recipientNodeId, grant) in prepared) {
            val existing = persistence.get(grant.fileId, grant.ownerId, grant.recipientId)
            val exactAlreadyInstalled = existing != null && existing.version == grant.version &&
                existing.canonicalPayload().contentEquals(grant.canonicalPayload()) &&
                existing.signature.contentEquals(grant.signature)
            if (!exactAlreadyInstalled && !grants.install(grant)) return null
            if (recipientNodeId.isBlank()) return null
        }
        return prepared.map { (recipientNodeId, grant) -> recipientNodeId to grant.immutableCopy() }
    }

    /**
     * Persists one owner-signed file-wide revocation generation and its exact recipient set.
     * The caller must commit this queue before deleting the owner copy or reporting completion.
     */
    fun enqueueRevocations(revokedGrants: List<Pair<String, FileAccessGrant>>, now: Long = System.currentTimeMillis()): Boolean {
        if (revokedGrants.isEmpty()) return true
        if (now <= 0L) return false
        val owner = trustedByNodeId(identity.nodeId) ?: return false
        val grants = revokedGrants.map { it.second }
        val first = grants.first()
        if (grants.any {
                !it.revoked || it.fileId != first.fileId || it.ownerId != owner.stableId ||
                    it.version != first.version || it.groupId != groupId
            }) return false
        val recipients = revokedGrants.map { (nodeId, grant) ->
            val roster = membership.roster(groupId).singleOrNull {
                it.memberId == nodeId && it.status in setOf("ACTIVE", "LEFT")
            } ?: return false
            if (!MeshDeviceIdentity.verifyPublicKeyBinding(roster.publicKey, nodeId) ||
                stableId(nodeId) != grant.recipientId || keyFingerprint(roster.publicKey) != grant.recipientKeyFingerprint) return false
            grant.recipientId
        }.toSet()
        if (recipients.size != revokedGrants.size) return false
        val existing = revocationQueue.find(first.fileId)
        val signed = if (existing != null && existing.version == first.version) {
            // Reuse the exact signed generation after a crash/retry. Same-version recipient
            // changes are refused rather than silently resetting the durable ACK set.
            if (existing.ownerId != owner.stableId || existing.ownerKeyFingerprint != owner.keyFingerprint ||
                existing.requiredRecipients != recipients) return false
            existing
        } else {
            if (existing != null && existing.version > first.version) return false
            val unsigned = FileRevocation(
                fileId = first.fileId,
                ownerId = owner.stableId,
                ownerKeyFingerprint = owner.keyFingerprint,
                version = first.version,
                createdAt = now,
                requiredRecipients = recipients,
                signature = byteArrayOf(1)
            )
            runCatching {
                unsigned.copy(signature = identity.signDetachedBytes(REVOCATION_SIGNATURE_DOMAIN, unsigned.canonicalPayload()))
            }.getOrNull() ?: return false
        }
        return revocationQueue.enqueue(signed)
    }

    /** Pending revocations are filtered by each recipient's durable ACK state. */
    fun pendingRevocationDeliveries(limitPerRecipient: Int = 16): List<Pair<String, FileAccessGrant>> {
        if (limitPerRecipient !in 1..128) return emptyList()
        val owner = trustedByNodeId(identity.nodeId) ?: return emptyList()
        val roster = membership.roster(groupId).filter { it.status in setOf("ACTIVE", "LEFT") }
        val result = ArrayList<Pair<String, FileAccessGrant>>()
        for (member in roster) {
            if (member.memberId == identity.nodeId ||
                !MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, member.memberId)) continue
            val recipientStableId = stableId(member.memberId)
            val pending = revocationQueue.nextBatchForRecipient(recipientStableId, limitPerRecipient)
            for (record in pending) {
                if (record.ownerId != owner.stableId || record.ownerKeyFingerprint != owner.keyFingerprint) continue
                val grant = persistence.get(record.fileId, record.ownerId, recipientStableId) ?: continue
                // A newer owner-signed grant or revocation is authoritative for this recipient.
                // Retire only this peer's stale retry obligation; other recipients in the older
                // generation keep their independent pending/ACK state.
                if (grant.version > record.version) {
                    revocationQueue.supersede(record.fileId, record.version, recipientStableId)
                    continue
                }
                if (!grant.revoked || grant.version != record.version ||
                    grant.recipientKeyFingerprint != keyFingerprint(member.publicKey)) continue
                result += member.memberId to grant.immutableCopy()
            }
        }
        return result.distinctBy { it.first to it.second.fileId }
    }

    /** The outer signed MeshFrame authenticates the peer; this additionally checks its enrolled key. */
    fun acknowledgeRevocation(fileId: String, version: Long, authenticatedPeerNodeId: String): Boolean {
        if (!RoadmapPrimitives.isSha256(fileId) || version <= 0L ||
            !authenticatedPeerNodeId.matches(Regex("[A-Za-z0-9_-]{20,32}"))) return false
        val member = membership.roster(groupId).singleOrNull {
            it.memberId == authenticatedPeerNodeId && it.status in setOf("ACTIVE", "LEFT")
        } ?: return false
        if (!MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, authenticatedPeerNodeId)) return false
        return revocationQueue.acknowledge(fileId, version, stableId(authenticatedPeerNodeId))
    }

    /** Returns only locally ACTIVE peers whose public keys cryptographically bind to their node IDs. */
    fun activeRecipientNodeIds(): List<String> = membership.roster(groupId)
        .asSequence()
        .filter { it.memberId != identity.nodeId && it.status == "ACTIVE" }
        .filter { MeshDeviceIdentity.verifyPublicKeyBinding(it.publicKey, it.memberId) }
        .map { it.memberId }
        .distinct()
        .sorted()
        .toList()

    /** Installs only a grant for this exact local device and an ACTIVE, key-consistent owner. */
    fun installGrant(grant: FileAccessGrant): Boolean {
        val local = trustedByNodeId(identity.nodeId) ?: return false
        val owner = trustedByStableId(grant.ownerId) ?: return false
        if (grant.groupId != groupId || grant.recipientId != local.stableId ||
            grant.recipientKeyFingerprint != local.keyFingerprint || owner.stableId != grant.ownerId) return false
        val existing = persistence.get(grant.fileId, grant.ownerId, grant.recipientId)
        if (existing != null && existing.version == grant.version) {
            // Durable directed sends are at-least-once. An exact duplicate grant/revocation
            // is an idempotent success so the recipient can ACK a retransmission after a
            // lost acknowledgement instead of deadlocking the owner's retry queue.
            return existing.groupId == grant.groupId &&
                existing.canonicalPayload().contentEquals(grant.canonicalPayload()) &&
                existing.signature.contentEquals(grant.signature) && authorization.verifyGrant(existing)
        }
        return grants.install(grant)
    }

    fun authorize(
        fileId: String,
        ownerNodeId: String,
        permission: FilePermission
    ): Boolean {
        val owner = trustedByNodeId(ownerNodeId) ?: return false
        val recipient = trustedByNodeId(identity.nodeId) ?: return false
        return grants.authorize(
            fileId, groupId, owner.stableId, recipient.stableId,
            recipient.keyFingerprint, permission
        )
    }

    /**
     * True once any grant history exists for this immutable digest. This is used to distinguish
     * an unknown public transfer from a private file whose catalogue row was removed/revoked.
     * A missing row must never turn a previously private digest into a public fallback.
     */
    fun hasGrantRecord(fileId: String): Boolean =
        RoadmapPrimitives.isSha256(fileId) && persistence.listForFile(fileId).isNotEmpty()

    /** The recipient explicitly signs each private download request with its own device key. */
    fun createRecipientApproval(fileId: String, ownerNodeId: String, now: Long = System.currentTimeMillis()): RecipientApproval? {
        if (!RoadmapPrimitives.isSha256(fileId) || now <= 0L) return null
        val owner = trustedByNodeId(ownerNodeId) ?: return null
        val recipient = trustedByNodeId(identity.nodeId) ?: return null
        val grant = persistence.get(fileId, owner.stableId, recipient.stableId) ?: return null
        if (!grants.authorize(fileId, groupId, owner.stableId, recipient.stableId,
                recipient.keyFingerprint, FilePermission.READ) ||
            !grants.authorize(fileId, groupId, owner.stableId, recipient.stableId,
                recipient.keyFingerprint, FilePermission.DOWNLOAD)) return null
        val unsigned = RecipientApproval(
            fileId, groupId, owner.stableId, recipient.stableId, recipient.keyFingerprint,
            now, minOf(now + RecipientApprovalPolicy.MAX_APPROVAL_LIFETIME_MS, grant.expiresAt),
            UUID.randomUUID().toString().replace("-", ""), byteArrayOf(1)
        )
        return runCatching {
            unsigned.copy(signature = identity.signDetachedBytes(APPROVAL_SIGNATURE_DOMAIN, unsigned.canonicalPayload()))
        }.getOrNull()
    }

    /** Validates request consent against the exact outer authenticated sender and the current grant. */
    fun verifyRecipientApproval(
        approval: RecipientApproval,
        fileId: String,
        ownerNodeId: String,
        requesterNodeId: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (approval.fileId != fileId || approval.groupId != groupId) return false
        val owner = trustedByNodeId(ownerNodeId) ?: return false
        val recipient = trustedByNodeId(requesterNodeId) ?: return false
        if (approval.ownerId != owner.stableId || approval.recipientId != recipient.stableId ||
            approval.recipientKeyFingerprint != recipient.keyFingerprint) return false
        val signedByRecipient = RecipientApprovalPolicy.accepts(
            approval, now,
            RecipientApprovalVerifier approvalVerifier@{ signerId, payload, signature ->
                val signer = trustedByStableId(signerId) ?: return@approvalVerifier false
                signer.stableId == recipient.stableId && MeshDeviceIdentity.verifyDetachedBytes(
                    signer.publicKey, signer.nodeId, APPROVAL_SIGNATURE_DOMAIN, payload, signature
                )
            }
        )
        if (!signedByRecipient) return false
        return grants.authorize(
            fileId, groupId, owner.stableId, recipient.stableId,
            recipient.keyFingerprint, FilePermission.READ
        ) && grants.authorize(
            fileId, groupId, owner.stableId, recipient.stableId,
            recipient.keyFingerprint, FilePermission.DOWNLOAD
        )
    }

    fun encodeGrant(grant: FileAccessGrant): String = JSONObject()
        .put("fileId", grant.fileId)
        .put("groupId", grant.groupId)
        .put("ownerId", grant.ownerId)
        .put("recipientId", grant.recipientId)
        .put("recipientKeyFingerprint", grant.recipientKeyFingerprint)
        .put("permissions", JSONArray().apply { grant.permissions.map { it.name }.sorted().forEach { put(it) } })
        .put("issuedAt", grant.issuedAt)
        .put("expiresAt", grant.expiresAt)
        .put("version", grant.version)
        .put("revoked", grant.revoked)
        .put("signature", encodeBytes(grant.signature))
        .toString()

    fun decodeGrant(encoded: String): FileAccessGrant? = runCatching {
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_WIRE_BYTES)
        val json = JSONObject(encoded)
        val permissionsJson = json.getJSONArray("permissions")
        require(permissionsJson.length() in 1..FilePermission.values().size)
        val permissions = buildSet {
            for (index in 0 until permissionsJson.length()) add(FilePermission.valueOf(permissionsJson.getString(index)))
        }
        require(permissions.size == permissionsJson.length())
        FileAccessGrant(
            json.getString("fileId"), json.getString("groupId"), json.getString("ownerId"),
            json.getString("recipientId"), json.getString("recipientKeyFingerprint"), permissions,
            json.getLong("issuedAt"), json.getLong("expiresAt"), json.getLong("version"),
            json.getBoolean("revoked"), decodeBytes(json.getString("signature"))
        )
    }.getOrNull()

    fun encodeApproval(approval: RecipientApproval): String = JSONObject()
        .put("fileId", approval.fileId)
        .put("groupId", approval.groupId)
        .put("ownerId", approval.ownerId)
        .put("recipientId", approval.recipientId)
        .put("recipientKeyFingerprint", approval.recipientKeyFingerprint)
        .put("approvedAt", approval.approvedAt)
        .put("expiresAt", approval.expiresAt)
        .put("nonce", approval.nonce)
        .put("signature", encodeBytes(approval.signature))
        .toString()

    fun decodeApproval(encoded: String): RecipientApproval? = runCatching {
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_WIRE_BYTES)
        val json = JSONObject(encoded)
        RecipientApproval(
            json.getString("fileId"), json.getString("groupId"), json.getString("ownerId"),
            json.getString("recipientId"), json.getString("recipientKeyFingerprint"),
            json.getLong("approvedAt"), json.getLong("expiresAt"), json.getString("nonce"),
            decodeBytes(json.getString("signature"))
        )
    }.getOrNull()

    private fun trustedByNodeId(nodeId: String): TrustedDevice? {
        if (!nodeId.matches(Regex("[A-Za-z0-9_-]{20,32}"))) return null
        val state = membership.roster(groupId).singleOrNull { it.memberId == nodeId && it.status == "ACTIVE" }
            ?: return null
        if (!MeshDeviceIdentity.verifyPublicKeyBinding(state.publicKey, nodeId)) return null
        return TrustedDevice(nodeId, stableId(nodeId), state.publicKey, keyFingerprint(state.publicKey))
    }

    private fun trustedByStableId(expectedStableId: String): TrustedDevice? {
        if (!RoadmapPrimitives.isSha256(expectedStableId)) return null
        val matches = membership.roster(groupId).filter {
            it.status == "ACTIVE" && stableId(it.memberId) == expectedStableId
        }
        val state = matches.singleOrNull() ?: return null
        if (!MeshDeviceIdentity.verifyPublicKeyBinding(state.publicKey, state.memberId)) return null
        return TrustedDevice(state.memberId, expectedStableId, state.publicKey, keyFingerprint(state.publicKey))
    }

    private fun stableId(nodeId: String): String = PrivateFileIdentityBinding.stableIdForNodeId(nodeId)
    private fun keyFingerprint(publicKey: String): String = PrivateFileIdentityBinding.keyFingerprintForPublicKey(publicKey)

    private fun encodeBytes(value: ByteArray): String = Base64.encodeToString(
        value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )

    private fun decodeBytes(value: String): ByteArray = Base64.decode(
        value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )

    companion object {
        private const val GRANT_SIGNATURE_DOMAIN = "meshnet.private-file.grant.v1"
        private const val APPROVAL_SIGNATURE_DOMAIN = "meshnet.private-file.approval.v1"
        private const val REVOCATION_SIGNATURE_DOMAIN = "meshnet-file-revocation-v1"
        private const val DEFAULT_GRANT_LIFETIME_MS = 7L * 24L * 60L * 60L * 1000L
        private const val MAX_WIRE_BYTES = 16 * 1024
    }
}
