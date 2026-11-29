package com.meshnet.app.roadmap

import com.meshnet.app.MeshDeviceIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64

/** Canonical signed route-advertisement wire codec for the authenticated v6 ephemeral carrier. */
object AuthenticatedRouteAdvertisementCodec {
    const val DOMAIN = "meshnet-route-advertisement.v1"
    const val PREFIX = "~RTE1|"
    const val MAX_ENCODED_BYTES = 8192
    private const val VERSION = 1
    private const val MAX_LEASE_MS = 5 * 60 * 1000L

    fun canonical(route: RouteAdvertisement): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            writeField(out, route.origin, 32)
            writeField(out, route.destination, 32)
            out.writeInt(route.path.size)
            route.path.forEach { writeField(out, it, 32) }
            out.writeLong(route.sequence)
            out.writeLong(route.expiresAt)
            writeField(out, route.identityFingerprint, 64)
            out.writeInt(route.metric)
        }
        bytes.toByteArray()
    }

    internal fun create(
        identity: MeshDeviceIdentity,
        destination: String,
        path: List<String>,
        sequence: Long,
        now: Long = System.currentTimeMillis(),
        metric: Int = path.size - 1
    ): RouteAdvertisement? {
        if (!RoadmapPrimitives.isIdentifier(destination, 32) || sequence <= 0L || now <= 0L) return null
        if (path.size !in 2..8 || path.firstOrNull() != identity.nodeId || path.lastOrNull() != destination) return null
        if (path.distinct().size != path.size || path.any { !RoadmapPrimitives.isIdentifier(it, 32) }) return null
        if (metric !in 1..100_000) return null
        val publicKey = decodeCanonical(identity.publicKey) ?: return null
        val fingerprint = RoadmapPrimitives.sha256(publicKey)
        val unsigned = RouteAdvertisement(
            identity.nodeId, destination, path.toList(), sequence,
            now + MAX_LEASE_MS, fingerprint, byteArrayOf(), metric
        )
        val signature = runCatching { identity.signDetachedBytes(DOMAIN, canonical(unsigned)) }.getOrNull() ?: return null
        return unsigned.copy(signature = signature)
    }

    fun verify(publicKey: String, route: RouteAdvertisement): Boolean {
        if (!RoadmapPrimitives.isIdentifier(route.origin, 32) ||
            !RoadmapPrimitives.isIdentifier(route.destination, 32) ||
            route.sequence <= 0L || route.metric !in 1..100_000 ||
            route.path.size !in 2..8 || route.path.firstOrNull() != route.origin ||
            route.path.lastOrNull() != route.destination || route.path.distinct().size != route.path.size ||
            route.path.any { !RoadmapPrimitives.isIdentifier(it, 32) } ||
            !RoadmapPrimitives.isSha256(route.identityFingerprint) || route.signature.size !in 64..80) return false
        val keyBytes = decodeCanonical(publicKey) ?: return false
        if (RoadmapPrimitives.sha256(keyBytes) != route.identityFingerprint) return false
        return MeshDeviceIdentity.verifyDetachedBytes(
            publicKey, route.origin, DOMAIN, canonical(route), route.signature
        )
    }

    fun encode(route: RouteAdvertisement): String {
        require(route.signature.isNotEmpty()) { "Unsigned route advertisements cannot be sent" }
        val body = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.write(canonical(route))
                writeField(out, Base64.getUrlEncoder().withoutPadding().encodeToString(route.signature), 128)
            }
            bytes.toByteArray()
        }
        val payload = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_ENCODED_BYTES) { "Route advertisement exceeds transport limit" }
        return payload
    }

    fun decode(payload: String): RouteAdvertisement? = runCatching {
        require(payload.startsWith(PREFIX))
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_ENCODED_BYTES)
        val encoded = payload.removePrefix(PREFIX)
        val bytes = Base64.getUrlDecoder().decode(encoded)
        require(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) == encoded)
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == VERSION)
            val origin = readField(input, 32)
            val destination = readField(input, 32)
            val count = input.readInt().also { require(it in 2..8) }
            val path = (0 until count).map { readField(input, 32) }
            val sequence = input.readLong()
            val expiresAt = input.readLong()
            val fingerprint = readField(input, 64)
            val metric = input.readInt()
            val signatureText = readField(input, 128)
            val signature = Base64.getUrlDecoder().decode(signatureText)
            require(Base64.getUrlEncoder().withoutPadding().encodeToString(signature) == signatureText)
            require(input.available() == 0)
            RouteAdvertisement(origin, destination, path, sequence, expiresAt, fingerprint, signature, metric)
        }
    }.getOrNull()

    private fun writeField(out: DataOutputStream, value: String, maxBytes: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= maxBytes)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readField(input: DataInputStream, maxBytes: Int): String {
        val size = input.readInt().also { require(it in 1..maxBytes) }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8).also { require(it.toByteArray(Charsets.UTF_8).contentEquals(bytes)) }
    }

    private fun decodeCanonical(value: String): ByteArray? = runCatching {
        val decoded = Base64.getUrlDecoder().decode(value)
        if (Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) == value) decoded else null
    }.getOrNull()
}
