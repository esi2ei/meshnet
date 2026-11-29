package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Frame + signed recipient snapshot travel together; the frame digest binds the exact snapshot. */
object GroupDeliveryPacketCodec {
    private const val MAGIC = 0x4D4E5037
    private const val VERSION = 1
    const val MAX_PACKET_BYTES = 220 * 1024

    fun encode(record: GroupOutboundRecord, nowMillis: Long = System.currentTimeMillis()): ByteArray {
        require(record.frame.validate(nowMillis))
        require(record.frame.messageId == record.snapshot.messageId &&
            record.frame.groupId == record.snapshot.groupId && record.frame.snapshotDigest == record.snapshot.digest &&
            record.frame.origin == record.snapshot.senderId && record.frame.deviceKey == record.snapshot.senderPublicKey)
        val frame = record.frame.encode(nowMillis)
        val snapshot = ImmutableGroupSnapshotCodec.encode(record.snapshot)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeShort(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, frame, ProtocolV7Frame.MAX_FRAME_BYTES)
            RoadmapPrimitives.writeLengthPrefixed(d, snapshot, 129 * 1024)
        }
        return out.toByteArray().also { require(it.size <= MAX_PACKET_BYTES) }
    }

    fun decode(
        encoded: ByteArray,
        frameVerifier: V7OriginVerifier,
        snapshotVerifier: GroupSnapshotSignatureVerifier,
        nowMillis: Long = System.currentTimeMillis()
    ): GroupOutboundRecord? = runCatching {
        require(encoded.size in 1..MAX_PACKET_BYTES)
        val input = DataInputStream(ByteArrayInputStream(encoded))
        require(input.readInt() == MAGIC && input.readUnsignedShort() == VERSION)
        val frameBytes = readBytes(input, ProtocolV7Frame.MAX_FRAME_BYTES)
        val snapshotBytes = readBytes(input, 129 * 1024)
        require(input.available() == 0)
        val frame = ProtocolV7Frame.decode(frameBytes, nowMillis)
        val snapshot = ImmutableGroupSnapshotCodec.decode(snapshotBytes) ?: error("Invalid group snapshot")
        require(frameVerifier.verify(frame) && snapshot.verify(snapshotVerifier, nowMillis))
        require(frame.messageId == snapshot.messageId && frame.groupId == snapshot.groupId &&
            frame.origin == snapshot.senderId && frame.deviceKey == snapshot.senderPublicKey &&
            frame.snapshotDigest == snapshot.digest)
        GroupOutboundRecord(frame, snapshot)
    }.getOrNull()

    private fun readBytes(input: DataInputStream, max: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..max && size <= input.available())
        return ByteArray(size).also(input::readFully)
    }
}
