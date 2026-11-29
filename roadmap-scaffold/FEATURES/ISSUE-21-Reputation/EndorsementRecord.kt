package com.meshnet.app.roadmap


data class EndorsementRecord(
    val subjectId: String,
    val endorserId: String,
    val evidenceDigest: String,
    val createdAt: Long,
    val signatureVerified: Boolean
)

object EndorsementRecordPolicy {
    fun valid(record: EndorsementRecord, now: Long, maxAgeMs: Long = 365L * 24L * 60L * 60L * 1000L): Boolean =
        RoadmapPrimitives.isIdentifier(record.subjectId, 64) &&
            RoadmapPrimitives.isIdentifier(record.endorserId, 64) &&
            record.subjectId != record.endorserId &&
            RoadmapPrimitives.isSha256(record.evidenceDigest) &&
            now > 0L && maxAgeMs > 0L && record.createdAt in (now - maxAgeMs).coerceAtLeast(1L)..(now + CLOCK_SKEW_MS) &&
            record.signatureVerified

    private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
}
