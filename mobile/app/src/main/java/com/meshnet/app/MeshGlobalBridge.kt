package com.meshnet.app

import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Canonical envelope for carrying already-authenticated local mesh frames and signed route
 * advertisements through the E2EE control-plane event stream. The event server only sees the
 * outer Olm/Megolm ciphertext; this codec is invoked after a peer has decrypted that envelope.
 */
internal object MeshGlobalBridgeCodec {
    const val ENVELOPE_KIND = "MESH_GLOBAL_BRIDGE_V1"
    const val FRAME = "FRAME"
    const val ROUTE = "ROUTE"
    const val MAX_PAYLOAD_BYTES = 16 * 1024
    const val MAX_ENVELOPE_BYTES = 32 * 1024
    private const val VERSION = 1
    private const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_FUTURE_SKEW_MS = 5L * 60L * 1000L

    data class Envelope(
        val payloadType: String,
        val groupId: String,
        val publisherDeviceId: String,
        val createdAt: Long,
        val payload: ByteArray
    )

    fun encodeFrame(groupId: String, publisherDeviceId: String, frameBytes: ByteArray, now: Long = System.currentTimeMillis()): ByteArray {
        val frame = MeshFrame.decode(frameBytes)
        require(frame.kind == MeshFrame.KIND_MESSAGE || frame.kind == MeshFrame.KIND_ACK) {
            "Only durable message and receipt frames may cross the global bridge"
        }
        return encode(groupId, publisherDeviceId, FRAME, frameBytes, now)
    }

    fun encodeRoute(groupId: String, publisherDeviceId: String, routePayload: String, now: Long = System.currentTimeMillis()): ByteArray {
        require(routePayload.startsWith(com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.PREFIX))
        val route = com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.decode(routePayload)
            ?: throw IllegalArgumentException("Global route bridge accepts only canonical signed route advertisements")
        require(route.origin == publisherDeviceId && route.expiresAt > now) {
            "Route advertisement origin and lease must match the bridge publisher and current time"
        }
        return encode(groupId, publisherDeviceId, ROUTE, routePayload.toByteArray(Charsets.UTF_8), now)
    }

    fun decode(
        bytes: ByteArray,
        expectedGroupId: String,
        expectedPublisherDeviceId: String,
        now: Long = System.currentTimeMillis()
    ): Envelope? = runCatching {
        require(bytes.isNotEmpty() && bytes.size <= MAX_ENVELOPE_BYTES)
        require(validGroupId(expectedGroupId) && validDeviceId(expectedPublisherDeviceId))
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.optInt("v") == VERSION && json.optString("kind") == ENVELOPE_KIND)
        val groupId = json.getString("groupId")
        val publisher = json.getString("publisherDeviceId")
        val type = json.getString("payloadType")
        val createdAt = json.getLong("createdAt")
        require(groupId == expectedGroupId && publisher == expectedPublisherDeviceId)
        require(type == FRAME || type == ROUTE)
        require(createdAt in (now - MAX_AGE_MS)..(now + MAX_FUTURE_SKEW_MS))
        val encoded = json.getString("payloadBase64Url")
        require(encoded.isNotEmpty() && encoded.length <= ((MAX_PAYLOAD_BYTES * 4 + 2) / 3))
        val payload = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(payload.isNotEmpty() && payload.size <= MAX_PAYLOAD_BYTES)
        require(Base64.encodeToString(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) == encoded)
        require(json.getString("sha256") == sha256Hex(payload))
        when (type) {
            FRAME -> {
                val frame = MeshFrame.decode(payload)
                require(frame.kind == MeshFrame.KIND_MESSAGE || frame.kind == MeshFrame.KIND_ACK)
            }
            ROUTE -> {
                val routePayload = payload.toString(Charsets.UTF_8)
                require(routePayload.toByteArray(Charsets.UTF_8).contentEquals(payload))
                val route = com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec.decode(routePayload)
                    ?: throw IllegalArgumentException("Malformed route advertisement")
                require(route.origin == publisher && route.expiresAt > now)
            }
        }
        Envelope(type, groupId, publisher, createdAt, payload)
    }.getOrNull()

    private fun encode(
        groupId: String,
        publisherDeviceId: String,
        payloadType: String,
        payload: ByteArray,
        now: Long
    ): ByteArray {
        require(validGroupId(groupId) && validDeviceId(publisherDeviceId))
        require(payloadType == FRAME || payloadType == ROUTE)
        require(payload.isNotEmpty() && payload.size <= MAX_PAYLOAD_BYTES && now > 0L)
        val encoded = Base64.encodeToString(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val result = JSONObject()
            .put("v", VERSION)
            .put("kind", ENVELOPE_KIND)
            .put("payloadType", payloadType)
            .put("groupId", groupId)
            .put("publisherDeviceId", publisherDeviceId)
            .put("createdAt", now)
            .put("payloadBase64Url", encoded)
            .put("sha256", sha256Hex(payload))
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(result.size <= MAX_ENVELOPE_BYTES)
        return result
    }

    private fun validGroupId(value: String): Boolean = value.matches(Regex("[a-f0-9]{64}"))
    private fun validDeviceId(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_-]{1,32}"))

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
