package com.meshnet.app.roadmap

/**
 * Typed, read-only projections over the authenticated group policy journal.
 *
 * The journal remains the only source of truth. This class never mutates membership,
 * manager roles, wallet balances or dispute outcomes. Inputs must already have been
 * checked against the locally observed ACTIVE roster by the caller; signatures and
 * current device keys are checked again here to keep the projection boundary closed.
 */
data class ProjectedReport(
    val reportId: String,
    val reporterId: String,
    val subjectId: String,
    val evidenceDigest: String,
    val appealCount: Int,
    val privateEvidence: Boolean
)

data class ProjectedEndorsement(
    val subjectId: String,
    val endorserId: String,
    val evidenceDigest: String,
    val createdAt: Long
)

data class ProjectedReputationSignal(
    val subjectId: String,
    val sourceId: String,
    val weight: Int,
    val evidenceDigest: String,
    val evidenceVerified: Boolean,
    val createdAt: Long
)

data class ProjectedReputationScore(
    val subjectId: String,
    val score: Int,
    val independentlyVerifiedSignalCount: Int
)

data class ProjectedArbitrationTally(
    val caseId: String,
    val yes: Int,
    val no: Int,
    val abstain: Int,
    val voters: Int,
    /** Always null until an owner-authorized arbitrator roster and replicated round protocol exist. */
    val bindingDecision: Boolean? = null
)

data class GroupPolicyFeatureSnapshot(
    val verifiedJournalEntries: Int,
    val activeMemberCount: Int,
    val rosterComplete: Boolean,
    val locallyTenureEligibleCount: Int,
    val reports: List<ProjectedReport>,
    val endorsements: List<ProjectedEndorsement>,
    val reputationSignals: List<ProjectedReputationSignal>,
    val reputationScores: List<ProjectedReputationScore>,
    val arbitrationTallies: List<ProjectedArbitrationTally>,
    val bindingGovernanceEnabled: Boolean = false,
    val ownerDeviceRegistryEnabled: Boolean = false,
    val moderatorAuthorityEnabled: Boolean = false,
    val arbitrationAuthorityEnabled: Boolean = false
)

/**
 * Projects signed journal entries into the existing governance, reputation, reporting and
 * arbitration policy modules. Evidence is not considered independently verified by the
 * sender's signature alone; an explicit evidence verifier must approve its digest.
 */
class GroupPolicyFeatureProjection(
    private val evidenceVerifier: (sourceId: String, evidenceDigest: String, subjectId: String) -> Boolean =
        { _, _, _ -> false }
) {
    fun build(
        groupId: String,
        entries: List<SignedGroupPolicyCommand>,
        activePublicKeys: Map<String, String>,
        joinedAtByMember: Map<String, Long> = emptyMap(),
        rosterComplete: Boolean,
        now: Long = System.currentTimeMillis(),
        minimumTenureMs: Long = DEFAULT_MINIMUM_TENURE_MS,
        maxSignalAgeMs: Long = DEFAULT_SIGNAL_AGE_MS
    ): GroupPolicyFeatureSnapshot? {
        if (!RoadmapPrimitives.isSha256(groupId) || now <= 0L || minimumTenureMs < 0L || maxSignalAgeMs <= 0L) return null
        if (activePublicKeys.any { (id, key) -> !RoadmapPrimitives.isIdentifier(id, 64) || key.isBlank() }) return null

        val trusted = entries.asSequence()
            .filter { command ->
                command.groupId == groupId &&
                    activePublicKeys[command.actorId] == command.actorPublicKey &&
                    runCatching { command.verify(command.actorId, groupId, now) }.getOrDefault(false)
            }
            .distinctBy { it.commandId }
            .sortedWith(compareBy<SignedGroupPolicyCommand> { it.createdAt }.thenBy { it.commandId })
            .toList()

        val reportsById = linkedMapOf<String, AbuseReport>()
        trusted.filter { it.kind == GroupPolicyCommandKind.REPORT }.forEach { command ->
            val digest = evidenceDigest(command.payload) ?: return@forEach
            if (!RoadmapPrimitives.isIdentifier(command.targetId, 64) || command.targetId == command.actorId) return@forEach
            val report = AbuseReport(
                reportId = command.commandId,
                reporterId = command.actorId,
                subjectId = command.targetId,
                evidenceDigest = digest,
                state = ReportState.OPEN,
                privateEvidence = true // only the digest is replicated; evidence access remains deny-by-default
            )
            if (command.commandId !in reportsById) reportsById[command.commandId] = report
        }

        val appealCounts = trusted.asSequence()
            .filter { it.kind == GroupPolicyCommandKind.APPEAL &&
                (it.payload == SignedGroupPolicyCommand.APPEAL_FILED || evidenceDigest(it.payload) != null) }
            .groupingBy { it.targetId }
            .eachCount()

        val reports = reportsById.values.mapNotNull { report ->
            // Exercise the state-machine guard without persisting its next state. Since the
            // moderation authority is not configured, OPEN remains advisory and unchanged.
            if (ReportsAppealsAndEvidence.transition(report, ReportState.UNDER_REVIEW) == null) return@mapNotNull null
            ProjectedReport(
                reportId = report.reportId,
                reporterId = report.reporterId,
                subjectId = report.subjectId,
                evidenceDigest = report.evidenceDigest,
                appealCount = appealCounts[report.reportId] ?: 0,
                privateEvidence = report.privateEvidence
            )
        }

        val endorsements = trusted.asSequence()
            .filter { it.kind == GroupPolicyCommandKind.ENDORSEMENT }
            .mapNotNull { command ->
                val digest = signalEvidenceDigest(command.payload) ?: return@mapNotNull null
                val record = EndorsementRecord(
                    subjectId = command.targetId,
                    endorserId = command.actorId,
                    evidenceDigest = digest,
                    createdAt = command.createdAt,
                    signatureVerified = true
                )
                if (!EndorsementRecordPolicy.valid(record, now)) null
                else ProjectedEndorsement(record.subjectId, record.endorserId, record.evidenceDigest, record.createdAt)
            }
            .distinctBy { Triple(it.subjectId, it.endorserId, it.evidenceDigest) }
            .toList()

        val reputationSignals = trusted.asSequence()
            .filter { it.kind == GroupPolicyCommandKind.REPUTATION_SIGNAL }
            .mapNotNull { command ->
                if (!RoadmapPrimitives.isIdentifier(command.targetId, 64)) return@mapNotNull null
                val parsed = parseReputationSignal(command.payload) ?: return@mapNotNull null
                val verified = runCatching {
                    evidenceVerifier(command.actorId, parsed.second, command.targetId)
                }.getOrDefault(false)
                ProjectedReputationSignal(
                    subjectId = command.targetId,
                    sourceId = command.actorId,
                    weight = parsed.first,
                    evidenceDigest = parsed.second,
                    evidenceVerified = verified,
                    createdAt = command.createdAt
                )
            }
            .distinctBy { Triple(it.sourceId, it.subjectId, it.evidenceDigest) }
            .toList()

        // Reputation is per subject. Combining signals across members into one group-wide
        // number would mix unrelated identities and is intentionally avoided.
        val reputationScores = reputationSignals.groupBy { it.subjectId }
            .map { (subjectId, subjectSignals) ->
                val scoringInputs = subjectSignals.map {
                    ReputationSignal(
                        sourceId = it.sourceId,
                        evidenceId = it.evidenceDigest,
                        weight = it.weight,
                        verified = it.evidenceVerified,
                        createdAt = it.createdAt
                    )
                }
                val result = AbuseResistantScoring.scoreDetailed(scoringInputs, now, maxSignalAgeMs)
                ProjectedReputationScore(
                    subjectId = subjectId,
                    score = result.score,
                    independentlyVerifiedSignalCount = result.acceptedSignals
                )
            }
            .sortedBy { it.subjectId }

        val arbitrationTallies = trusted.asSequence()
            .filter { it.kind == GroupPolicyCommandKind.ARBITRATION_VOTE && it.payload in VALID_VOTES }
            .groupBy { it.targetId }
            .mapNotNull { (caseId, caseCommands) ->
                if (!RoadmapPrimitives.isIdentifier(caseId, 64)) return@mapNotNull null
                val latestByActor = caseCommands.groupBy { it.actorId }.values.mapNotNull { actorCommands ->
                    actorCommands.maxWithOrNull(compareBy<SignedGroupPolicyCommand> { it.createdAt }.thenBy { it.commandId })
                }
                ProjectedArbitrationTally(
                    caseId = caseId,
                    yes = latestByActor.count { it.payload == "YES" },
                    no = latestByActor.count { it.payload == "NO" },
                    abstain = latestByActor.count { it.payload == "ABSTAIN" },
                    voters = latestByActor.size,
                    bindingDecision = null
                )
            }
            .sortedBy { it.caseId }

        val tenureEligible = activePublicKeys.keys.count { memberId ->
            val joinedAt = joinedAtByMember[memberId] ?: return@count false
            val member = GovernanceMember(
                memberId = memberId,
                verified = true, // key-bound ACTIVE in this local replica; not owner-authoritative
                joinedAt = joinedAt,
                suspended = false,
                quotaWeight = 1
            )
            EligibilityAndQuotaPolicy.eligible(member, now, minimumTenureMs)
        }

        return GroupPolicyFeatureSnapshot(
            verifiedJournalEntries = trusted.size,
            activeMemberCount = activePublicKeys.size,
            rosterComplete = rosterComplete,
            locallyTenureEligibleCount = tenureEligible,
            reports = reports,
            endorsements = endorsements,
            reputationSignals = reputationSignals,
            reputationScores = reputationScores,
            arbitrationTallies = arbitrationTallies
        )
    }

    private fun evidenceDigest(payload: String): String? {
        val match = Regex("^evidence-sha256:([a-f0-9]{64})(?:\\|[A-Za-z0-9 ._-]{1,512})?$")
            .matchEntire(payload) ?: return null
        return match.groupValues[1]
    }

    private fun signalEvidenceDigest(payload: String): String? {
        val match = Regex("^signal:evidence-sha256:([a-f0-9]{64})$").matchEntire(payload) ?: return null
        return match.groupValues[1]
    }

    private fun parseReputationSignal(payload: String): Pair<Int, String>? {
        val match = Regex("^signal:([+-]?[0-5]):evidence-sha256:([a-f0-9]{64})$").matchEntire(payload)
            ?: return null
        val weight = match.groupValues[1].toIntOrNull() ?: return null
        if (weight !in -5..5) return null
        return weight to match.groupValues[2]
    }

    companion object {
        const val DEFAULT_MINIMUM_TENURE_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_SIGNAL_AGE_MS = 90L * 24L * 60L * 60L * 1000L
        private val VALID_VOTES = setOf("YES", "NO", "ABSTAIN")
    }
}
