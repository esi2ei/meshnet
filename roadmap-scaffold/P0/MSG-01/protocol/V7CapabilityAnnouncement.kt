package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

fun interface CapabilityAnnouncementSigner {
    fun sign(domain: String, canonicalPayload: ByteArray): ByteArray
}

fun interface CapabilityAnnouncementVerifier {
    fun verify(memberId: String, publicKey: String, domain: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

/**
 * Signed, short-lived capability statement carried over the authenticated v6 ephemeral channel.
 * It is not an authorization grant by itself; the service additionally requires local opt-in,
 * an ACTIVE key-bound membership roster and fresh matching leases for every snapshotted recipient.
 */
data class V7CapabilityAnnouncement(
    val groupId: String,
    val memberId: String,
    val publicKey: String,
    val versions: Set<Int>,
    val features: Set<String>,
    val issuedAt: Long,
    val expiresAt: Long,
    val nonce: String,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            RoadmapPrimitives.writeLengthPrefixed(d, DOMAIN.toByteArray(), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, groupId.toByteArray(), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, memberId.toByteArray(), 64)
            RoadmapPrimitives.writeLengthPrefixed(d, publicKey.toByteArray(), 160)
            d.writeInt(versions.size)
            versions.sorted().forEach(d::writeInt)
            d.writeInt(features.size)
            features.sorted().forEach { RoadmapPrimitives.writeLengthPrefixed(d, it.toByteArray(), 48) }
            d.writeLong(issuedAt)
            d.writeLong(expiresAt)
            RoadmapPrimitives.writeLengthPrefixed(d, nonce.toByteArray(), 64)
        }
        return out.toByteArray()
    }

    fun verify(verifier: CapabilityAnnouncementVerifier, now: Long = System.currentTimeMillis()): Boolean = runCatching {
        RoadmapPrimitives.isSha256(groupId) &&
            RoadmapPrimitives.isIdentifier(memberId, 64) &&
            publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")) &&
            versions.isNotEmpty() && versions.size <= 8 && versions.all { it in 6..32 } &&
            features.size <= 64 && features.all { it.matches(Regex("[a-z0-9._-]{1,48}")) } &&
            issuedAt in (now - CLOCK_SKEW_MS)..(now + CLOCK_SKEW_MS) &&
            expiresAt > now && expiresAt > issuedAt && expiresAt - issuedAt <= MAX_LEASE_MS &&
            RoadmapPrimitives.isIdentifier(nonce, 64) && signature.size in 8..128 &&
            verifier.verify(memberId, publicKey, DOMAIN, canonicalPayload(), signature)
    }.getOrDefault(false)

    fun encode(): ByteArray {
        require(groupId.matches(Regex("[a-f0-9]{64}")) && memberId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(publicKey.matches(Regex("[A-Za-z0-9_-]{80,160}")))
        require(versions.isNotEmpty() && versions.size <= 8 && versions.all { it in 6..32 })
        require(features.size <= 64 && features.all { it.matches(Regex("[a-z0-9._-]{1,48}")) })
        require(issuedAt > 0 && expiresAt > issuedAt && expiresAt - issuedAt <= MAX_LEASE_MS)
        require(nonce.matches(Regex("[A-Za-z0-9_-]{1,64}")) && signature.size in 8..128)
        val payload = canonicalPayload()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeShort(VERSION)
            RoadmapPrimitives.writeLengthPrefixed(d, payload, MAX_PAYLOAD_BYTES)
            RoadmapPrimitives.writeLengthPrefixed(d, signature, 128)
        }
        return out.toByteArray().also { require(it.size <= MAX_ENCODED_BYTES) }
    }

    companion object {
        const val DOMAIN = "meshnet-capability-announcement-v7"
        const val MAX_LEASE_MS = 10L * 60L * 1000L
        private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
        private const val MAGIC = 0x4D4E4337
        private const val VERSION = 1
        private const val MAX_PAYLOAD_BYTES = 4096
        private const val MAX_ENCODED_BYTES = 8192

        fun create(
            groupId: String,
            memberId: String,
            publicKey: String,
            versions: Set<Int>,
            features: Set<String>,
            signer: CapabilityAnnouncementSigner,
            now: Long = System.currentTimeMillis(),
            lifetimeMs: Long = MAX_LEASE_MS
        ): V7CapabilityAnnouncement? {
            if (lifetimeMs !in 1..MAX_LEASE_MS) return null
            val unsigned = V7CapabilityAnnouncement(
                groupId, memberId, publicKey, versions, features, now, now + lifetimeMs,
                UUID.randomUUID().toString().replace("-", ""), byteArrayOf(1)
            )
            val signature = runCatching { signer.sign(DOMAIN, unsigned.canonicalPayload()) }.getOrNull()
                ?.takeIf { it.size in 8..128 } ?: return null
            return unsigned.copy(signature = signature)
        }

        fun decode(encoded: ByteArray): V7CapabilityAnnouncement? = runCatching {
            require(encoded.size in 1..MAX_ENCODED_BYTES)
            val outer = DataInputStream(ByteArrayInputStream(encoded))
            require(outer.readInt() == MAGIC && outer.readUnsignedShort() == VERSION)
            val payload = readBytes(outer, MAX_PAYLOAD_BYTES)
            val signature = readBytes(outer, 128)
            require(signature.size in 8..128 && outer.available() == 0)
            val input = DataInputStream(ByteArrayInputStream(payload))
            require(readText(input, 64) == DOMAIN)
            val group = readText(input, 64)
            val member = readText(input, 64)
            val key = readText(input, 160)
            val versionCount = input.readInt().also { require(it in 1..8) }
            val versions = List(versionCount) { input.readInt() }.toSet().also { require(it.size == versionCount) }
            val featureCount = input.readInt().also { require(it in 0..64) }
            val features = List(featureCount) { readText(input, 48) }.toSet().also { require(it.size == featureCount) }
            val issuedAt = input.readLong()
            val expiresAt = input.readLong()
            val nonce = readText(input, 64)
            require(input.available() == 0)
            V7CapabilityAnnouncement(group, member, key, versions, features, issuedAt, expiresAt, nonce, signature)
                .also { require(it.canonicalPayload().contentEquals(payload)) }
        }.getOrNull()

        private fun readText(input: DataInputStream, max: Int): String = readBytes(input, max).toString(Charsets.UTF_8)
        private fun readBytes(input: DataInputStream, max: Int): ByteArray {
            val size = input.readInt()
            require(size in 1..max && size <= input.available())
            return ByteArray(size).also(input::readFully)
        }
    }
}
