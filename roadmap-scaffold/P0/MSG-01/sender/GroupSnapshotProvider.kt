package com.meshnet.app.roadmap

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

data class MembershipMember(val memberId: String, val publicKey: String, val joinedAt: Long)
data class MembershipProjection(
    val groupId: String, val generation: Long, val complete: Boolean, val conflicted: Boolean,
    val observedAt: Long, val members: List<MembershipMember>
)
fun interface GroupSnapshotSigner { fun sign(domain: String, canonicalPayload: ByteArray): ByteArray }
fun interface GroupSnapshotSignatureVerifier { fun verify(senderId: String, senderPublicKey: String, domain: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean }
data class ImmutableGroupSnapshot(
    val messageId: String, val groupId: String, val senderId: String, val senderPublicKey: String,
    val generation: Long, val createdAt: Long, val digest: String,
    val recipients: List<MembershipMember>, val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            listOf("meshnet-group-snapshot-v7", messageId, groupId, senderId, senderPublicKey, generation.toString(), createdAt.toString())
                .forEach { RoadmapPrimitives.writeLengthPrefixed(d, it.toByteArray(Charsets.UTF_8), 512) }
            d.writeInt(recipients.size)
            recipients.sortedBy { it.memberId }.forEach { member ->
                RoadmapPrimitives.writeLengthPrefixed(d, member.memberId.toByteArray(), 64)
                RoadmapPrimitives.writeLengthPrefixed(d, member.publicKey.toByteArray(), 512)
                d.writeLong(member.joinedAt)
            }
        }
        return out.toByteArray()
    }
    fun verify(verifier: GroupSnapshotSignatureVerifier, nowMillis: Long = System.currentTimeMillis()): Boolean = runCatching {
        RoadmapPrimitives.isIdentifier(messageId, 64) && RoadmapPrimitives.isSha256(groupId) &&
            RoadmapPrimitives.isIdentifier(senderId, 64) && senderPublicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) && generation > 0 &&
            createdAt in (nowMillis - 30L * 24 * 60 * 60 * 1000)..(nowMillis + 300_000L) &&
            RoadmapPrimitives.isSha256(digest) && signature.size in 8..128 && recipients.size in 1..512 &&
            recipients.all { RoadmapPrimitives.isIdentifier(it.memberId,64) && it.publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) && it.joinedAt > 0 } &&
            recipients.map { it.memberId }.distinct().size == recipients.size && senderId !in recipients.map { it.memberId } &&
            RoadmapPrimitives.sha256(canonicalPayload() + signature) == digest &&
            verifier.verify(senderId, senderPublicKey, "meshnet-group-snapshot-v7", canonicalPayload(), signature)
    }.getOrDefault(false)
}

class GroupSnapshotProvider(
    private val signer: GroupSnapshotSigner?,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxAgeMs: Long = 5 * 60_000L
) {
    fun create(messageId: String, senderId: String, projection: MembershipProjection): ImmutableGroupSnapshot? {
        val signer = signer ?: return null
        val t = now()
        if (!RoadmapPrimitives.isIdentifier(messageId, 64) || !RoadmapPrimitives.isIdentifier(senderId, 64) || !RoadmapPrimitives.isSha256(projection.groupId)) return null
        if (!projection.complete || projection.conflicted || projection.generation <= 0 || projection.members.size !in 2..513) return null
        if (projection.observedAt !in (t - maxAgeMs)..(t + 60_000L)) return null
        val sorted = projection.members.sortedBy { it.memberId }
        if (sorted.any { !RoadmapPrimitives.isIdentifier(it.memberId, 64) || !it.publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) || it.joinedAt <= 0 } || sorted.map { it.memberId }.distinct().size != sorted.size) return null
        val sender = sorted.singleOrNull { it.memberId == senderId } ?: return null
        val recipients = sorted.filterNot { it.memberId == senderId }
        if (recipients.isEmpty() || recipients.size > 512) return null
        val unsigned = ImmutableGroupSnapshot(messageId, projection.groupId, senderId, sender.publicKey, projection.generation, t, "0".repeat(64), recipients, byteArrayOf())
        val payload = unsigned.canonicalPayload()
        val signature = runCatching { signer.sign("meshnet-group-snapshot-v7", payload) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val digest = RoadmapPrimitives.sha256(payload + signature)
        return unsigned.copy(digest = digest, signature = signature)
    }
}
