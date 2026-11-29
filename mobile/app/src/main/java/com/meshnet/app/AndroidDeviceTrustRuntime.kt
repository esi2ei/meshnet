package com.meshnet.app

import android.util.Base64
import com.meshnet.app.roadmap.AtomicBlobPersistence
import com.meshnet.app.roadmap.DeviceApproval
import com.meshnet.app.roadmap.DeviceApprovalStore
import com.meshnet.app.roadmap.DeviceOnboarding
import com.meshnet.app.roadmap.EnrollmentRequest
import com.meshnet.app.roadmap.FileDeviceTrustPersistence
import com.meshnet.app.roadmap.FingerprintVerification
import com.meshnet.app.roadmap.OwnerApprovalVerifier
import com.meshnet.app.roadmap.RoadmapPrimitives

/**
 * Owner-device local cache for control-plane-approved group devices.
 *
 * The control plane remains authoritative for membership. This cache stores a second,
 * owner-signature-verified approval state under the group's encrypted SQLite/Keystore blob namespace;
 * it is not a cross-peer registry and does not establish human/account identity.
 */
internal class AndroidDeviceTrustRuntime(
    private val groupId: String,
    private val ownerIdentity: MeshDeviceIdentity,
    blobs: AtomicBlobPersistence
) {
    // Device-global revocation is intentionally not wired here. Group removal clears only
    // this local approval cache; the distributed DeviceRevocation outbox remains a separate gate.
    private val persistence = FileDeviceTrustPersistence(blobs, revocationSigner = null)
    private val approvals = DeviceApprovalStore(persistence)

    init {
        require(RoadmapPrimitives.isSha256(groupId))
    }

    /**
     * Called only after the signed control plane has confirmed that this device is the
     * active group owner and has committed the target device as an ACTIVE group member.
     */
    fun recordOwnerApprovedMember(
        deviceId: String,
        encodedPublicKey: String,
        ownerAuthorityConfirmed: Boolean,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!ownerAuthorityConfirmed || now <= 0L ||
            !MeshDeviceIdentity.verifyPublicKeyBinding(encodedPublicKey, deviceId)) return false
        val publicKey = runCatching {
            val decoded = Base64.decode(encodedPublicKey, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val canonical = Base64.encodeToString(decoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            decoded.takeIf { it.isNotEmpty() && canonical == encodedPublicKey }
        }.getOrNull() ?: return false
        val fingerprint = FingerprintVerification.fingerprint(publicKey) ?: return false
        // Always require a fresh signature from the current owner identity, even when the
        // same device/key is already cached. This prevents silently carrying approval across
        // a group-owner identity change.
        val request = EnrollmentRequest(
            deviceId = deviceId,
            publicKey = publicKey,
            challenge = RoadmapPrimitives.randomBytes(32),
            requestedAt = now
        )
        val signature = ownerIdentity.signDetachedBytes(OWNER_APPROVAL_DOMAIN, canonicalApproval(request))
        val verifier = OwnerApprovalVerifier { candidate, suppliedSignature ->
            MeshDeviceIdentity.verifyDetachedBytes(
                ownerIdentity.publicKey,
                ownerIdentity.nodeId,
                OWNER_APPROVAL_DOMAIN,
                canonicalApproval(candidate),
                suppliedSignature
            )
        }
        return DeviceOnboarding(approvals, verifier).approve(request, signature, now) &&
            isApprovedMember(deviceId, encodedPublicKey)
    }

    /** Removes the local approval cache only after owner-authorized group membership removal. */
    fun forgetAfterControlPlaneRemoval(deviceId: String, ownerAuthorityConfirmed: Boolean): Boolean =
        ownerAuthorityConfirmed && approvals.forgetAfterGroupRemoval(deviceId)

    fun approval(deviceId: String): DeviceApproval? = approvals.get(deviceId)

    fun isApprovedMember(deviceId: String, encodedPublicKey: String): Boolean {
        if (!MeshDeviceIdentity.verifyPublicKeyBinding(encodedPublicKey, deviceId)) return false
        val publicKey = runCatching {
            Base64.decode(encodedPublicKey, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return false
        val fingerprint = FingerprintVerification.fingerprint(publicKey) ?: return false
        val record = approvals.get(deviceId) ?: return false
        return record.state == com.meshnet.app.roadmap.DeviceTrustState.APPROVED &&
            record.keyFingerprint == fingerprint
    }

    private fun canonicalApproval(request: EnrollmentRequest): ByteArray {
        val fingerprint = FingerprintVerification.fingerprint(request.publicKey)
            ?: throw IllegalArgumentException("Invalid device public key")
        val challenge = Base64.encodeToString(
            request.challenge, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return listOf(
            OWNER_APPROVAL_DOMAIN, groupId, request.deviceId, fingerprint, challenge, request.requestedAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
    }

    companion object {
        const val OWNER_APPROVAL_DOMAIN = "meshnet.device.group-owner-approval.v1"
    }
}
