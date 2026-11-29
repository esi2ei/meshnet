package com.meshnet.app.roadmap

import com.meshnet.app.MeshDeviceIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.UUID

/**
 * Signed, bounded, append-only group-policy signal. It is an auditable proposal/vote/report
 * transport record, not an owner-authoritative membership mutation or a final consensus result.
 */
enum class GroupPolicyCommandKind {
    PROPOSAL, VOTE, REPORT, APPEAL, ARBITRATION_VOTE, ENDORSEMENT, REPUTATION_SIGNAL
}

data class SignedGroupPolicyCommand(
    val groupId: String,
    val commandId: String,
    val actorId: String,
    val actorPublicKey: String,
    val kind: GroupPolicyCommandKind,
    val targetId: String,
    val payload: String,
    val createdAt: Long,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            RoadmapPrimitives.writeLengthPrefixed(d, DOMAIN.toByteArray(Charsets.UTF_8), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, groupId.toByteArray(Charsets.UTF_8), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, commandId.toByteArray(Charsets.UTF_8), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, actorId.toByteArray(Charsets.UTF_8), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, actorPublicKey.toByteArray(Charsets.UTF_8), 160)
            RoadmapPrimitives.writeLengthPrefixed(d, kind.name.toByteArray(Charsets.UTF_8), 32)
            RoadmapPrimitives.writeLengthPrefixed(d, targetId.toByteArray(Charsets.UTF_8), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, payload.toByteArray(Charsets.UTF_8), MAX_PAYLOAD_BYTES)
            d.writeLong(createdAt)
        }
        return out.toByteArray()
    }

    fun verifySignature(outerOrigin: String, expectedGroupId: String): Boolean = runCatching {
        groupId == expectedGroupId && RoadmapPrimitives.isSha256(groupId) &&
            commandId.matches(Regex("[a-f0-9]{32}")) && actorId == outerOrigin &&
            RoadmapPrimitives.isIdentifier(actorId, 64) &&
            actorPublicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) &&
            kind in GroupPolicyCommandKind.entries &&
            (targetId.isEmpty() || targetId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) &&
            payload.toByteArray(Charsets.UTF_8).size in 1..MAX_PAYLOAD_BYTES &&
            payloadAllowed() && payload.none { it.code < 0x20 && it != '\n' && it != '\t' } && signature.size in 8..128 &&
            MeshDeviceIdentity.verifyDetachedBytes(actorPublicKey, actorId, DOMAIN, canonicalPayload(), signature)
    }.getOrDefault(false)

    fun verify(outerOrigin: String, expectedGroupId: String, now: Long = System.currentTimeMillis()): Boolean =
        createdAt in (now - MAX_AGE_MS)..(now + CLOCK_SKEW_MS) && verifySignature(outerOrigin, expectedGroupId)

    private fun payloadAllowed(): Boolean = when (kind) {
        GroupPolicyCommandKind.VOTE, GroupPolicyCommandKind.ARBITRATION_VOTE ->
            targetId.isNotEmpty() && payload in setOf("YES", "NO", "ABSTAIN")
        GroupPolicyCommandKind.REPORT ->
            targetId.isNotEmpty() && isEvidenceReference(payload)
        GroupPolicyCommandKind.APPEAL ->
            targetId.isNotEmpty() && (payload == APPEAL_FILED || isEvidenceReference(payload))
        GroupPolicyCommandKind.ENDORSEMENT, GroupPolicyCommandKind.REPUTATION_SIGNAL ->
            targetId.isNotEmpty() && payload.startsWith("signal:") && payload.length <= 512
        GroupPolicyCommandKind.PROPOSAL -> true
    }

    fun encode(): ByteArray {
        require(RoadmapPrimitives.isSha256(groupId))
        require(commandId.matches(Regex("[a-f0-9]{32}")))
        require(RoadmapPrimitives.isIdentifier(actorId, 64))
        require(actorPublicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")))
        require(targetId.isEmpty() || targetId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_PAYLOAD_BYTES && payloadAllowed())
        require(signature.size in 8..128 && createdAt > 0L)
        val canonical = canonicalPayload()
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { d ->
            d.writeInt(MAGIC)
            d.writeShort(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, canonical, MAX_CANONICAL_BYTES)
            RoadmapPrimitives.writeLengthPrefixed(d, signature, 128)
        }
        return output.toByteArray().also { require(it.size <= MAX_ENCODED_BYTES) }
    }

    fun transportChunks(): List<String>? =
        V7TransferChunker.encode(V7TransferKind.POLICY, encode())

    companion object {
        const val DOMAIN = "meshnet.group.policy.command.v1"
        const val APPEAL_FILED = "appeal filed"

        private fun isEvidenceReference(payload: String): Boolean =
            Regex("^evidence-sha256:[a-f0-9]{64}(\\|[A-Za-z0-9 ._-]{1,512})?$").matches(payload)
        const val MAX_PAYLOAD_BYTES = 2048
        private const val MAGIC = 0x4D4E4750
        private const val VERSION = 1
        private const val MAX_CANONICAL_BYTES = 4096
        private const val MAX_ENCODED_BYTES = 8192
        private const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L
        private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
        private const val MAX_TRANSPORT_PART_CHARS = 72
        private const val MAX_TRANSPORT_PARTS = 256

        internal fun create(
            identity: MeshDeviceIdentity,
            groupId: String,
            kind: GroupPolicyCommandKind,
            targetId: String,
            payload: String,
            createdAt: Long = System.currentTimeMillis()
        ): SignedGroupPolicyCommand {
            require(RoadmapPrimitives.isSha256(groupId))
            require(targetId.isEmpty() || targetId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_PAYLOAD_BYTES)
            if (kind == GroupPolicyCommandKind.VOTE || kind == GroupPolicyCommandKind.ARBITRATION_VOTE)
                require(targetId.isNotEmpty() && payload in setOf("YES", "NO", "ABSTAIN"))
            if (kind == GroupPolicyCommandKind.REPORT)
                require(targetId.isNotEmpty() && isEvidenceReference(payload))
            if (kind == GroupPolicyCommandKind.APPEAL)
                require(targetId.isNotEmpty() && (payload == APPEAL_FILED || isEvidenceReference(payload)))
            if (kind == GroupPolicyCommandKind.ENDORSEMENT || kind == GroupPolicyCommandKind.REPUTATION_SIGNAL)
                require(targetId.isNotEmpty() && payload.startsWith("signal:") && payload.length <= 512)
            val unsigned = SignedGroupPolicyCommand(
                groupId, UUID.randomUUID().toString().replace("-", ""), identity.nodeId,
                identity.publicKey, kind, targetId, payload, createdAt, byteArrayOf(1)
            )
            return unsigned.copy(signature = identity.signDetachedBytes(DOMAIN, unsigned.canonicalPayload()))
        }

        fun decode(encoded: ByteArray): SignedGroupPolicyCommand? = runCatching {
            require(encoded.size in 1..MAX_ENCODED_BYTES)
            val outer = DataInputStream(ByteArrayInputStream(encoded))
            require(outer.readInt() == MAGIC && outer.readUnsignedShort() == VERSION)
            val canonical = readBytes(outer, MAX_CANONICAL_BYTES)
            val signature = readBytes(outer, 128)
            require(outer.available() == 0 && signature.size in 8..128)
            val input = DataInputStream(ByteArrayInputStream(canonical))
            require(readText(input, 64) == DOMAIN)
            val groupId = readText(input, 64)
            val commandId = readText(input, 64)
            val actorId = readText(input, 64)
            val actorKey = readText(input, 160)
            val kind = GroupPolicyCommandKind.valueOf(readText(input, 32))
            val target = readText(input, 64, allowEmpty = true)
            val payload = readText(input, MAX_PAYLOAD_BYTES)
            val createdAt = input.readLong()
            require(input.available() == 0)
            SignedGroupPolicyCommand(groupId, commandId, actorId, actorKey, kind, target, payload, createdAt, signature)
                .also { require(it.canonicalPayload().contentEquals(canonical)) }
        }.getOrNull()

        private fun readText(input: DataInputStream, max: Int, allowEmpty: Boolean = false): String =
            readBytes(input, max, allowEmpty).toString(Charsets.UTF_8)

        private fun readBytes(input: DataInputStream, max: Int, allowEmpty: Boolean = false): ByteArray {
            val size = input.readInt()
            require(size in (if (allowEmpty) 0 else 1)..max && size <= input.available())
            return ByteArray(size).also(input::readFully)
        }
    }
}
