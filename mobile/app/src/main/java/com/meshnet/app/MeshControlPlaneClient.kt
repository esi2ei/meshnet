package com.meshnet.app

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Signed control-plane REST client. All calls are blocking by design and must be invoked
 * from Dispatchers.IO / a worker thread. The Keystore identity signs requests; the private
 * key never leaves Android Keystore. Message bodies passed here must already be ciphertext.
 */
internal class MeshControlPlaneClient(
    baseUrl: String,
    private val identity: MeshDeviceIdentity,
    private val enrollmentToken: String? = null,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000,
) {
    private val base = baseUrl.trimEnd('/')

    init {
        val url = URL(base)
        require(url.protocol == "https" && !url.host.isNullOrBlank() && url.userInfo == null &&
            (url.path.isNullOrEmpty() || url.path == "/") && url.query == null && url.ref == null) {
            "MeshNet control-plane must use an HTTPS origin without URL credentials, path, query or fragment"
        }
        require(connectTimeoutMs in 1_000..60_000 && readTimeoutMs in 1_000..120_000)
    }

    fun enroll(): JSONObject {
        val token = enrollmentToken?.takeIf { it.length >= 32 }
            ?: throw IllegalStateException("A single-use operator-issued enrollment token is required")
        val body = JSONObject().put("deviceId", identity.nodeId).put("publicKey", identity.publicKey).toString().toByteArray(Charsets.UTF_8)
        return request("POST", "/v1/devices/enroll", body, mapOf("Authorization" to "Bearer $token"), signed = false)
    }

    fun createGroup(groupId: String, quorumPercent: Int = 50): JSONObject =
        json("POST", "/v1/groups", JSONObject().put("groupId", groupId).put("quorumPercent", quorumPercent))

    fun addMember(groupId: String, deviceId: String, role: String = "member"): JSONObject =
        json("POST", "/v1/groups/$groupId/members/$deviceId", JSONObject().put("role", role))

    fun removeMember(groupId: String, deviceId: String): JSONObject =
        request("DELETE", "/v1/groups/$groupId/members/$deviceId", ByteArray(0))

    fun publishPrekeys(signedPreKey: JSONObject, oneTimePreKeys: List<JSONObject>): JSONObject =
        json("PUT", "/v1/devices/${identity.nodeId}/prekeys",
            JSONObject().put("signedPreKey", signedPreKey).put("oneTimePreKeys", org.json.JSONArray(oneTimePreKeys)))

    /** Builds the server-verified identity signature for an E2EE-provider public prekey. */
    fun publishPrekeys(signedPreKeyId: Int, curve25519IdentityKey: ByteArray, ed25519Fingerprint: ByteArray,
                       oneTimePublicKeys: List<Pair<Int, ByteArray>>): JSONObject {
        val signed = MeshPreKeyProtocol.signedPreKey(identity, signedPreKeyId, curve25519IdentityKey, ed25519Fingerprint)
        return json("PUT", "/v1/devices/${identity.nodeId}/prekeys",
            JSONObject().put("signedPreKey", signed)
                .put("oneTimePreKeys", MeshPreKeyProtocol.oneTimePreKeys(identity, oneTimePublicKeys)))
    }

    fun listMembers(groupId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/members", ByteArray(0))

    fun listManagerRecords(groupId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/managers", ByteArray(0))

    fun transitionManager(
        groupId: String,
        targetManagerId: String,
        authorization: com.meshnet.app.roadmap.ManagerTransitionAuthorization
    ): JSONObject {
        require(authorization.targetManagerId == targetManagerId && authorization.ownerId == identity.nodeId &&
            authorization.signature.isNotEmpty())
        val signature = Base64.encodeToString(
            authorization.signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val body = JSONObject().put("targetManagerId", authorization.targetManagerId)
            .put("expectedGeneration", authorization.expectedGeneration).put("action", authorization.action)
            .put("createdAtMs", authorization.createdAt).put("authorizationSignature", signature)
        return json("PUT", "/v1/groups/$groupId/managers/$targetManagerId/transition", body)
    }

    /** Read-only group gate; it exposes readiness flags/counts, never private keys or OTK material. */
    fun e2eeReadiness(groupId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/e2ee-readiness", ByteArray(0))

    fun prekeyStatus(): JSONObject =
        request("GET", "/v1/devices/${identity.nodeId}/prekey-status", ByteArray(0))

    /** Fetches only a member's signed public identity; unlike prekey-bundle this never consumes an OTK. */
    fun fetchDeviceIdentityBundle(groupId: String, targetDeviceId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/devices/$targetDeviceId/identity-bundle", ByteArray(0))

    /** Atomically consumes a single-use OTK for establishing a new outbound Olm session. */
    fun fetchPrekeyBundle(groupId: String, targetDeviceId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/devices/$targetDeviceId/prekey-bundle", ByteArray(0))

    fun sendCiphertext(groupId: String, messageId: String, ciphertextBase64Url: String, expiresAt: Long? = null): JSONObject {
        val body = JSONObject().put("messageId", messageId).put("ciphertext", ciphertextBase64Url)
        if (expiresAt != null) body.put("expiresAt", expiresAt)
        return json("POST", "/v1/groups/$groupId/messages", body)
    }

    fun messageStatus(groupId: String, messageId: String): JSONObject =
        request("GET", "/v1/groups/$groupId/messages/$messageId", ByteArray(0))

    fun mutateCiphertext(
        groupId: String,
        messageId: String,
        kind: String,
        expectedRevision: Long,
        ciphertextBase64Url: String? = null,
        mutation: com.meshnet.app.roadmap.MessageMutation
    ): JSONObject {
        require(mutation.messageId == messageId && mutation.revision == expectedRevision + 1L &&
            mutation.kind.name == kind && mutation.signature.isNotEmpty())
        val signature = Base64.encodeToString(
            mutation.signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val body = JSONObject().put("kind", kind).put("expectedRevision", expectedRevision)
            .put("actorId", mutation.actorId).put("revision", mutation.revision)
            .put("createdAtMs", mutation.createdAt).put("mutationSignature", signature)
        if (ciphertextBase64Url != null) body.put("ciphertext", ciphertextBase64Url)
        return json("POST", "/v1/groups/$groupId/messages/$messageId/mutations", body)
    }

    fun fetchEvents(groupId: String, afterSequence: Long = 0): JSONObject =
        request("GET", "/v1/groups/$groupId/events?after=$afterSequence", ByteArray(0))

    fun createProposal(groupId: String, proposalId: String, kind: String, title: String,
                       payloadHash: String, endsAt: Long, quorumPercent: Int = 50,
                       arbitrationPanel: List<String> = emptyList()): JSONObject {
        val body = JSONObject().put("proposalId", proposalId).put("kind", kind).put("title", title)
            .put("payloadHash", payloadHash).put("endsAt", endsAt).put("quorumPercent", quorumPercent)
        if (arbitrationPanel.isNotEmpty()) body.put("arbitrators", org.json.JSONArray(arbitrationPanel))
        return json("POST", "/v1/groups/$groupId/proposals", body)
    }

    fun vote(groupId: String, proposalId: String, choice: String): JSONObject =
        json("POST", "/v1/groups/$groupId/proposals/$proposalId/votes", JSONObject().put("choice", choice))

    fun listProposals(groupId: String): JSONObject = request("GET", "/v1/groups/$groupId/proposals", ByteArray(0))

    fun turnCredentials(groupId: String): JSONObject =
        json("POST", "/v1/groups/$groupId/turn-credentials", JSONObject())

    fun configureInternetGateway(groupId: String, enabled: Boolean, dailyQuotaBytes: Long): JSONObject =
        json("POST", "/v1/groups/$groupId/gateway/config",
            JSONObject().put("enabled", enabled).put("dailyQuotaBytes", dailyQuotaBytes))

    fun internetGatewayCredentials(groupId: String): JSONObject =
        json("POST", "/v1/groups/$groupId/gateway/credentials", JSONObject())

    fun settlementStatus(orderPda: String): JSONObject = request("GET", "/v1/settlements/$orderPda", ByteArray(0))

    fun request(method: String, pathAndQuery: String, body: ByteArray = ByteArray(0),
                extraHeaders: Map<String, String> = emptyMap(), signed: Boolean = true): JSONObject {
        require(pathAndQuery.startsWith('/') && !pathAndQuery.startsWith("//"))
        require(method in setOf("GET", "POST", "PUT", "DELETE"))
        require(body.size <= 2 * 1024 * 1024)
        val connection = URL(base + pathAndQuery).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            extraHeaders.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            if (signed) signedHeaders(method, pathAndQuery, body).forEach { (key, value) -> connection.setRequestProperty(key, value) }
            if (method == "POST" || method == "PUT" || body.isNotEmpty()) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw MeshControlPlaneException(status, responseText.take(2_000))
            return if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
        } finally {
            connection.disconnect()
        }
    }

    private fun json(method: String, path: String, body: JSONObject): JSONObject =
        request(method, path, body.toString().toByteArray(Charsets.UTF_8))

    private fun signedHeaders(method: String, path: String, body: ByteArray): Map<String, String> {
        val timestamp = (System.currentTimeMillis() / 1000L).toString()
        val nonceBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val nonce = Base64.encodeToString(nonceBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") {
            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
        }
        val canonical = "v1\n$timestamp\n$nonce\n${method.uppercase(Locale.ROOT)}\n$path\n$digest".toByteArray(Charsets.UTF_8)
        return mapOf(
            "X-Mesh-Device" to identity.nodeId,
            "X-Mesh-Timestamp" to timestamp,
            "X-Mesh-Nonce" to nonce,
            "X-Mesh-Signature" to identity.signDetached("meshnet.api.request.v1", canonical),
        )
    }
}

internal class MeshControlPlaneException(val status: Int, detail: String) :
    IllegalStateException("MeshNet API returned HTTP $status: $detail")
