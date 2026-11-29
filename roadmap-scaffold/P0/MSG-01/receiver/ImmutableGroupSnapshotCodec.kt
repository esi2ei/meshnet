package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Canonical snapshot persistence codec. The digest is recomputed; it is never trusted from disk. */
object ImmutableGroupSnapshotCodec {
    private const val MAGIC = 0x4D4E5337
    private const val VERSION = 1
    private const val MAX_PAYLOAD = 128 * 1024

    fun encode(snapshot: ImmutableGroupSnapshot): ByteArray {
        val payload = snapshot.canonicalPayload()
        require(payload.size in 1..MAX_PAYLOAD)
        require(snapshot.signature.size in 8..128)
        require(RoadmapPrimitives.sha256(payload + snapshot.signature) == snapshot.digest)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeInt(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, payload, MAX_PAYLOAD)
            RoadmapPrimitives.writeLengthPrefixed(d, snapshot.signature, 128)
        }
        return out.toByteArray()
    }

    fun decode(encoded: ByteArray): ImmutableGroupSnapshot? = runCatching {
        require(encoded.size in 1..(MAX_PAYLOAD + 256))
        val input = DataInputStream(ByteArrayInputStream(encoded))
        require(input.readInt() == MAGIC && input.readInt() == VERSION)
        val payload = readBlob(input, MAX_PAYLOAD)
        val signature = readBlob(input, 128)
        require(signature.size in 8..128 && input.available() == 0)
        val p = DataInputStream(ByteArrayInputStream(payload))
        require(readText(p, 64) == "meshnet-group-snapshot-v7")
        val messageId = readText(p, 64)
        val groupId = readText(p, 64)
        val senderId = readText(p, 64)
        val senderKey = readText(p, 512)
        val generation = readText(p, 24).toLong()
        val createdAt = readText(p, 24).toLong()
        val count = p.readInt()
        require(count in 1..512)
        val recipients = List(count) {
            MembershipMember(readText(p, 64), readText(p, 512), p.readLong())
        }
        require(p.available() == 0)
        val digest = RoadmapPrimitives.sha256(payload + signature)
        val snapshot = ImmutableGroupSnapshot(
            messageId, groupId, senderId, senderKey, generation, createdAt, digest, recipients, signature
        )
        require(snapshot.canonicalPayload().contentEquals(payload))
        require(RoadmapPrimitives.isIdentifier(messageId, 64) && RoadmapPrimitives.isSha256(groupId))
        require(RoadmapPrimitives.isIdentifier(senderId, 64) && recipients.map { it.memberId }.distinct().size == recipients.size)
        snapshot
    }.getOrNull()

    private fun readText(input: DataInputStream, max: Int): String =
        readBlob(input, max).toString(Charsets.UTF_8)

    private fun readBlob(input: DataInputStream, max: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..max && size <= input.available())
        return ByteArray(size).also(input::readFully)
    }
}
