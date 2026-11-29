package com.meshnet.app

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Authenticated WebSocket signalling client; it relays SDP/ICE only and never carries media. */
internal class MeshCallSignalingClient(
    private val baseUrl: String,
    private val identity: MeshDeviceIdentity,
    private val groupId: String,
    private val roomId: String,
    private val listener: Listener,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build(),
) : AutoCloseable {
    interface Listener {
        fun onConnected()
        fun onSignal(type: String, fromDevice: String, payload: JSONObject)
        fun onClosed(code: Int, reason: String)
        fun onFailure(error: Throwable)
    }

    @Volatile private var socket: WebSocket? = null

    fun connect() {
        check(socket == null) { "Call signalling is already connecting/connected" }
        require(groupId.matches(Regex("[A-Za-z0-9_-]{8,96}")))
        require(roomId.matches(Regex("[A-Za-z0-9_-]{8,96}")))
        val base = java.net.URL(baseUrl)
        require(base.protocol == "https" && !base.host.isNullOrBlank() && base.userInfo == null &&
            (base.path.isNullOrEmpty() || base.path == "/") && base.query == null && base.ref == null) {
            "Call signalling requires a WSS endpoint on a clean HTTPS origin"
        }
        val wsBase = "wss://${base.authority}"
        val path = "/v1/groups/$groupId/calls/$roomId/signal"
        val url = wsBase + path
        val timestamp = (System.currentTimeMillis() / 1000L).toString()
        val nonceRaw = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val nonce = Base64.encodeToString(nonceRaw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(ByteArray(0)).joinToString("") { "%02x".format(Locale.ROOT, it) }
        val canonical = "v1\n$timestamp\n$nonce\nGET\n$path\n$digest".toByteArray(Charsets.UTF_8)
        val request = Request.Builder().url(url)
            .header("X-Mesh-Device", identity.nodeId)
            .header("X-Mesh-Timestamp", timestamp)
            .header("X-Mesh-Nonce", nonce)
            .header("X-Mesh-Signature", identity.signDetached("meshnet.api.request.v1", canonical))
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onConnected()
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val data = JSONObject(text)
                    val type = data.optString("type")
                    val from = data.optString("from")
                    val payload = data.optJSONObject("payload") ?: JSONObject().put("value", data.opt("payload"))
                    if (type in setOf("offer", "answer", "ice", "hangup") && from.isNotBlank()) {
                        listener.onSignal(type, from, payload)
                    }
                } catch (error: Exception) { listener.onFailure(error) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socket = null
                listener.onClosed(code, reason)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                socket = null
                listener.onFailure(t)
            }
        })
    }

    fun send(type: String, payload: JSONObject, toDevice: String? = null): Boolean {
        require(type in setOf("offer", "answer", "ice", "hangup"))
        val current = socket ?: return false
        val message = JSONObject().put("type", type).put("payload", payload)
        if (toDevice != null) message.put("to", toDevice)
        return current.send(message.toString())
    }

    override fun close() {
        socket?.close(1000, "call ended")
        socket = null
    }
}
