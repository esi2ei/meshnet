package com.meshnet.app.roadmap


data class DisputeEvidence(
    val evidenceId: String,
    val digest: String,
    val visibleTo: Set<String>,
    val appealDeadline: Long,
    /** Case identity/parties come from a trusted dispute record; empty means no appeal authority is configured. */
    val caseId: String = "",
    val caseParties: Set<String> = emptySet()
)

data class EvidenceAccessGrant(
    val evidenceId: String,
    val viewerId: String,
    val expiresAt: Long,
    val caseId: String,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, evidenceId, viewerId, expiresAt.toString(), caseId
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.dispute.evidence-acl.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            evidenceId: String,
            expiresAt: Long,
            caseId: String
        ): EvidenceAccessGrant {
            require(RoadmapPrimitives.isIdentifier(evidenceId, 96) && RoadmapPrimitives.isIdentifier(caseId, 96) &&
                expiresAt > 0L && RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = EvidenceAccessGrant(evidenceId, identity.nodeId, expiresAt, caseId, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface EvidenceAccessVerifier {
    fun verify(grant: EvidenceAccessGrant, canonicalPayload: ByteArray): Boolean
}

object EvidencePrivacyAndAppeal {
    fun mayView(evidence: DisputeEvidence, peerId: String): Boolean =
        RoadmapPrimitives.isIdentifier(evidence.evidenceId, 96) && RoadmapPrimitives.isSha256(evidence.digest) &&
            RoadmapPrimitives.isIdentifier(peerId, 64) && evidence.visibleTo.all { RoadmapPrimitives.isIdentifier(it, 64) } &&
            peerId in evidence.visibleTo

    fun mayViewVerified(
        evidence: DisputeEvidence,
        grant: EvidenceAccessGrant,
        now: Long,
        verifier: EvidenceAccessVerifier
    ): Boolean {
        if (!RoadmapPrimitives.isIdentifier(evidence.evidenceId, 96) || !RoadmapPrimitives.isSha256(evidence.digest) ||
            evidence.visibleTo.any { !RoadmapPrimitives.isIdentifier(it, 64) } || grant.viewerId !in evidence.visibleTo ||
            grant.evidenceId != evidence.evidenceId || !RoadmapPrimitives.isIdentifier(grant.viewerId, 64) ||
            !RoadmapPrimitives.isIdentifier(grant.caseId, 96) || evidence.caseId != grant.caseId ||
            now <= 0L || grant.expiresAt <= now ||
            grant.expiresAt - now > MAX_GRANT_TTL_MS || grant.signature.size !in 8..128) return false
        return runCatching { verifier.verify(grant, grant.canonicalPayload()) }.getOrDefault(false)
    }

    @Deprecated("A boolean is not a party signature; use appealAllowedVerified")
    fun appealAllowed(evidence: DisputeEvidence, now: Long, signedByParty: Boolean): Boolean = false

    fun appealAllowedVerified(
        evidence: DisputeEvidence,
        partyId: String,
        caseId: String,
        now: Long,
        signature: ByteArray,
        verifyPartySignature: (partyId: String, canonicalPayload: ByteArray, signature: ByteArray) -> Boolean
    ): Boolean {
        if (!RoadmapPrimitives.isIdentifier(partyId, 64) || partyId !in evidence.caseParties ||
            evidence.caseParties.any { !RoadmapPrimitives.isIdentifier(it, 64) } ||
            !RoadmapPrimitives.isIdentifier(caseId, 96) || evidence.caseId != caseId ||
            now <= 0L || now > evidence.appealDeadline || signature.size !in 8..128 ||
            !RoadmapPrimitives.isIdentifier(evidence.evidenceId, 96) || !RoadmapPrimitives.isSha256(evidence.digest)) return false
        val canonical = listOf("meshnet.dispute.appeal.v1", caseId, evidence.evidenceId, evidence.digest, partyId, now.toString())
            .joinToString("|").toByteArray(Charsets.UTF_8)
        return runCatching { verifyPartySignature(partyId, canonical, signature) }.getOrDefault(false)
    }

    private const val MAX_GRANT_TTL_MS = 24L * 60L * 60L * 1000L
}
