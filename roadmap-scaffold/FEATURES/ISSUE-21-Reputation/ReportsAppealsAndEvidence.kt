package com.meshnet.app.roadmap


enum class ReportState { OPEN, UNDER_REVIEW, UPHELD, DISMISSED, APPEALED, CLOSED }

data class AbuseReport(
    val reportId: String,
    val reporterId: String,
    val subjectId: String,
    val evidenceDigest: String,
    val state: ReportState,
    val privateEvidence: Boolean
)

data class SignedReportTransition(
    val reportId: String,
    val actorId: String,
    val expectedState: ReportState,
    val nextState: ReportState,
    val createdAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        DOMAIN, reportId, actorId, expectedState.name, nextState.name, createdAt.toString()
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    companion object {
        const val DOMAIN = "meshnet.report.transition.v1"

        internal fun create(
            identity: com.meshnet.app.MeshDeviceIdentity,
            reportId: String,
            expectedState: ReportState,
            nextState: ReportState,
            createdAt: Long
        ): SignedReportTransition {
            require(RoadmapPrimitives.isIdentifier(reportId, 96) && createdAt > 0L && expectedState != nextState &&
                RoadmapPrimitives.isIdentifier(identity.nodeId, 64))
            val unsigned = SignedReportTransition(reportId, identity.nodeId, expectedState, nextState, createdAt, byteArrayOf(1))
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }
    }
}

fun interface ReportTransitionVerifier {
    fun verify(actorId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

object ReportsAppealsAndEvidence {
    /** Evidence visibility is deny-by-default; moderators must come from a trusted local authority source. */
    fun canViewEvidence(viewerId: String, report: AbuseReport, moderators: Set<String>): Boolean {
        if (!RoadmapPrimitives.isIdentifier(viewerId, 64) ||
            !RoadmapPrimitives.isIdentifier(report.reporterId, 64) ||
            !RoadmapPrimitives.isIdentifier(report.subjectId, 64) ||
            !RoadmapPrimitives.isIdentifier(report.reportId, 96) ||
            !RoadmapPrimitives.isSha256(report.evidenceDigest)) return false
        if (!report.privateEvidence) return true
        return viewerId == report.reporterId || viewerId == report.subjectId ||
            (viewerId in moderators && moderators.all { RoadmapPrimitives.isIdentifier(it, 64) })
    }

    /** State-machine guard. Authorization must be checked with transitionAuthorized below. */
    fun transition(report: AbuseReport, next: ReportState): AbuseReport? {
        if (!validReport(report)) return null
        val allowed = when (report.state) {
            ReportState.OPEN -> setOf(ReportState.UNDER_REVIEW, ReportState.DISMISSED)
            ReportState.UNDER_REVIEW -> setOf(ReportState.UPHELD, ReportState.DISMISSED)
            ReportState.UPHELD, ReportState.DISMISSED -> setOf(ReportState.APPEALED)
            ReportState.APPEALED -> setOf(ReportState.CLOSED)
            ReportState.CLOSED -> emptySet()
        }
        return report.copy(state = next).takeIf { next in allowed }
    }

    /** Boolean-only compatibility entry point cannot establish a moderator/party signature. */
    @Deprecated("Use transitionWithProof and a cryptographic ReportTransitionVerifier")
    fun transitionAuthorized(
        report: AbuseReport,
        next: ReportState,
        actorId: String,
        verifiedModerators: Set<String>,
        signatureVerified: Boolean
    ): AbuseReport? = null

    /** Applies a state transition only after verifying the actor's signature and trusted role. */
    fun transitionWithProof(
        report: AbuseReport,
        authorization: SignedReportTransition,
        verifiedModerators: Set<String>,
        now: Long,
        verifier: ReportTransitionVerifier
    ): AbuseReport? {
        if (!validReport(report) || now <= 0L ||
            authorization.reportId != report.reportId ||
            !RoadmapPrimitives.isIdentifier(authorization.actorId, 64) ||
            authorization.expectedState != report.state || authorization.nextState == report.state ||
            authorization.createdAt <= 0L ||
            (authorization.createdAt > now && authorization.createdAt - now > CLOCK_SKEW_MS) ||
            (authorization.createdAt < now && now - authorization.createdAt > MAX_AUTH_AGE_MS) ||
            authorization.signature.size !in 8..128 ||
            verifiedModerators.any { !RoadmapPrimitives.isIdentifier(it, 64) }) return null
        val actorId = authorization.actorId
        val next = authorization.nextState
        val moderatorAction = when (report.state) {
            ReportState.OPEN -> next == ReportState.UNDER_REVIEW || next == ReportState.DISMISSED
            ReportState.UNDER_REVIEW -> next == ReportState.UPHELD || next == ReportState.DISMISSED
            ReportState.APPEALED -> next == ReportState.CLOSED
            else -> false
        }
        val partyAppeal = (report.state == ReportState.UPHELD || report.state == ReportState.DISMISSED) &&
            next == ReportState.APPEALED && actorId in setOf(report.reporterId, report.subjectId)
        if (moderatorAction && (actorId !in verifiedModerators || actorId == report.reporterId || actorId == report.subjectId)) return null
        if (!moderatorAction && !partyAppeal) return null
        val canonical = authorization.canonicalPayload()
        if (!runCatching { verifier.verify(actorId, canonical, authorization.signature) }.getOrDefault(false)) return null
        return transition(report, next)
    }

    private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
    private const val MAX_AUTH_AGE_MS = 24L * 60L * 60L * 1000L

    private fun validReport(report: AbuseReport): Boolean =
        RoadmapPrimitives.isIdentifier(report.reportId, 96) &&
            RoadmapPrimitives.isIdentifier(report.reporterId, 64) &&
            RoadmapPrimitives.isIdentifier(report.subjectId, 64) &&
            report.reporterId != report.subjectId && RoadmapPrimitives.isSha256(report.evidenceDigest)
}
