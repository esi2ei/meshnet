package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Strict decoder for the signed receipt envelope transported over the v6 authenticated ephemeral channel. */
object SignedMemberReceiptCodec {
    private const val MAGIC = 0x4D4E5237
    private const val VERSION = 7
    private const val MAX_ENVELOPE_BYTES = 8192

    fun encode(receipt: SignedMemberReceipt): ByteArray {
        require(valid(receipt))
        val payload = receipt.canonicalPayload()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeShort(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, payload, 4096)
            RoadmapPrimitives.writeLengthPrefixed(d, receipt.signature, 128)
        }
        return out.toByteArray()
    }

    fun decode(encoded: ByteArray): SignedMemberReceipt? = runCatching {
        require(encoded.size in 1..MAX_ENVELOPE_BYTES)
        val input = DataInputStream(ByteArrayInputStream(encoded))
        require(input.readInt() == MAGIC && input.readUnsignedShort() == VERSION)
        val payload = readBytes(input, 4096)
        val signature = readBytes(input, 128)
        require(signature.size in 8..128 && input.available() == 0)
        val p = DataInputStream(ByteArrayInputStream(payload))
        require(readText(p, 64) == "meshnet-group-receipt-v7")
        val group = readText(p, 64)
        val message = readText(p, 64)
        val snapshot = readText(p, 64)
        val member = readText(p, 64)
        val key = readText(p, 512)
        val receiptId = readText(p, 96)
        val type = readText(p, 16)
        val createdAt = p.readLong()
        require(p.available() == 0)
        val receipt = SignedMemberReceipt(group, message, snapshot, member, key, receiptId, type, createdAt, signature)
        require(valid(receipt) && receipt.canonicalPayload().contentEquals(payload))
        receipt
    }.getOrNull()

    private fun valid(receipt: SignedMemberReceipt): Boolean {
        if (!RoadmapPrimitives.isSha256(receipt.groupId) || !RoadmapPrimitives.isIdentifier(receipt.messageId, 64) ||
            !RoadmapPrimitives.isSha256(receipt.snapshotDigest) || !RoadmapPrimitives.isIdentifier(receipt.memberId, 64) ||
            !receipt.memberPublicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) ||
            receipt.type !in setOf("ACCEPTED", "DELIVERED", "READ") || receipt.createdAt <= 0 ||
            receipt.signature.size !in 8..128) return false
        val expected = RoadmapPrimitives.sha256(
            "meshnet-receipt-id-v7|${receipt.groupId}|${receipt.messageId}|${receipt.memberId}|${receipt.type}|${receipt.snapshotDigest}".toByteArray()
        ).take(48)
        return receipt.receiptId == expected
    }

    private fun readText(input: DataInputStream, max: Int): String = readBytes(input, max).toString(Charsets.UTF_8)
    private fun readBytes(input: DataInputStream, max: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..max && size <= input.available())
        return ByteArray(size).also(input::readFully)
    }
}
