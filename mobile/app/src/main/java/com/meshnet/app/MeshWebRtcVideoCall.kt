package com.meshnet.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.MediaStream
import org.webrtc.DataChannel

/**
 * One-to-one WebRTC media endpoint. SDP/ICE is transported by MeshCallSignalingClient,
 * while DTLS-SRTP media travels peer-to-peer or through the configured TURN relay.
 * Permissions must be granted by the Activity before constructing this class.
 */
internal class MeshWebRtcVideoCall(
    context: Context,
    iceServers: List<IceServerConfig>,
    private val callbacks: Callbacks,
) : AutoCloseable {
    data class IceServerConfig(val urls: List<String>, val username: String? = null, val credential: String? = null)
    interface Callbacks {
        fun onLocalIce(candidate: IceCandidate)
        fun onConnectionState(state: PeerConnection.PeerConnectionState)
        fun onError(error: String)
    }

    private val appContext = context.applicationContext
    private val egl: EglBase
    private val factory: PeerConnectionFactory
    private val peer: PeerConnection
    private val textureHelper: SurfaceTextureHelper
    private val videoSource: VideoSource
    private val capturer: CameraVideoCapturer
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    val localVideoTrack: VideoTrack
    @Volatile private var remoteRenderer: SurfaceViewRenderer? = null

    init {
        check(appContext.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            "Camera permission is required before starting a video call"
        }
        check(appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required before starting a video call"
        }
        synchronized(INIT_LOCK) {
            if (!initialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
                )
                initialized = true
            }
        }
        egl = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        val rtcServers = iceServers.map { item ->
            require(item.urls.isNotEmpty())
            val builder = PeerConnection.IceServer.builder(item.urls)
            if (!item.username.isNullOrBlank()) builder.setUsername(item.username)
            if (!item.credential.isNullOrBlank()) builder.setPassword(item.credential)
            builder.createIceServer()
        }
        val configuration = PeerConnection.RTCConfiguration(rtcServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        }
        peer = factory.createPeerConnection(configuration, observer())
            ?: throw IllegalStateException("WebRTC could not create PeerConnection")

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("meshnet-audio", audioSource).apply { setEnabled(true) }
        peer.addTrack(audioTrack, listOf("meshnet-media"))

        videoSource = factory.createVideoSource(false)
        textureHelper = SurfaceTextureHelper.create("MeshNet-Camera", egl.eglBaseContext)
            ?: throw IllegalStateException("WebRTC could not allocate camera texture helper")
        val enumerator = Camera2Enumerator(appContext)
        val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: throw IllegalStateException("No available camera was found")
        capturer = enumerator.createCapturer(cameraName, null)
            ?: throw IllegalStateException("Camera capture could not be initialized")
        capturer.initialize(textureHelper, appContext, videoSource.capturerObserver)
        capturer.startCapture(1280, 720, 24)
        localVideoTrack = factory.createVideoTrack("meshnet-video", videoSource).apply { setEnabled(true) }
        peer.addTrack(localVideoTrack, listOf("meshnet-media"))
    }

    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        renderer.init(egl.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setMirror(false)
        remoteRenderer = renderer
    }

    fun createOffer(onReady: (SessionDescription) -> Unit) {
        peer.createOffer(sdpObserver(onReady), MediaConstraints())
    }

    fun createAnswer(onReady: (SessionDescription) -> Unit) {
        peer.createAnswer(sdpObserver(onReady), MediaConstraints())
    }

    fun setLocalDescription(description: SessionDescription, onReady: () -> Unit = {}) {
        peer.setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) = Unit
            override fun onSetSuccess() = onReady()
            override fun onCreateFailure(error: String) = callbacks.onError(error)
            override fun onSetFailure(error: String) = callbacks.onError(error)
        }, description)
    }

    fun setRemoteDescription(description: SessionDescription, onReady: () -> Unit = {}) {
        peer.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) = Unit
            override fun onSetSuccess() = onReady()
            override fun onCreateFailure(error: String) = callbacks.onError(error)
            override fun onSetFailure(error: String) = callbacks.onError(error)
        }, description)
    }

    fun addRemoteIce(candidate: IceCandidate): Boolean = peer.addIceCandidate(candidate)

    fun setMicrophoneEnabled(enabled: Boolean) { audioTrack.setEnabled(enabled) }
    fun setCameraEnabled(enabled: Boolean) { localVideoTrack.setEnabled(enabled) }

    private fun sdpObserver(onReady: (SessionDescription) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) { onReady(sdp) }
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = callbacks.onError(error)
        override fun onSetFailure(error: String) = callbacks.onError(error)
    }

    private fun observer() = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidate(candidate: IceCandidate) = callbacks.onLocalIce(candidate)
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) { stream.videoTracks.forEach { track -> remoteRenderer?.let(track::addSink) } }
        override fun onRemoveStream(stream: MediaStream) { stream.videoTracks.forEach { track -> remoteRenderer?.let(track::removeSink) } }
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<MediaStream>) {
            (receiver.track() as? VideoTrack)?.let { track -> remoteRenderer?.let(track::addSink) }
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = callbacks.onConnectionState(state)
        override fun onTrack(transceiver: RtpTransceiver) {
            (transceiver.receiver.track() as? VideoTrack)?.let { track -> remoteRenderer?.let(track::addSink) }
        }
    }

    override fun close() {
        runCatching { capturer.stopCapture() }
        runCatching { capturer.dispose() }
        runCatching { localVideoTrack.dispose() }
        runCatching { audioTrack.dispose() }
        runCatching { videoSource.dispose() }
        runCatching { audioSource.dispose() }
        runCatching { textureHelper.dispose() }
        runCatching { peer.close(); peer.dispose() }
        runCatching { factory.dispose() }
        runCatching { remoteRenderer?.release() }
        runCatching { egl.release() }
        remoteRenderer = null
    }

    companion object {
        private val INIT_LOCK = Any()
        @Volatile private var initialized = false
    }
}
