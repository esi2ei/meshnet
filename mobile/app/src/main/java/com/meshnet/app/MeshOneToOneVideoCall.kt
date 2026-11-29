package com.meshnet.app

import android.content.Context
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import com.meshnet.app.roadmap.CallEvent
import com.meshnet.app.roadmap.CallState
import com.meshnet.app.roadmap.VideoCallLifecycle
import java.util.concurrent.CopyOnWriteArrayList

/** Connects the authenticated MeshNet signalling plane to a one-to-one WebRTC media session. */
internal class MeshOneToOneVideoCall(
    context: Context,
    baseUrl: String,
    identity: MeshDeviceIdentity,
    groupId: String,
    roomId: String,
    private val isCaller: Boolean,
    iceServers: List<MeshWebRtcVideoCall.IceServerConfig>,
    private val listener: Listener,
) : AutoCloseable {
    interface Listener {
        fun onState(state: PeerConnection.PeerConnectionState)
        fun onError(message: String)
        fun onConnectedToSignalling()
        /** Lifecycle derived from signalling and the actual WebRTC peer-connection state. */
        fun onLifecycleState(state: CallState) {}
    }

    private val lifecycleLock = Any()
    @Volatile private var lifecycleState: CallState = CallState.IDLE
    @Volatile private var started = false

    private val pendingLocalIce = CopyOnWriteArrayList<IceCandidate>()
    private val pendingRemoteIce = CopyOnWriteArrayList<IceCandidate>()
    @Volatile private var remoteDescriptionSet = false
    @Volatile private var closed = false
    @Volatile private var signalling: MeshCallSignalingClient? = null
    private val media = MeshWebRtcVideoCall(context, iceServers, object : MeshWebRtcVideoCall.Callbacks {
        override fun onLocalIce(candidate: IceCandidate) {
            if (signalling?.send("ice", JSONObject().put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid).put("sdpMLineIndex", candidate.sdpMLineIndex)) != true) {
                pendingLocalIce.add(candidate)
            }
        }
        override fun onConnectionState(state: PeerConnection.PeerConnectionState) {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> transition(CallEvent.CONNECTED)
                PeerConnection.PeerConnectionState.DISCONNECTED -> transition(CallEvent.LINK_LOST)
                PeerConnection.PeerConnectionState.FAILED -> transition(CallEvent.FAILURE)
                PeerConnection.PeerConnectionState.CLOSED -> transition(CallEvent.HANGUP)
                else -> Unit
            }
            listener.onState(state)
        }
        override fun onError(error: String) {
            transition(CallEvent.FAILURE)
            listener.onError(error)
        }
    })

    init {
        signalling = MeshCallSignalingClient(baseUrl, identity, groupId, roomId, object : MeshCallSignalingClient.Listener {
            override fun onConnected() {
                listener.onConnectedToSignalling()
                flushLocalIce()
                if (isCaller) createAndSendOffer()
            }
            override fun onSignal(type: String, fromDevice: String, payload: JSONObject) {
                when (type) {
                    "offer" -> applyOffer(payload)
                    "answer" -> applyAnswer(payload)
                    "ice" -> applyIce(payload)
                    "hangup" -> close()
                }
            }
            override fun onClosed(code: Int, reason: String) {
                if (!closed) {
                    transition(CallEvent.FAILURE)
                    listener.onError("Signalling closed ($code): $reason")
                }
            }
            override fun onFailure(error: Throwable) {
                transition(CallEvent.FAILURE)
                listener.onError("Signalling failed: ${error.message ?: error.javaClass.simpleName}")
            }
        })
    }

    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) = media.attachRemoteRenderer(renderer)

    fun start() {
        check(!closed) { "Video call is already closed" }
        check(!started) { "Video call has already been started" }
        started = true
        if (isCaller) {
            transition(CallEvent.OUTGOING)
        } else {
            // Construction is performed by the caller-facing accept flow; start() means
            // the incoming call has been accepted and is being connected to signalling.
            transition(CallEvent.INCOMING)
            transition(CallEvent.ACCEPT)
        }
        try {
            signalling?.connect() ?: error("Signalling client is unavailable")
        } catch (error: Throwable) {
            transition(CallEvent.FAILURE)
            throw error
        }
    }

    fun lifecycleState(): CallState = lifecycleState

    private fun transition(event: CallEvent) {
        val next = synchronized(lifecycleLock) {
            val updated = VideoCallLifecycle.transition(lifecycleState, event)
            if (updated == lifecycleState) return
            lifecycleState = updated
            updated
        }
        listener.onLifecycleState(next)
    }

    private fun createAndSendOffer() {
        media.createOffer { offer ->
            media.setLocalDescription(offer) {
                signalling?.send("offer", JSONObject().put("type", offer.type.canonicalForm()).put("sdp", offer.description))
            }
        }
    }

    private fun applyOffer(payload: JSONObject) {
        val type = payload.optString("type", "offer")
        val sdp = payload.optString("sdp")
        if (sdp.isBlank() || type != "offer") { listener.onError("Malformed video offer"); return }
        media.setRemoteDescription(SessionDescription(SessionDescription.Type.fromCanonicalForm(type), sdp)) {
            remoteDescriptionSet = true
            flushRemoteIce()
            media.createAnswer { answer ->
                media.setLocalDescription(answer) {
                    signalling?.send("answer", JSONObject().put("type", answer.type.canonicalForm()).put("sdp", answer.description))
                }
            }
        }
    }

    private fun applyAnswer(payload: JSONObject) {
        val type = payload.optString("type", "answer")
        val sdp = payload.optString("sdp")
        if (sdp.isBlank() || type != "answer") { listener.onError("Malformed video answer"); return }
        media.setRemoteDescription(SessionDescription(SessionDescription.Type.fromCanonicalForm(type), sdp)) {
            remoteDescriptionSet = true
            flushRemoteIce()
        }
    }

    private fun applyIce(payload: JSONObject) {
        val candidate = payload.optString("candidate")
        if (candidate.isBlank()) return
        val ice = IceCandidate(payload.optString("sdpMid").takeIf { it.isNotBlank() },
            payload.optInt("sdpMLineIndex"), candidate)
        if (remoteDescriptionSet) media.addRemoteIce(ice) else pendingRemoteIce.add(ice)
    }

    private fun flushRemoteIce() {
        if (!remoteDescriptionSet) return
        pendingRemoteIce.toList().forEach { media.addRemoteIce(it); pendingRemoteIce.remove(it) }
    }

    private fun flushLocalIce() {
        pendingLocalIce.toList().forEach { candidate ->
            if (signalling?.send("ice", JSONObject().put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid).put("sdpMLineIndex", candidate.sdpMLineIndex)) == true) pendingLocalIce.remove(candidate)
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) = media.setMicrophoneEnabled(enabled)
    fun setCameraEnabled(enabled: Boolean) = media.setCameraEnabled(enabled)

    override fun close() {
        if (closed) return
        closed = true
        transition(CallEvent.HANGUP)
        runCatching { signalling?.send("hangup", JSONObject()) }
        signalling?.close()
        signalling = null
        media.close()
        pendingLocalIce.clear()
        pendingRemoteIce.clear()
    }
}
