package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Isolated v7 group-message prototype. The outer encoding is strict binary. The origin signature
 * covers immutable message identity and plaintext hash, while AES-GCM authenticates nonce and
 * current relay route. Ciphertext is intentionally absent from AAD (it is not available before
 * encryption) and absent from the origin transcript (relays re-encrypt when route AAD changes).
 * Do not enable transport until cross-language vectors and protocol review are approved.
 */
data class ProtocolV7Frame(
    val messageId: String,
    val groupId: String,
    val origin: String,
    val deviceKey: String,
    val snapshotDigest: String,
    val payloadHash: String,
    val createdAt: Long,
    val expiresAt: Long,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
    val ttl: Int,
    val hops: List<String>,
    val signature: ByteArray,
    val destination: String? = null
) {
    fun validate(nowMillis: Long = System.currentTimeMillis()): Boolean =
        RoadmapPrimitives.isIdentifier(messageId, 64) &&
            RoadmapPrimitives.isSha256(groupId) &&
            RoadmapPrimitives.isIdentifier(origin, 64) &&
            deviceKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) &&
            RoadmapPrimitives.isSha256(snapshotDigest) &&
            RoadmapPrimitives.isSha256(payloadHash) &&
            createdAt in (nowMillis - MAX_AGE_MS)..(nowMillis + MAX_CLOCK_SKEW_MS) &&
            expiresAt > nowMillis && expiresAt > createdAt && expiresAt - createdAt <= MAX_AGE_MS &&
            destination == null && nonce.size == NONCE_BYTES && ciphertext.size in 17..MAX_CIPHERTEXT_BYTES &&
            ttl in 1..MAX_HOPS && hops.isNotEmpty() && hops.size <= MAX_HOPS &&
            hops.first() == origin && hops.all { RoadmapPrimitives.isIdentifier(it, 64) } &&
            hops.distinct().size == hops.size && ttl + hops.size == MAX_HOPS + 1 &&
            signature.size in 8..MAX_SIGNATURE_BYTES

    /** Immutable origin transcript; survives relay re-encryption without changing message identity. */
    fun signatureTranscript(): ByteArray = canonical("meshnet-group-frame-v7", includeNonce = false, includeRoute = false)

    /** AES-GCM AAD: immutable metadata + fresh nonce + current route; ciphertext is never included. */
    fun associatedData(): ByteArray = canonical("meshnet-group-aad-v7", includeNonce = true, includeRoute = true)

    private fun canonical(domain: String, includeNonce: Boolean, includeRoute: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(domain), 64)
            d.writeShort(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(KIND), 32)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(messageId), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(groupId), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(origin), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(deviceKey), 160)
            d.writeLong(createdAt)
            d.writeLong(expiresAt)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(snapshotDigest), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(payloadHash), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(destination ?: ""), 64)
            if (includeNonce) RoadmapPrimitives.writeLengthPrefixed(d, nonce, NONCE_BYTES)
            if (includeRoute) {
                d.writeInt(ttl)
                d.writeInt(hops.size)
                hops.forEach { RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(it), 64) }
            }
        }
        return out.toByteArray()
    }

    fun encode(nowMillis: Long = System.currentTimeMillis()): ByteArray {
        require(validate(nowMillis)) { "Invalid v7 frame" }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            RoadmapPrimitives.writeLengthPrefixed(d, signatureTranscript(), MAX_CANONICAL_BYTES)
            RoadmapPrimitives.writeLengthPrefixed(d, nonce, NONCE_BYTES)
            RoadmapPrimitives.writeLengthPrefixed(d, ciphertext, MAX_CIPHERTEXT_BYTES)
            d.writeInt(ttl)
            d.writeInt(hops.size)
            hops.forEach { RoadmapPrimitives.writeLengthPrefixed(d, RoadmapPrimitives.utf8(it), 64) }
            RoadmapPrimitives.writeLengthPrefixed(d, signature, MAX_SIGNATURE_BYTES)
        }
        return out.toByteArray().also { require(it.size <= MAX_FRAME_BYTES) { "v7 frame too large" } }
    }

    companion object {
        const val VERSION = 7
        const val KIND = "GROUP_MESSAGE"
        const val MAX_HOPS = 8
        const val NONCE_BYTES = 12
        const val MAX_CIPHERTEXT_BYTES = 48 * 1024 + 16
        const val MAX_SIGNATURE_BYTES = 128
        const val MAX_CANONICAL_BYTES = 64 * 1024
        const val MAX_FRAME_BYTES = 66 * 1024
        const val MAX_AGE_MS_FOR_REPLAY = 30L * 24 * 60 * 60 * 1000
        private const val MAGIC = 0x4D4E5637
        private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAX_CLOCK_SKEW_MS = 5L * 60 * 1000

        fun decode(bytes: ByteArray, nowMillis: Long = System.currentTimeMillis()): ProtocolV7Frame {
            require(bytes.size in 1..MAX_FRAME_BYTES) { "Invalid v7 frame size" }
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == MAGIC) { "Not a v7 frame" }
            val transcript = readBytes(input, MAX_CANONICAL_BYTES)
            val nonce = readBytes(input, NONCE_BYTES)
            val ciphertext = readBytes(input, MAX_CIPHERTEXT_BYTES)
            val routeTtl = input.readInt()
            val routeCount = input.readInt()
            require(routeCount in 1..MAX_HOPS) { "Invalid route count" }
            val route = List(routeCount) { readBytes(input, 64).toString(Charsets.UTF_8) }
            val signature = readBytes(input, MAX_SIGNATURE_BYTES)
            require(input.available() == 0) { "Trailing bytes in v7 frame" }
            val fields = DataInputStream(ByteArrayInputStream(transcript))
            require(readBytes(fields, 64).toString(Charsets.UTF_8) == "meshnet-group-frame-v7")
            require(fields.readUnsignedShort() == VERSION)
            require(readBytes(fields, 32).toString(Charsets.UTF_8) == KIND)
            val messageId = readBytes(fields, 64).toString(Charsets.UTF_8)
            val groupId = readBytes(fields, 64).toString(Charsets.UTF_8)
            val origin = readBytes(fields, 64).toString(Charsets.UTF_8)
            val deviceKey = readBytes(fields, 160).toString(Charsets.UTF_8)
            val created = fields.readLong()
            val expires = fields.readLong()
            val snapshot = readBytes(fields, 64).toString(Charsets.UTF_8)
            val hash = readBytes(fields, 64).toString(Charsets.UTF_8)
            val destinationValue = readBytes(fields, 64, allowEmpty = true).toString(Charsets.UTF_8).ifEmpty { null }
            require(fields.available() == 0) { "Invalid canonical transcript" }
            val frame = ProtocolV7Frame(
                messageId, groupId, origin, deviceKey, snapshot, hash, created, expires,
                nonce, ciphertext, routeTtl, route, signature, destinationValue
            )
            require(frame.validate(nowMillis)) { "Invalid v7 fields" }
            require(frame.signatureTranscript().contentEquals(transcript)) { "Non-canonical v7 transcript" }
            return frame
        }

        private fun readBytes(input: DataInputStream, max: Int, allowEmpty: Boolean = false): ByteArray {
            val size = input.readInt()
            require(size in (if (allowEmpty) 0 else 1)..max && size <= input.available()) { "Invalid length-prefixed field" }
            return ByteArray(size).also(input::readFully)
        }
    }
}
