package com.meshnet.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Base64
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-network transport for infrastructure Wi-Fi, phone hotspots and wired LANs.
 *
 * The service advertises a bounded TCP listener with Android NSD (DNS-SD/mDNS).
 * MeshNet frames remain authenticated/encrypted by the existing MeshRouter; discovery
 * metadata is only a connection hint and never grants peer authorization.
 */
class MeshWifiLanTransport(
    context: Context,
    private val localNodeId: String,
    private val createHandshakeFrame: (String, String) -> ByteArray?,
    private val authenticateHandshake: (String, ByteArray, String) -> Boolean,
    private val onPayload: (String, ByteArray) -> Boolean,
    private val onState: (String) -> Unit,
    private val onPeerConnection: (String, Boolean) -> Unit
) {
    private val app = context.applicationContext
    private val nsdManager = app.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val running = AtomicBoolean(false)
    private val sockets = ConcurrentHashMap<String, Socket>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    private val pendingSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val peerSlotsLock = Any()
    private val resolving = ConcurrentHashMap.newKeySet<String>()
    private val serviceName = "MeshNet-${localNodeId.take(12)}"

    @Volatile private var server: ServerSocket? = null
    @Volatile private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var registrationListener: NsdManager.RegistrationListener? = null
    @Volatile private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun start() {
        require(MeshWifiLanPolicy.isValidNodeId(localNodeId)) {
            "A valid local MeshNet device identity is required for LAN discovery"
        }
        if (!running.compareAndSet(false, true)) return
        val manager = nsdManager
        if (manager == null) {
            running.set(false)
            onState("Wi-Fi LAN/hotspot discovery is unavailable on this Android device")
            return
        }

        try {
            acquireMulticastLock()
            val listener = ServerSocket(0)
            server = listener
            acceptThread = Thread({ acceptLoop(listener) }, "meshnet-wifi-lan-accept").apply {
                isDaemon = true
                start()
            }

            val advertisedService = NsdServiceInfo().apply {
                serviceName = this@MeshWifiLanTransport.serviceName
                serviceType = SERVICE_TYPE
                port = listener.localPort
                setAttribute(NODE_ATTRIBUTE, localNodeId)
            }
            val registration = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    if (running.get()) onState("Wi-Fi LAN/hotspot service advertised")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (running.get()) onState("Wi-Fi LAN service advertisement failed: $errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (running.get()) onState("Wi-Fi LAN service unregistration failed: $errorCode")
                }
            }
            registrationListener = registration
            manager.registerService(advertisedService, NsdManager.PROTOCOL_DNS_SD, registration)

            val discovery = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    if (running.get()) onState("Wi-Fi LAN/hotspot discovery active")
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!running.get() ||
                        serviceInfo.serviceType.trimEnd('.') != SERVICE_TYPE.trimEnd('.') ||
                        serviceInfo.serviceName == serviceName ||
                        resolving.size >= MAX_DISCOVERY_CANDIDATES ||
                        !resolving.add(serviceInfo.serviceName)) return
                    resolvePeer(manager, serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    resolving.remove(serviceInfo.serviceName)
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    if (running.get()) onState("Wi-Fi LAN discovery failed: $errorCode")
                    runCatching { manager.stopServiceDiscovery(this) }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    if (running.get()) onState("Wi-Fi LAN discovery could not stop: $errorCode")
                }
            }
            discoveryListener = discovery
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
            onState("Wi-Fi LAN transport ready; same-Wi-Fi and hotspot peers can be discovered")
        } catch (error: Exception) {
            stop()
            throw error
        }
    }

    /**
     * Some older Android releases do not deliver Wi-Fi mDNS packets to an app unless
     * it holds a multicast lock. T+ extension 7 and newer foreground behavior may
     * manage this automatically; the non-reference-counted lock is still safe to hold
     * for this transport's foreground lifetime and is always released in stop().
     */
    @Suppress("MissingPermission")
    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("Android Wi-Fi service is unavailable for mDNS")
        val lock = wifi.createMulticastLock("meshnet-wifi-lan-nsd").apply {
            setReferenceCounted(false)
            acquire()
        }
        multicastLock = lock
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        multicastLock = null
        runCatching { if (lock.isHeld) lock.release() }
    }

    @Suppress("DEPRECATION")
    private fun resolvePeer(manager: NsdManager, discovered: NsdServiceInfo) {
        try {
            manager.resolveService(discovered, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolving.remove(serviceInfo.serviceName)
                    if (running.get()) onState("Wi-Fi LAN peer resolution failed: $errorCode")
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    resolving.remove(serviceInfo.serviceName)
                    if (!running.get()) return
                    val remoteNodeId = serviceInfo.attributes[NODE_ATTRIBUTE]
                        ?.toString(Charsets.UTF_8)
                        ?.takeIf { MeshWifiLanPolicy.isValidNodeId(it) }
                    val host = serviceInfo.host
                    val port = serviceInfo.port
                    if (remoteNodeId == null || host == null || !MeshWifiLanPolicy.isLocalAddress(host) ||
                        port !in 1..65535 ||
                        !MeshWifiLanPolicy.shouldInitiateConnection(localNodeId, remoteNodeId)) return
                    connectToPeer(remoteNodeId, host, port)
                }
            })
        } catch (error: Exception) {
            resolving.remove(discovered.serviceName)
            if (running.get()) onState("Wi-Fi LAN peer resolution failed: ${error.message}")
        }
    }

    private fun acceptLoop(listener: ServerSocket) {
        try {
            while (running.get() && !listener.isClosed) {
                val socket = listener.accept()
                val remoteAddress = socket.inetAddress
                if (remoteAddress == null || !MeshWifiLanPolicy.isLocalAddress(remoteAddress)) {
                    runCatching { socket.close() }
                    if (running.get()) onState("Wi-Fi LAN peer rejected: non-local source address")
                    continue
                }
                // Keep unauthenticated TCP clients out of the active peer registry.
                try {
                    startReader(socket)
                } catch (error: Exception) {
                    runCatching { socket.close() }
                    if (running.get()) onState("Wi-Fi LAN peer reader could not start: ${error.message}")
                }
            }
        } catch (error: IOException) {
            if (running.get()) onState("Wi-Fi LAN listener stopped: ${error.message}")
        } catch (error: Exception) {
            if (running.get()) onState("Wi-Fi LAN listener failed: ${error.message}")
        }
    }

    private fun connectToPeer(remoteNodeId: String, host: InetAddress, port: Int) {
        // A discovery flood must not create an unbounded number of outbound daemon threads.
        // Bound pending attempts by the same peer-resource ceiling as active sockets.
        val admitted = synchronized(connecting) {
            MeshWifiLanPolicy.canStartConnectionAttempt(running.get(), connecting.size) &&
                connecting.add(remoteNodeId)
        }
        if (!admitted) {
            if (running.get()) onState("Wi-Fi LAN connection-attempt limit reached")
            return
        }
        Thread({
            var lastError: Exception? = null
            var readerOwnsAttempt = false
            try {
                for (attempt in 0 until CONNECT_ATTEMPTS) {
                    if (!running.get()) break
                    val socket = Socket()
                    var pendingReserved = false
                    try {
                        MeshSocketPolicy.configure(socket)
                        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                        if (!running.get()) {
                            runCatching { socket.close() }
                            break
                        }
                        if (!reservePendingSocket(socket)) {
                            throw IOException("Wi-Fi LAN pending peer capacity is full")
                        }
                        pendingReserved = true
                        socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                        val challengeInput = DataInputStream(socket.getInputStream())
                        val magic = ByteArray(HANDSHAKE_MAGIC.size)
                        challengeInput.readFully(magic)
                        if (!magic.contentEquals(HANDSHAKE_MAGIC)) {
                            throw IOException("Invalid MeshNet LAN challenge preamble")
                        }
                        val nonce = ByteArray(HANDSHAKE_NONCE_BYTES)
                        challengeInput.readFully(nonce)
                        val nonceToken = encodeHandshakeNonce(nonce)
                        val requestPayload = MeshWifiLanHandshake.REQUEST_PREFIX + nonceToken
                        val responsePayload = MeshWifiLanHandshake.RESPONSE_PREFIX + nonceToken
                        val handshake = createHandshakeFrame(remoteNodeId, requestPayload)
                            ?: throw IOException("MeshNet LAN handshake could not be created")
                        writeFrame(socket, handshake)
                        startReader(socket, remoteNodeId, responsePayload, pendingReserved = true)
                        readerOwnsAttempt = true
                        return@Thread
                    } catch (error: Exception) {
                        lastError = error
                        if (pendingReserved) {
                            closeConnection(socket.inetAddress?.hostAddress ?: "unknown", socket)
                        } else {
                            runCatching { socket.close() }
                        }
                        if (attempt + 1 < CONNECT_ATTEMPTS && running.get()) {
                            try {
                                Thread.sleep(RETRY_DELAY_MS)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                break
                            }
                        }
                    }
                }
                if (running.get()) {
                    onState("Wi-Fi LAN connection failed: ${lastError?.message ?: "peer unavailable"}")
                }
            } finally {
                if (!readerOwnsAttempt) synchronized(connecting) { connecting.remove(remoteNodeId) }
            }
        }, "meshnet-wifi-lan-connect").apply {
            isDaemon = true
            start()
        }
    }

    private fun reservePendingSocket(socket: Socket): Boolean {
        val reserved = synchronized(peerSlotsLock) {
            running.get() &&
                sockets.size + pendingSockets.size < MeshSocketPolicy.MAX_ACTIVE_CONNECTIONS &&
                pendingSockets.add(socket)
        }
        if (!reserved) {
            runCatching { socket.close() }
            if (running.get()) onState("Wi-Fi LAN peer rejected: active and pending connection limit reached")
        }
        return reserved
    }

    private fun registerSocket(socket: Socket): Boolean = synchronized(peerSlotsLock) {
        val address = socket.inetAddress?.hostAddress
        if (address.isNullOrBlank() || !running.get() || socket !in pendingSockets) {
            runCatching { socket.close() }
            return@synchronized false
        }
        val existing = sockets[address]
        if (existing != null && !existing.isClosed && existing.isConnected) {
            pendingSockets.remove(socket)
            runCatching { socket.close() }
            return@synchronized false
        }
        try {
            MeshSocketPolicy.configure(socket)
            sockets[address] = socket
            pendingSockets.remove(socket)
            true
        } catch (_: Exception) {
            pendingSockets.remove(socket)
            runCatching { socket.close() }
            false
        }
    }

    private fun startReader(socket: Socket, outboundNodeId: String? = null, expectedFirstPayload: String? = null, pendingReserved: Boolean = false) {
        val address = socket.inetAddress?.hostAddress ?: "unknown"
        if (!pendingReserved && !reservePendingSocket(socket)) {
            outboundNodeId?.let { synchronized(connecting) { connecting.remove(it) } }
            return
        }
        try {
            Thread({
                var authenticated = false
                try {
                    // The accepting endpoint issues a fresh 128-bit challenge before accepting
                    // the first frame. The initiator must sign an encrypted response bound to it.
                    socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                    val input = DataInputStream(socket.getInputStream())
                    val expectedPayload: String
                    val responsePayload: String?
                    if (outboundNodeId == null) {
                        val nonce = ByteArray(HANDSHAKE_NONCE_BYTES)
                        SecureRandom().nextBytes(nonce)
                        val nonceToken = encodeHandshakeNonce(nonce)
                        val output = DataOutputStream(socket.getOutputStream())
                        output.write(HANDSHAKE_MAGIC)
                        output.write(nonce)
                        output.flush()
                        expectedPayload = MeshWifiLanHandshake.REQUEST_PREFIX + nonceToken
                        responsePayload = MeshWifiLanHandshake.RESPONSE_PREFIX + nonceToken
                    } else {
                        expectedPayload = expectedFirstPayload
                            ?: throw IOException("Missing expected LAN handshake response")
                        responsePayload = null
                    }
                    while (running.get() && !socket.isClosed) {
                        val size = try {
                            input.readInt()
                        } catch (_: EOFException) {
                            break
                        }
                        if (size !in 1..MeshFrame.MAX_FRAME_BYTES) {
                            throw IllegalArgumentException("Invalid Wi-Fi LAN frame length")
                        }
                        val frame = ByteArray(size)
                        input.readFully(frame)
                        if (!authenticated) {
                            if (!authenticateHandshake(address, frame, expectedPayload)) {
                                throw IOException("Wi-Fi LAN handshake rejected by signature, challenge or membership policy")
                            }
                            if (!onPayload(address, frame)) {
                                throw IOException("Wi-Fi LAN handshake was not accepted by MeshRouter")
                            }
                            // The accepting side answers with its own signed, targeted handshake.
                            // The initiator already sent one and must not start a handshake loop.
                            if (outboundNodeId == null) {
                                val remoteNodeId = MeshFrame.decode(frame).origin
                                val responseText = responsePayload
                                    ?: throw IOException("Missing LAN challenge response payload")
                                val response = createHandshakeFrame(remoteNodeId, responseText)
                                    ?: throw IOException("MeshNet LAN handshake response could not be created")
                                writeFrame(socket, response)
                            }
                            if (!registerSocket(socket)) {
                                throw IOException("Wi-Fi LAN peer could not be admitted to the active socket registry")
                            }
                            authenticated = true
                            pendingSockets.remove(socket)
                            socket.soTimeout = 0
                            onPeerConnection(address, true)
                            onState("Wi-Fi LAN data channel ready: $address")
                        } else if (!onPayload(address, frame)) {
                            throw IOException("Wi-Fi LAN frame rejected by authentication or membership policy")
                        }
                    }
                } catch (error: Exception) {
                    if (running.get()) onState("Wi-Fi LAN peer stream ended: ${error.message}")
                } finally {
                    outboundNodeId?.let { synchronized(connecting) { connecting.remove(it) } }
                    closeConnection(address, socket)
                }
            }, "meshnet-wifi-lan-reader").apply {
                isDaemon = true
                start()
            }
        } catch (error: Exception) {
            outboundNodeId?.let { synchronized(connecting) { connecting.remove(it) } }
            closeConnection(address, socket)
            throw error
        }
    }

    private fun encodeHandshakeNonce(nonce: ByteArray): String =
        Base64.encodeToString(nonce, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun writeFrame(socket: Socket, frame: ByteArray) {
        if (frame.isEmpty() || frame.size > MeshFrame.MAX_FRAME_BYTES) {
            throw IOException("Invalid Wi-Fi LAN frame length")
        }
        synchronized(socket) {
            val output = DataOutputStream(socket.getOutputStream())
            output.writeInt(frame.size)
            output.write(frame)
            output.flush()
        }
    }

    private fun closeConnection(address: String, socket: Socket) {
        val removed = synchronized(peerSlotsLock) {
            pendingSockets.remove(socket)
            sockets.remove(address, socket)
        }
        runCatching { socket.close() }
        if (removed) onPeerConnection(address, false)
    }

    fun sendToPeers(frame: ByteArray, excludePeer: String? = null, onlyPeer: String? = null): Boolean {
        if (frame.isEmpty() || frame.size > MeshFrame.MAX_FRAME_BYTES) return false
        var sent = false
        sockets.entries.toList()
            .filter { (address, socket) ->
                address != excludePeer && (onlyPeer == null || address == onlyPeer) &&
                    !socket.isClosed && socket.isConnected
            }
            .forEach { (address, socket) ->
                try {
                    synchronized(socket) {
                        val output = DataOutputStream(socket.getOutputStream())
                        output.writeInt(frame.size)
                        output.write(frame)
                        output.flush()
                    }
                    sent = true
                } catch (_: Exception) {
                    closeConnection(address, socket)
                }
            }
        return sent
    }

    fun sendToPeer(frame: ByteArray, address: String): Boolean =
        sendToPeers(frame, onlyPeer = address)

    fun stop() {
        if (!running.getAndSet(false)) return
        val manager = nsdManager
        discoveryListener?.let { listener ->
            runCatching { manager?.stopServiceDiscovery(listener) }
        }
        registrationListener?.let { listener ->
            runCatching { manager?.unregisterService(listener) }
        }
        discoveryListener = null
        registrationListener = null
        resolving.clear()
        connecting.clear()
        val pending = synchronized(peerSlotsLock) {
            pendingSockets.toList().also { pendingSockets.clear() }
        }
        pending.forEach { socket -> runCatching { socket.close() } }
        runCatching { server?.close() }
        server = null
        releaseMulticastLock()
        acceptThread?.interrupt()
        acceptThread = null
        sockets.entries.toList().forEach { (address, socket) ->
            closeConnection(address, socket)
        }
        onState("Wi-Fi LAN transport stopped")
    }

    companion object {
        private const val SERVICE_TYPE = "_meshnet._tcp."
        private const val NODE_ATTRIBUTE = "node"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val HANDSHAKE_NONCE_BYTES = 16
        private val HANDSHAKE_MAGIC = "MNL1".toByteArray(Charsets.US_ASCII)
        private const val CONNECT_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 800L
        private const val MAX_DISCOVERY_CANDIDATES = 64
    }
}

internal object MeshWifiLanHandshake {
    const val REQUEST_PREFIX = "~LANH1|"
    const val RESPONSE_PREFIX = "~LANR1|"
}

internal object MeshWifiLanPolicy {
    /** LAN sockets require an ACTIVE member whose enrolled key matches the signed frame. */
    fun mayAdmitLanHandshake(memberStatus: String?, keyBound: Boolean): Boolean =
        memberStatus == "ACTIVE" && keyBound

    fun canStartConnectionAttempt(running: Boolean, pendingAttempts: Int): Boolean =
        running && pendingAttempts in 0 until MeshSocketPolicy.MAX_ACTIVE_CONNECTIONS

    fun isValidNodeId(value: String): Boolean =
        value.length in 1..32 && value.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-'
        }

    /** RFC 4193 unique-local IPv6 addresses (fc00::/7) are valid local LAN peers. */
    private fun isUniqueLocalIpv6(address: InetAddress): Boolean =
        address is Inet6Address && (address.address[0].toInt() and 0xfe) == 0xfc

    /** Never connect to a public address supplied by an untrusted local discovery record. */
    fun isLocalAddress(address: InetAddress): Boolean =
        !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isMulticastAddress &&
            (address.isSiteLocalAddress || address.isLinkLocalAddress || isUniqueLocalIpv6(address))

    /** Each pair gets exactly one TCP initiator, preventing crossed duplicate connections. */
    fun shouldInitiateConnection(localNodeId: String, remoteNodeId: String): Boolean =
        isValidNodeId(localNodeId) && isValidNodeId(remoteNodeId) &&
            localNodeId != remoteNodeId && localNodeId < remoteNodeId
}
