package com.meshnet.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import com.meshnet.app.roadmap.DnsFallbackPolicy
import com.meshnet.app.roadmap.DnsOutcome
import com.meshnet.app.roadmap.NetworkGenerationTracker
import com.meshnet.app.roadmap.VpnConsentPolicy
import com.meshnet.app.roadmap.VpnConsentEvent
import com.meshnet.app.roadmap.VpnSessionState


/**
 * Bounded producer-side admission policy for packets read from the TUN.
 *
 * Only retryable queue saturation waits for capacity. Invalid packets, missing routes and
 * persistence failures are dropped immediately with the existing rate-limited diagnostic.
 * The caller retains only the single packet currently read from TUN; no second heap queue
 * is created.
 */
internal object MeshVpnPacketAdmission {
    fun submit(
        trySend: () -> MeshIpPacketSendResult,
        awaitCapacity: (Long, () -> Boolean) -> MeshIpPacketQueueWaitResult,
        isActive: () -> Boolean,
        nowMillis: () -> Long,
        timeoutMillis: Long,
        onDrop: () -> Unit
    ): Boolean {
        require(timeoutMillis >= 0L)
        val startedAt = nowMillis()
        while (isActive()) {
            val result = runCatching { trySend() }.getOrDefault(MeshIpPacketSendResult.REJECTED)
            when (result) {
                MeshIpPacketSendResult.ACCEPTED -> return true
                MeshIpPacketSendResult.CANCELLED -> return false
                MeshIpPacketSendResult.REJECTED -> {
                    if (isActive()) onDrop()
                    return false
                }
                MeshIpPacketSendResult.QUEUE_FULL -> {
                    val elapsed = (nowMillis() - startedAt).coerceAtLeast(0L)
                    val remaining = timeoutMillis - elapsed
                    if (remaining <= 0L) {
                        if (isActive()) onDrop()
                        return false
                    }
                    when (runCatching { awaitCapacity(remaining, isActive) }
                        .getOrDefault(MeshIpPacketQueueWaitResult.TIMED_OUT)) {
                        MeshIpPacketQueueWaitResult.AVAILABLE -> Unit
                        MeshIpPacketQueueWaitResult.CANCELLED -> return false
                        MeshIpPacketQueueWaitResult.TIMED_OUT -> {
                            if (isActive()) onDrop()
                            return false
                        }
                    }
                }
            }
        }
        return false
    }
}

private const val TUN_QUEUE_BACKPRESSURE_TIMEOUT_MS = 16_000L

/**
 * User-consented split-tunnel VPN for the MeshNet private IPv4 overlay.
 * Only 100.64.0.0/10 is routed into this TUN; public Internet traffic is untouched.
 */
class MeshVpnService : VpnService() {
    private val running = AtomicBoolean(false)
    private val networkGenerationTracker = NetworkGenerationTracker()
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkCallbackRegistered = false
    @Volatile private var vpnSessionState = VpnConsentPolicy.recoverAfterProcessDeath()
    private val outputLock = Any()
    private var meshService: MeshForegroundService? = null
    private var bound = false
    private var tun: ParcelFileDescriptor? = null
    private var input: ParcelFileDescriptor.AutoCloseInputStream? = null
    private var output: ParcelFileDescriptor.AutoCloseOutputStream? = null
    private var reader: Thread? = null

    private val meshConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? MeshForegroundService.LocalBinder)?.service()
            if (service == null) {
                fail("Mesh service binding failed")
                return
            }
            meshService = service
            establishTunnel(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            fail("Mesh service disconnected; offline IP network stopped")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            vpnSessionState = VpnSessionState.STOPPED
            cleanup()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // A sticky/process-restored start must never recreate a user-consented VPN by itself.
        // Require both an explicit UI-originated start and the current Android VPN grant.
        if (intent?.action != ACTION_START ||
            !intent.getBooleanExtra(EXTRA_USER_CONSENTED, false) ||
            VpnService.prepare(this) != null) {
            vpnSessionState = VpnConsentPolicy.recoverAfterProcessDeath()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        vpnSessionState = VpnConsentPolicy.transition(vpnSessionState, VpnConsentEvent.GRANTED)
        if (vpnSessionState != VpnSessionState.ACTIVE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        registerNetworkMonitoring()
        try {
            if (!bound) {
                bound = bindService(
                    Intent(this, MeshForegroundService::class.java),
                    meshConnection,
                    Context.BIND_AUTO_CREATE
                )
                if (!bound) fail("Could not bind to the running MeshNet service")
            }
        } catch (error: Exception) {
            fail("Unable to start offline IP network: ${error.message}")
        }
        return START_NOT_STICKY
    }

    private fun registerNetworkMonitoring() {
        if (networkCallbackRegistered) return
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { networkGenerationTracker.onNetworkChanged() }
            override fun onLost(network: Network) { networkGenerationTracker.onNetworkChanged() }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                networkGenerationTracker.onNetworkChanged()
            }
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                networkGenerationTracker.onNetworkChanged()
            }
        }
        try {
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                callback
            )
            networkCallback = callback
            networkCallbackRegistered = true
            networkGenerationTracker.onNetworkChanged()
        } catch (_: Exception) {
            // Public DNS forwarding remains disabled unless network changes can be observed.
            networkCallback = null
            networkCallbackRegistered = false
        }
    }

    private fun unregisterNetworkMonitoring() {
        val callback = networkCallback
        networkCallback = null
        networkCallbackRegistered = false
        if (callback != null) {
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) }
        }
        networkGenerationTracker.onNetworkChanged()
    }

    private fun startAsForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MeshNet offline network", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        val notification = builder.setContentTitle("MeshNet offline network")
            .setContentText("Private IPv4 mesh is active; public Internet routing is unchanged")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun establishTunnel(service: MeshForegroundService) {
        if (!service.isRunning()) {
            fail("Start MeshNet radio mesh before enabling the offline IP network")
            return
        }
        val nodeId = service.localNodeIdValue()
        if (nodeId.isNullOrBlank()) {
            fail("Mesh device identity is not ready")
            return
        }
        val localIp = try {
            service.prepareIpOverlayAddress()
        } catch (error: Exception) {
            fail("Could not reserve a durable group IP address: ${error.message}")
            return
        }
        try {
            val descriptor = Builder()
                .setSession("MeshNet offline IPv4 mesh")
                .setMtu(TUN_MTU)
                .addAddress(localIp, 32)
                .addRoute(OVERLAY_NETWORK, OVERLAY_PREFIX)
                .addDnsServer(MeshIpPacketRouter.DNS_SERVICE_IP)
                .addSearchDomain("mesh")
                .establish() ?: throw IOException("Android did not establish the VPN interface")

            tun = descriptor
            // The TUN must be established first so Android recognizes this as an active VPN
            // before the systemExempted foreground-service type is requested.
            startAsForeground()
            input = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(descriptor.fileDescriptor))
            output = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(descriptor.fileDescriptor))
            service.setIpPacketListener(::writePacket)
            service.setIpDnsForwarder(::forwardDnsQuery)
            service.startIpOverlay(localIp)
            running.set(true)
            reader = Thread({ readPackets(service) }, "meshnet-ip-tun-reader").apply {
                isDaemon = true
                start()
            }
        } catch (error: Exception) {
            fail("Offline IP interface failed: ${error.message}")
        }
    }

    /**
     * Forward non-mesh DNS lookups only through a validated physical Network. Raw DNS is
     * deliberately disabled while Android Private DNS is active: sending port-53 traffic
     * would silently bypass the user's configured encrypted resolver. A single TCP retry
     * is allowed only for UDP timeout or a valid truncated response, on the same Network
     * and resolver address.
     */
    private fun forwardDnsQuery(query: ByteArray): ByteArray? {
        if (query.size !in 17..MAX_DNS_QUERY_BYTES || !networkCallbackRegistered) return null
        val capturedGeneration = networkGenerationTracker.current()
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val physicalNetwork = connectivity.allNetworks.firstOrNull { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            capabilities != null &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } ?: return null
        val linkProperties = connectivity.getLinkProperties(physicalNetwork) ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && linkProperties.isPrivateDnsActive) return null
        val dnsServer = linkProperties.dnsServers.firstOrNull() ?: return null
        if (!isCurrentDnsBinding(connectivity, physicalNetwork, dnsServer, capturedGeneration)) return null

        val udpResult = try {
            DatagramSocket().use { socket ->
                if (!protect(socket)) return null
                physicalNetwork.bindSocket(socket)
                socket.soTimeout = DNS_TIMEOUT_MS
                socket.connect(InetSocketAddress(dnsServer, DNS_PORT))
                socket.send(DatagramPacket(query, query.size))
                val buffer = ByteArray(MAX_DNS_RESPONSE_BYTES)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                response.data.copyOf(response.length)
            }
        } catch (_: SocketTimeoutException) {
            null // One TCP retry is permitted for a transport timeout.
        } catch (_: IOException) {
            return null // Do not switch resolvers or transports for arbitrary I/O failures.
        } catch (_: SecurityException) {
            return null
        }

        if (!isCurrentDnsBinding(connectivity, physicalNetwork, dnsServer, capturedGeneration)) return null
        val outcome = when {
            udpResult == null -> DnsOutcome.TIMEOUT
            !MeshDnsWire.isMatchingResponse(query, udpResult) -> return null
            MeshDnsWire.isTruncated(udpResult) -> DnsOutcome.TRUNCATED
            else -> return udpResult
        }
        if (!DnsFallbackPolicy.mayTryTcp(outcome)) return null
        return forwardDnsTcp(query, physicalNetwork, dnsServer, capturedGeneration, connectivity)
    }

    private fun isCurrentDnsBinding(
        connectivity: ConnectivityManager,
        network: android.net.Network,
        dnsServer: java.net.InetAddress,
        capturedGeneration: Long
    ): Boolean {
        if (!networkGenerationTracker.isCurrent(capturedGeneration) || !networkCallbackRegistered) return false
        if (network !in connectivity.allNetworks) return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return false
        val properties = connectivity.getLinkProperties(network) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && properties.isPrivateDnsActive) return false
        return dnsServer in properties.dnsServers
    }

    private fun forwardDnsTcp(
        query: ByteArray,
        network: android.net.Network,
        dnsServer: java.net.InetAddress,
        capturedGeneration: Long,
        connectivity: ConnectivityManager
    ): ByteArray? = try {
        Socket().use { socket ->
            if (!protect(socket)) return null
            network.bindSocket(socket)
            socket.connect(InetSocketAddress(dnsServer, DNS_PORT), DNS_TIMEOUT_MS)
            socket.soTimeout = DNS_TIMEOUT_MS
            val output = DataOutputStream(socket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()
            val input = DataInputStream(socket.getInputStream())
            val responseLength = input.readUnsignedShort()
            if (responseLength !in 17..MAX_DNS_RESPONSE_BYTES) return null
            val response = ByteArray(responseLength)
            input.readFully(response)
            if (MeshDnsWire.isMatchingResponse(query, response) && !MeshDnsWire.isTruncated(response) &&
                isCurrentDnsBinding(connectivity, network, dnsServer, capturedGeneration)) {
                response
            } else null
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun readPackets(service: MeshForegroundService) {
        val stream = input ?: return
        val buffer = ByteArray(MeshIpPacketRouter.MAX_PACKET_BYTES)
        val dropReporter = MeshVpnPacketDropReporter(
            nowMillis = SystemClock::elapsedRealtime,
            onReport = { droppedPackets ->
                service.reportExternalEvent(
                    "Offline IP overlay: $droppedPackets outgoing packet(s) were not fully accepted by the mesh; delivery is not confirmed. Check the route and retry the transfer."
                )
            }
        )
        try {
            while (running.get()) {
                // Capture the active group router before blocking on the TUN read. A packet
                // read during a group switch must not be retried through the next group's router.
                val admissionSession = service.createIpPacketAdmissionSession()
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                if (admissionSession == null) {
                    dropReporter.recordDrop()
                    continue
                }
                val packet = buffer.copyOf(count)
                MeshVpnPacketAdmission.submit(
                    trySend = { admissionSession.send(packet) },
                    awaitCapacity = { timeoutMillis, shouldContinue ->
                        admissionSession.awaitCapacity(timeoutMillis, shouldContinue)
                    },
                    isActive = { running.get() },
                    nowMillis = SystemClock::elapsedRealtime,
                    timeoutMillis = TUN_QUEUE_BACKPRESSURE_TIMEOUT_MS,
                    onDrop = { dropReporter.recordDrop() }
                )
            }
        } catch (_: IOException) {
            if (running.get()) fail("Offline IP tunnel read failed")
        }
    }

    private fun writePacket(packet: ByteArray): Boolean {
        var failure: String? = null
        val accepted = try {
            synchronized(outputLock) {
                val stream = output
                if (stream == null) {
                    failure = "Offline IP tunnel output stream is unavailable"
                    false
                } else {
                    try {
                        stream.write(packet)
                        stream.flush()
                        true
                    } catch (_: IOException) {
                        failure = "Offline IP tunnel delivery failed"
                        false
                    }
                }
            }
        } catch (_: RuntimeException) {
            failure = "Offline IP tunnel delivery failed"
            false
        }
        if (!accepted && running.get()) fail(failure ?: "Offline IP tunnel delivery failed")
        return accepted
    }

    private fun fail(message: String) {
        meshService?.let { service ->
            runCatching { service.setIpPacketListener(null) }
            runCatching { service.setIpDnsForwarder(null) }
            runCatching { service.stopIpOverlay() }
        }
        meshService?.reportExternalEvent(message)
        cleanup()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup() {
        running.set(false)
        unregisterNetworkMonitoring()
        meshService?.let { service ->
            runCatching { service.setIpPacketListener(null) }
            runCatching { service.setIpDnsForwarder(null) }
            runCatching { service.stopIpOverlay() }
        }
        meshService = null
        runCatching { input?.close() }
        synchronized(outputLock) {
            runCatching { output?.close() }
            output = null
        }
        runCatching { tun?.close() }
        input = null
        tun = null
        reader?.interrupt()
        reader = null
        if (bound) {
            runCatching { unbindService(meshConnection) }
            bound = false
        }
    }

    override fun onRevoke() {
        vpnSessionState = VpnConsentPolicy.transition(vpnSessionState, VpnConsentEvent.REVOKED)
        cleanup()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (vpnSessionState == VpnSessionState.ACTIVE) {
            vpnSessionState = VpnConsentPolicy.transition(vpnSessionState, VpnConsentEvent.PROCESS_DIED)
        }
        cleanup()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.meshnet.app.action.START_OFFLINE_IP"
        const val ACTION_STOP = "com.meshnet.app.action.STOP_OFFLINE_IP"
        const val EXTRA_USER_CONSENTED = "offline_ip_user_consented"
        private const val CHANNEL_ID = "meshnet_offline_ip"
        private const val NOTIFICATION_ID = 4217
        private const val TUN_MTU = 1500
        private const val OVERLAY_NETWORK = "100.64.0.0"
        private const val OVERLAY_PREFIX = 10
        private const val DNS_PORT = 53
        private const val DNS_TIMEOUT_MS = 750
        private const val MAX_DNS_QUERY_BYTES = 1_472
        private const val MAX_DNS_RESPONSE_BYTES = 4_096
    }
}
