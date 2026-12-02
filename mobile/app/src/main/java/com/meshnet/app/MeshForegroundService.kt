package com.meshnet.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.meshnet.app.roadmap.AndroidGroupDeliveryRuntime
import com.meshnet.app.roadmap.V7CapabilityAnnouncement
import com.meshnet.app.roadmap.V7TransferChunker
import com.meshnet.app.roadmap.V7TransferKind
import com.meshnet.app.roadmap.FilePermission
import com.meshnet.app.roadmap.AuthenticatedRouteAdvertisementCodec
import com.meshnet.app.roadmap.AuthenticatedRouteControlPlane
import com.meshnet.app.roadmap.RouteSequenceWatermarkStore
import com.meshnet.app.roadmap.StorageQuota
import com.meshnet.app.roadmap.QuotaExpiryAndBackup
import com.meshnet.app.roadmap.SearchRequest
import com.meshnet.app.roadmap.AuthorizedSearch
import com.meshnet.app.roadmap.ServiceLifecyclePolicy
import com.meshnet.app.roadmap.ServiceSessionState

class MeshForegroundService : Service() {
    inner class LocalBinder : Binder() {
        fun service(): MeshForegroundService = this@MeshForegroundService
    }

    private val binder = LocalBinder()
    @Volatile private var serviceSessionState = ServiceSessionState.STOPPED
    private val peerRegistry = MeshPeerRegistry()
    private val linkQualityRegistry = MeshLinkQualityRegistry()
    private val routeRegistry = MeshRouteRegistry(linkQualityRegistry::score)
    private var transport: MeshBleTransport? = null
    private var wifiTransport: MeshWifiDirectTransport? = null
    private var wifiAwareTransport: MeshWifiAwareTransport? = null
    private var wifiLanTransport: MeshWifiLanTransport? = null
    private var localHotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var localHotspotSsid: String? = null
    private var localHotspotPassphrase: String? = null
    private var localHotspotReadyListener: ((String, String) -> Unit)? = null
    private var localHotspotStarting = false
    private var localHotspotGeneration = 0L
    private var router: MeshRouter? = null
    private var groupMembershipStore: MeshGroupMembershipStore? = null
    private var membershipSync: MeshMembershipSyncProtocol? = null
    private var localMembershipJoin: MeshMembershipEvent? = null
    private var fileTransfer: MeshFileTransfer? = null
    @Volatile private var ipPacketRouter: MeshIpPacketRouter? = null
    private var ipAddressLeaseStore: com.meshnet.app.roadmap.AddressLeaseStore? = null
    private var ipAddressLease: com.meshnet.app.roadmap.AddressLease? = null
    @Volatile private var ipPacketListener: ((ByteArray) -> Boolean)? = null
    private var ipDnsForwarder: ((ByteArray) -> ByteArray?)? = null
    private var offlinePortalServer: MeshOfflinePortalServer? = null
    private lateinit var offlineLibrary: MeshOfflineLibrary
    private val activeLibraryResponses = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingOfflineDownloadIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var liveVoiceCall: MeshLiveVoiceCall? = null
    private lateinit var outbox: MeshQueueStore
    /** Durable v7 stores are available to the reviewed v7 path; v6 Router remains unchanged. */
    private var roadmapDeliveryRuntime: AndroidGroupDeliveryRuntime? = null
    private var groupPolicyJournal: com.meshnet.app.roadmap.SignedGroupPolicyJournal? = null
    /** Local owner-signature-verified device approval cache; control-plane membership remains authoritative. */
    private var deviceTrustRuntime: AndroidDeviceTrustRuntime? = null
    private var privateFileAccessRuntime: AndroidPrivateFileAccessRuntime? = null
    private var authenticatedRouteControl: AuthenticatedRouteControlPlane? = null
    private lateinit var routeControlPreferences: SharedPreferences
    @Volatile private var lastRouteAdvertisementAt = 0L
    @Volatile private var lastCapabilityPreviewAt = 0L
    @Volatile private var capabilityInventoryJson = "{}"
    @Volatile private var capabilityInventoryUpdatedAt = 0L
    private lateinit var secretStore: MeshSecretStore
    private lateinit var offlineWallet: MeshOfflineWalletStore
    private val e2eeExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "meshnet-e2ee-control").apply { isDaemon = true }
    }
    /** Signed control-plane governance has its own queue so proposal/vote I/O never blocks E2EE ratchets. */
    private val governanceExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "meshnet-governance-control").apply { isDaemon = true }
    }
    private val governanceOperationInFlight = AtomicBoolean(false)
    @Volatile private var governanceOperation = "IDLE"
    @Volatile private var governanceStatusRaw = JSONObject()
        .put("available", false).put("reason", "not_refreshed").put("proposals", JSONArray()).toString()
    private val gatewayOperationInFlight = AtomicBoolean(false)
    @Volatile private var gatewayOperation = "IDLE"
    @Volatile private var internetGatewayStatusRaw = JSONObject()
        .put("available", false).put("reason", "not_configured").toString()
    private val settlementLookupInFlight = AtomicBoolean(false)
    @Volatile private var settlementLookupOperation = "IDLE"
    @Volatile private var settlementLookupRaw = JSONObject()
        .put("available", false).put("reason", "not_queried").toString()
    private val e2eeMaintenanceInFlight = AtomicBoolean(false)
    private val e2eeLastMaintenanceAt = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var e2eeStateLabel = "DISABLED"
    @Volatile private var e2eeStateDetail = "E2EE is off until explicitly enabled for this group"
    @Volatile private var e2eeCoordinator: MeshE2eeCoordinator? = null
    private lateinit var walletEnvelopePreferences: SharedPreferences
    @Volatile private var storesInitialized = false
    private data class PendingOfflineWalletEnvelope(
        val count: Int,
        val prefix: String,
        val chunks: MutableMap<Int, String>,
        val createdAt: Long
    )
    private val pendingOfflinePayments = linkedMapOf<String, PendingOfflineWalletEnvelope>()
    private var listener: ((String) -> Unit)? = null
    private var nodeId: String = "unknown"
    private var deviceIdentity: MeshDeviceIdentity? = null
    private var replayFrames: List<ByteArray> = emptyList()
    private var replayIndex = 0
    private var replayActive = false
    private var lastWalletRetryAt = 0L
    private var wifiDirectFallbackAttempted = false
    private val ipAnnouncementHandler = Handler(Looper.getMainLooper())
    private val ipAnnouncementTicker = object : Runnable {
        override fun run() {
            if (router == null || ipPacketRouter == null) return
            // Each active node refreshes only its own record. Peer discovery queries are
            // sent on startup/connection, not every interval, to avoid periodic mesh-wide floods.
            announceIpAddress()
            ipAnnouncementHandler.postDelayed(this, IP_ADDRESS_ANNOUNCE_INTERVAL_MS)
        }
    }

    private val ipPacketRetryTicker = object : Runnable {
        override fun run() {
            val packetRouter = ipPacketRouter ?: return
            runCatching { packetRouter.tick() }
                .onFailure { emit("VPN packet retry tick failed: ${it.message}") }
            ipAnnouncementHandler.postDelayed(this, IP_PACKET_RETRY_TICK_MS)
        }
    }

    private val membershipSyncTicker = object : Runnable {
        override fun run() {
            val sync = membershipSync ?: return
            runCatching { sync.requestSync() }
            val retried = runCatching { sync.retryPending() }.getOrDefault(0)
            if (retried > 0) emit("Retried $retried incomplete membership sync page request(s)")
            publishCapabilityPreview()
            if (isExperimentalGroupDeliveryEnabled()) {
                val retriedGroups = runCatching { roadmapDeliveryRuntime?.dispatchPendingGroupMessages()?.messagesAttempted ?: 0 }.getOrDefault(0)
                if (retriedGroups > 0) emit("Retried $retriedGroups pending v7 group delivery dispatch(es)")
                runCatching { roadmapDeliveryRuntime?.retryPendingGroupReceipts() }
            }
            publishAuthenticatedRouteAdvertisements()
            scheduleE2eeMaintenance()
            ipAnnouncementHandler.postDelayed(this, MEMBERSHIP_SYNC_TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Keep Service creation fast. ACTION_START must enter foreground before opening
        // SQLite, decrypting saved credentials or re-hashing local-library files.
        createNotificationChannel()
    }

    /**
     * Opens durable stores only after an explicit mesh start has entered foreground, or
     * when the user explicitly requests credential/data removal. Build into local values
     * first so a failed constructor never leaves partially initialized lateinit fields.
     */
    @Synchronized
    private fun initializeLocalStores() {
        if (storesInitialized) return
        val initializedOutbox = MeshQueueStore(this)
        try {
            val initializedSecretStore = MeshSecretStore(this)
            val initializedOfflineWallet = MeshOfflineWalletStore(this)
            // Restore only the namespace identified by the locally encrypted saved credential.
            // If the Keystore is unavailable or no credential exists, expose an empty namespace.
            val savedGroupId = runCatching {
                initializedSecretStore.load()?.let { MeshCrypto(it.toCharArray()).groupId }
            }.getOrNull()
            val initializedLibrary = MeshOfflineLibrary(
                this, savedGroupId ?: MeshOfflineLibrary.UNASSIGNED_GROUP_ID
            )
            val pendingDownloads = initializedLibrary.items().filter { it.pending }.map { it.id }
            val initializedWalletPreferences =
                getSharedPreferences(WALLET_ENVELOPE_PREFERENCES, MODE_PRIVATE)

            outbox = initializedOutbox
            secretStore = initializedSecretStore
            offlineWallet = initializedOfflineWallet
            offlineLibrary = initializedLibrary
            walletEnvelopePreferences = initializedWalletPreferences
            pendingOfflineDownloadIds.clear()
            pendingOfflineDownloadIds.addAll(pendingDownloads)
            storesInitialized = true

            runCatching { restorePendingOfflinePayments() }.onFailure { error ->
                // Keep the validated in-memory restore and let later wallet activity retry persistence.
                android.util.Log.e(
                    "MeshForegroundService",
                    "Pending offline payment state could not be rewritten during startup",
                    error
                )
            }
        } catch (error: Exception) {
            runCatching { initializedOutbox.close() }
            throw error
        }
    }

    /**
     * Creates the signed server client using this installation's existing Keystore identity.
     * Callers must invoke its blocking methods from Dispatchers.IO / a worker thread.
     */
    @Synchronized
    internal fun createControlPlaneClient(baseUrl: String, enrollmentToken: String? = null): MeshControlPlaneClient {
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        nodeId = identity.nodeId
        return MeshControlPlaneClient(baseUrl, identity, enrollmentToken)
    }

    /**
     * Server-authoritative group proposals and immutable votes. Calls are queued on a dedicated
     * worker; the UI receives state through runtimeStatusJson and never blocks on network I/O.
     * Proposal text is stored by the control plane as a title plus SHA-256 commitment.
     */
    private fun activeSignedGroupControlPlane(): Pair<String, MeshControlPlaneClient> {
        check(isRunning()) { "Start the local mesh before using signed group governance" }
        val groupId = localMembershipJoin?.groupId
            ?: throw SecurityException("Join an active group before using signed group governance")
        requireActiveLocalMessageMember()
        val origin = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
            .getString(KEY_E2EE_CONTROL_PLANE_URL, null)
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Configure the HTTPS control-plane origin first")
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        nodeId = identity.nodeId
        return groupId to MeshControlPlaneClient(origin, identity)
    }

    /** Authoritative manager registry from the signed control plane, separate from the advisory journal. */
    fun groupManagerRecordsJson(): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.listManagerRecords(groupId)
    }

    /** Owner-authorized group roster. Membership here is backed by the control-plane's signed request identity. */
    fun authoritativeGroupMembersJson(): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        val ownerState = client.listManagerRecords(groupId)
        val members = client.listMembers(groupId).optJSONArray("members") ?: JSONArray()
        return JSONObject().put("available", true).put("groupId", groupId)
            .put("ownerDeviceId", ownerState.optString("ownerDeviceId"))
            .put("isOwner", ownerState.optBoolean("isOwner"))
            .put("members", members)
    }

    /** Server-derived identity grouping; unlinked devices remain separate roots. */
    fun sybilReadinessJson(): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.sybilReadiness(groupId)
    }

    /** Creates a 24-hour, single-use recovery verifier; the plaintext code is returned only once. */
    fun createDeviceRecoveryCode(): JSONObject {
        val (_, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val recovery = com.meshnet.app.roadmap.DeviceRecovery()
        val code = recovery.createOneTimeCode()
        val verifier = recovery.verifier(code)
        val encoder = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        val salt = Base64.encodeToString(verifier.salt, encoder)
        val derived = Base64.encodeToString(verifier.derivedHash, encoder)
        val recoveryId = UUID.randomUUID().toString().replace("-", "")
        val expiresAt = Math.addExact(System.currentTimeMillis(), 24L * 60L * 60L * 1000L)
        val canonical = listOf(
            "meshnet.device.recovery.grant.v1", identity.nodeId, recoveryId, salt, derived,
            verifier.iterations.toString(), expiresAt.toString()
        ).joinToString("\n").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.device.recovery.grant.v1", canonical)
        client.createDeviceRecoveryGrant(recoveryId, salt, derived, verifier.iterations, expiresAt, signature)
        emit("Single-use device recovery code created; only its verifier is stored by the control plane")
        return JSONObject().put("recoveryId", recoveryId).put("code", code)
            .put("expiresAt", expiresAt).put("singleUse", true)
            .put("groupMembershipRestored", false).put("displayOnce", true)
    }

    /** New or reset phones redeem recovery before they have an enrolled signed API identity. */
    fun redeemDeviceRecoveryCode(controlPlaneBaseUrl: String, recoveryId: String, code: String): JSONObject {
        require(recoveryId.matches(Regex("[A-Za-z0-9_-]{16,96}")) && code.length in 32..128) {
            "Invalid recovery ID or one-time code"
        }
        val client = createControlPlaneClient(controlPlaneBaseUrl)
        val result = client.redeemDeviceRecovery(recoveryId, code)
        emit("Device recovery completed; group membership must be re-approved separately")
        return result
    }

    fun listOwnedDevicesJson(): JSONObject {
        val (_, client) = activeSignedGroupControlPlane()
        return client.listOwnedDevices()
    }

    /** Links an independently enrolled device after the root device signs its actual public-key fingerprint. */
    fun approveOwnedDevice(deviceIdInput: String, fingerprintInput: String): JSONObject {
        val deviceId = deviceIdInput.trim()
        val fingerprint = fingerprintInput.trim().lowercase(java.util.Locale.ROOT)
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}")) &&
            fingerprint.matches(Regex("[a-f0-9]{64}"))) { "Invalid device ID or SHA-256 key fingerprint" }
        val (_, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val rows = client.listOwnedDevices().optJSONArray("devices") ?: JSONArray()
        val previous = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .firstOrNull { it.optString("deviceId") == deviceId }
        val generation = Math.addExact(previous?.optLong("generation", 0L) ?: 0L, 1L)
        val createdAt = System.currentTimeMillis()
        val canonical = listOf(
            "meshnet.owner-device-approval.v1", identity.nodeId, deviceId, fingerprint,
            generation.toString(), createdAt.toString()
        ).joinToString("\n").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.owner-device-approval.v1", canonical)
        val result = client.approveOwnedDevice(deviceId, fingerprint, generation, createdAt, signature)
        emit("Root-device owner signature recorded for linked device $deviceId")
        return result
    }

    fun revokeOwnedDevice(deviceIdInput: String): JSONObject {
        val deviceId = deviceIdInput.trim()
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid linked device ID" }
        val (_, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val preview = client.deviceRevocationPreview(deviceId)
        val recipientsJson = preview.optJSONArray("recipients") ?: JSONArray()
        val recipients = (0 until recipientsJson.length()).map { recipientsJson.getString(it) }.sorted()
        val generation = preview.optLong("generation", 0L)
        val createdAt = System.currentTimeMillis()
        val fingerprint = preview.optString("fingerprint")
        require(generation > 1L && fingerprint.matches(Regex("[a-f0-9]{64}"))) {
            "Control plane returned invalid device revocation metadata"
        }
        val canonical = buildString {
            append("meshnet-device-revocation-v1\n").append(deviceId).append('\n')
                .append(fingerprint).append('\n').append(generation).append('\n').append(createdAt).append('\n')
            recipients.forEach { append(it).append('\n') }
        }.toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet-device-revocation-v1", canonical)
        val eventId = UUID.randomUUID().toString().replace("-", "")
        val result = client.revokeOwnedDevice(deviceId, eventId, generation, createdAt, recipients, signature)
        deviceTrustRuntime?.forgetAfterControlPlaneRemoval(deviceId, true)
        emit("Signed global device revocation committed; recipient acknowledgements remain tracked by the control plane")
        return result
    }

    /** Verifies owner signatures locally before exposing queued revocations to the UI or acknowledging them. */
    fun pendingDeviceRevocationsJson(): JSONObject {
        val (_, client) = activeSignedGroupControlPlane()
        val remote = client.pendingDeviceRevocations().optJSONArray("events") ?: JSONArray()
        val verified = JSONArray()
        for (index in 0 until remote.length()) {
            val event = remote.optJSONObject(index) ?: continue
            val ownerId = event.optString("ownerDeviceId")
            val ownerKey = event.optString("ownerPublicKey")
            val targetId = event.optString("deviceId")
            val fingerprint = event.optString("fingerprint")
            val generation = event.optLong("generation", 0L)
            val createdAt = event.optLong("createdAt", 0L)
            val recipientsJson = event.optJSONArray("recipients") ?: JSONArray()
            val recipients = (0 until recipientsJson.length()).map { recipientsJson.getString(it) }.sorted()
            val signature = runCatching {
                Base64.decode(event.optString("signature"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrNull() ?: continue
            if (!targetId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
                !fingerprint.matches(Regex("[a-f0-9]{64}")) || generation <= 0L || createdAt <= 0L ||
                recipients.any { !it.matches(Regex("[A-Za-z0-9_-]{16,64}")) }) continue
            val canonical = buildString {
                append("meshnet-device-revocation-v1\n").append(targetId).append('\n')
                    .append(fingerprint).append('\n').append(generation).append('\n').append(createdAt).append('\n')
                recipients.forEach { append(it).append('\n') }
            }.toByteArray(Charsets.UTF_8)
            val valid = MeshDeviceIdentity.verifyDetachedBytes(
                ownerKey, ownerId, "meshnet-device-revocation-v1", canonical, signature
            )
            if (!valid) continue
            event.put("signatureVerified", true)
            verified.put(event)
            deviceTrustRuntime?.forgetAfterControlPlaneRemoval(targetId, true)
        }
        return JSONObject().put("available", true).put("events", verified)
    }

    fun acknowledgeDeviceRevocation(eventId: String): JSONObject {
        require(eventId.matches(Regex("[A-Za-z0-9_-]{16,96}"))) { "Invalid revocation event ID" }
        val (_, client) = activeSignedGroupControlPlane()
        val verifiedPending = pendingDeviceRevocationsJson().optJSONArray("events") ?: JSONArray()
        val verifiedEvent = (0 until verifiedPending.length()).mapNotNull { verifiedPending.optJSONObject(it) }
            .any { it.optString("eventId") == eventId && it.optBoolean("signatureVerified") }
        check(verifiedEvent) { "A revocation can be acknowledged only after its owner signature is verified locally" }
        return client.acknowledgeDeviceRevocation(eventId)
    }

    /** Returns owner-visible per-recipient ACK evidence; absence of an ACK is not proof of offline state. */
    fun ownedDeviceRevocationsJson(): JSONObject {
        val (_, client) = activeSignedGroupControlPlane()
        return client.ownedDeviceRevocations()
    }

    fun createSignedRelayOffer(maxBytes: Long, legalPolicyVersion: String): JSONObject {
        require(maxBytes in 1L..1_000_000_000_000L &&
            legalPolicyVersion.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "Invalid relay offer terms" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val offerId = UUID.randomUUID().toString().replace("-", "")
        val receiptId = UUID.randomUUID().toString().replace("-", "")
        val consentedAt = System.currentTimeMillis()
        val expiresAt = Math.addExact(consentedAt, 60L * 60L * 1000L)
        val canonical = listOf(
            "meshnet.relay.consent.v1", offerId, identity.nodeId, maxBytes.toString(),
            expiresAt.toString(), legalPolicyVersion, receiptId, consentedAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.relay.consent.v1", canonical)
        return client.createRelayOffer(groupId, offerId, maxBytes, expiresAt, legalPolicyVersion,
            receiptId, consentedAt, signature)
    }

    fun relayOffersJson(): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.listRelayOffers(groupId)
    }

    fun gatewayCapacitiesJson(): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.listGatewayCapacities(groupId)
    }

    fun withdrawSignedRelayOffer(offerIdInput: String): JSONObject {
        val offerId = offerIdInput.trim()
        require(offerId.matches(Regex("[A-Za-z0-9_-]{8,96}"))) { "Invalid relay offer ID" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val offers = client.listRelayOffers(groupId).optJSONArray("offers") ?: JSONArray()
        val offer = (0 until offers.length()).mapNotNull { offers.optJSONObject(it) }
            .firstOrNull { it.optString("offerId") == offerId }
            ?: throw IllegalArgumentException("Active relay offer was not found")
        val receiptId = offer.optString("consentReceiptId")
        val withdrawnAt = System.currentTimeMillis()
        val canonical = listOf(
            "meshnet.relay.consent.withdraw.v1", offerId, identity.nodeId, receiptId, withdrawnAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.relay.consent.withdraw.v1", canonical)
        return client.withdrawRelayOffer(groupId, offerId, receiptId, withdrawnAt, signature)
    }

    fun publishSignedGatewayCapacity(quotaBytes: Long): JSONObject {
        require(quotaBytes in 1L..1_000_000_000_000L) { "Gateway capacity must be positive and bounded" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val rows = client.listGatewayCapacities(groupId).optJSONArray("capacities") ?: JSONArray()
        val current = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .firstOrNull { it.optString("gatewayId") == identity.nodeId }
        val assigned = current?.optLong("assignedBytes", 0L) ?: 0L
        require(assigned <= quotaBytes) { "New quota cannot be lower than already reserved gateway bytes" }
        val issuedAt = System.currentTimeMillis()
        val expiresAt = Math.addExact(issuedAt, 10L * 60L * 1000L)
        val canonical = listOf(
            "meshnet.relay.gateway-capacity.v1", identity.nodeId, quotaBytes.toString(), assigned.toString(),
            issuedAt.toString(), expiresAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.relay.gateway-capacity.v1", canonical)
        return client.publishGatewayCapacity(groupId, quotaBytes, assigned, issuedAt, expiresAt, signature)
    }

    fun allocateSignedGatewayCapacity(transferId: String, totalBytes: Long): JSONObject {
        require(transferId.matches(Regex("[A-Za-z0-9_-]{8,96}")) && totalBytes > 0L) {
            "Invalid transfer ID or allocation byte count"
        }
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.allocateGatewayCapacity(groupId, transferId, totalBytes)
    }

    fun recordBilateralSettlementConsent(
        orderId: String, buyerDeviceId: String, providerDeviceId: String,
        amountBaseUnits: Long, evidenceHash: String
    ): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        require(identity.nodeId == buyerDeviceId || identity.nodeId == providerDeviceId) {
            "Only a buyer or provider device can sign settlement consent"
        }
        val createdAt = System.currentTimeMillis()
        val canonical = listOf(
            "meshnet.settlement.consent.v1", orderId, identity.nodeId,
            amountBaseUnits.toString(), evidenceHash, createdAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.settlement.consent.v1", canonical)
        return client.recordSettlementConsent(groupId, orderId, buyerDeviceId, providerDeviceId,
            amountBaseUnits, evidenceHash, createdAt, signature)
    }

    fun recordSignedReceiverUsage(
        sessionId: String, transferId: String, bytesAccepted: Long, bytesDelivered: Long
    ): JSONObject {
        require(sessionId.matches(Regex("[A-Za-z0-9_-]{16,64}")) &&
            transferId.matches(Regex("[A-Za-z0-9_-]{8,96}")) &&
            bytesAccepted >= 0L && bytesDelivered in 0L..bytesAccepted) { "Invalid receiver-usage receipt" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val canonical = listOf(
            "meshnet.receiver-usage.v1", transferId, identity.nodeId, bytesAccepted.toString(),
            bytesDelivered.toString(), sessionId
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.receiver-usage.v1", canonical)
        return client.recordReceiverUsage(groupId, sessionId, transferId, bytesAccepted, bytesDelivered, signature)
    }

    fun settlementReconciliationJson(orderId: String): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.settlementReconciliation(groupId, orderId)
    }

    fun settlementLedgerJson(orderId: String): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.settlementLedger(groupId, orderId)
    }

    fun uploadEncryptedDisputeEvidence(
        caseId: String, evidenceId: String, digest: String, ciphertextB64: String, visibleTo: List<String>
    ): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.createDisputeEvidence(groupId, caseId, evidenceId, digest, ciphertextB64, visibleTo)
    }

    fun accessEncryptedDisputeEvidence(
        caseId: String, evidenceId: String, expiresAt: Long
    ): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val canonical = listOf(
            "meshnet.dispute.evidence-acl.v1", evidenceId, identity.nodeId, expiresAt.toString(), caseId
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.dispute.evidence-acl.v1", canonical)
        return client.accessDisputeEvidence(groupId, caseId, evidenceId, expiresAt, signature)
    }

    fun submitSignedDisputeAppeal(caseId: String, appealId: String, evidenceId: String, digest: String): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val createdAt = System.currentTimeMillis()
        val canonical = listOf(
            "meshnet.dispute.appeal.v1", caseId, evidenceId, digest, identity.nodeId, createdAt.toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
        val signature = identity.signDetachedBytes("meshnet.dispute.appeal.v1", canonical)
        return client.submitDisputeAppeal(groupId, caseId, appealId, evidenceId, digest, createdAt, signature)
    }

    fun replaceTimedOutArbitrationRound(
        caseId: String, expectedGeneration: Long, proposalId: String,
        panel: List<String>, endsAtSeconds: Long
    ): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.replaceArbitrationRound(groupId, caseId, expectedGeneration, proposalId, panel, endsAtSeconds)
    }

    fun arbitrationRoundsJson(caseId: String): JSONObject {
        val (groupId, client) = activeSignedGroupControlPlane()
        return client.listArbitrationRounds(groupId, caseId)
    }

    /** Adds a device only through the owner-authenticated control-plane membership endpoint. */
    fun addAuthoritativeGroupMember(deviceIdInput: String, roleInput: String): JSONObject {
        val deviceId = deviceIdInput.trim()
        val role = roleInput.trim().lowercase(java.util.Locale.ROOT)
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid device ID" }
        require(role in setOf("member", "manager", "arbitrator")) { "Role must be member, manager or arbitrator" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val ownerAuthorityConfirmed = client.listManagerRecords(groupId).optBoolean("isOwner")
        check(ownerAuthorityConfirmed) {
            "Only the active group owner can approve a device into this group"
        }
        val result = client.addMember(groupId, deviceId, role)
        // Cache the exact enrolled public key only after the server confirms owner-authorized
        // membership. The cache is encrypted and group-scoped; it is not a replacement for
        // the control-plane's authoritative membership registry.
        val members = runCatching {
            client.listMembers(groupId).optJSONArray("members") ?: JSONArray()
        }.getOrNull()
        val publicKey = members?.let { rows ->
            (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .firstOrNull { it.optString("deviceId") == deviceId }?.optString("publicKey").orEmpty()
        }.orEmpty()
        val trustCached = publicKey.isNotBlank() &&
            deviceTrustRuntime?.recordOwnerApprovedMember(deviceId, publicKey, ownerAuthorityConfirmed) == true
        emit(if (trustCached) {
            "Owner-authorized group membership added and locally cached after owner-signature verification: $deviceId ($role)"
        } else {
            "Owner-authorized group membership added: $deviceId ($role); encrypted local device-trust cache could not be updated"
        })
        return result.put("localTrustCacheRecorded", trustCached)
    }

    /** Revokes group membership without globally revoking the device's enrollment. */
    fun revokeAuthoritativeGroupMember(deviceIdInput: String): JSONObject {
        val deviceId = deviceIdInput.trim()
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid device ID" }
        val (groupId, client) = activeSignedGroupControlPlane()
        val ownerAuthorityConfirmed = client.listManagerRecords(groupId).optBoolean("isOwner")
        check(ownerAuthorityConfirmed) {
            "Only the active group owner can revoke group membership"
        }
        val result = client.removeMember(groupId, deviceId)
        // The control plane remains authoritative. Drop only the local group-approval cache
        // row; do not label a group membership removal as device-global revocation.
        val localTrustCacheCleared = deviceTrustRuntime?.forgetAfterControlPlaneRemoval(
            deviceId, ownerAuthorityConfirmed
        ) == true
        emit(if (localTrustCacheCleared) {
            "Owner-authorized group membership revoked and local approval cache cleared: $deviceId"
        } else {
            "Owner-authorized group membership revoked: $deviceId; no local approval cache row required clearing"
        })
        return result.put("localTrustCacheCleared", localTrustCacheCleared)
    }

    /** Owner-signed manager lifecycle transition with local roadmap policy verification and server CAS. */
    fun transitionGroupManager(
        targetManagerIdInput: String,
        expectedGeneration: Long,
        actionInput: String,
        replacementManagerIdInput: String? = null
    ): JSONObject {
        val targetManagerId = targetManagerIdInput.trim()
        require(targetManagerId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid manager device ID" }
        val action = actionInput.trim().uppercase(java.util.Locale.ROOT)
        val replacementManagerId = replacementManagerIdInput?.trim()?.takeIf { it.isNotEmpty() }
        val canonicalAction = when (action) {
            "SUSPEND" -> {
                require(replacementManagerId == null) { "SUSPEND does not accept a replacement device" }
                "SUSPEND"
            }
            "REPLACE" -> {
                require(replacementManagerId != null && replacementManagerId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) {
                    "A valid replacement device ID is required"
                }
                "REPLACE:$replacementManagerId"
            }
            else -> throw IllegalArgumentException("Manager action must be SUSPEND or REPLACE")
        }
        val (groupId, client) = activeSignedGroupControlPlane()
        val records = client.listManagerRecords(groupId)
        check(records.optBoolean("isOwner")) { "Only the active group owner can change manager authority" }
        val rows = records.optJSONArray("managers") ?: JSONArray()
        val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .firstOrNull { it.optString("managerDeviceId") == targetManagerId }
            ?: throw IllegalArgumentException("Manager record was not found")
        check(row.optString("membershipState") == "ACTIVE") { "Manager device is not an active group member" }
        val generation = row.optLong("generation", -1L)
        require(generation == expectedGeneration && generation >= 0L) { "Manager generation changed; refresh the registry" }
        // The control plane serializes Unix seconds; the local manager policy uses milliseconds.
        val suspendedAt = if (row.isNull("suspendedAt")) null else {
            row.optLong("suspendedAt").takeIf { it > 0L }?.let { Math.multiplyExact(it, 1_000L) }
        }
        val current = com.meshnet.app.roadmap.ManagerRecord(
            managerId = targetManagerId,
            generation = generation,
            active = row.optString("state") == "ACTIVE",
            suspendedAt = suspendedAt
        )
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val now = System.currentTimeMillis()
        val authorization = com.meshnet.app.roadmap.ManagerTransitionAuthorization.create(
            identity, targetManagerId, generation, canonicalAction, now
        )
        val verifier = com.meshnet.app.roadmap.ManagerTransitionVerifier { signed, payload ->
            MeshDeviceIdentity.verifyDetachedBytes(
                identity.publicKey, identity.nodeId,
                com.meshnet.app.roadmap.ManagerTransitionAuthorization.DOMAIN,
                payload, signed.signature
            )
        }
        val policyDecision = if (canonicalAction == "SUSPEND") {
            com.meshnet.app.roadmap.ManagerSuspensionAndReplacement.suspend(current, now, authorization, verifier)
        } else {
            com.meshnet.app.roadmap.ManagerSuspensionAndReplacement.replace(
                current, requireNotNull(replacementManagerId), now, authorization, verifier
            )
        }
        check(policyDecision != null) { "Manager lifecycle policy rejected the signed transition" }
        val result = client.transitionManager(groupId, targetManagerId, authorization)
        emit("Owner-signed manager transition ${canonicalAction.substringBefore(':')} committed for $targetManagerId")
        return result
    }

    /** Enqueue blocking signed control-plane work without stranding UI busy flags during shutdown. */
    private fun enqueueControlPlaneOperation(operation: String, action: () -> Unit): Boolean {
        return try {
            governanceExecutor.execute(action)
            true
        } catch (rejected: java.util.concurrent.RejectedExecutionException) {
            when (operation) {
                "REFRESH", "CREATE_PROPOSAL", "CREATE_ARBITRATION", "CAST_VOTE" -> {
                    governanceOperation = "IDLE"
                    governanceOperationInFlight.set(false)
                    governanceStatusRaw = JSONObject().put("available", false)
                        .put("reason", "control_plane_executor_unavailable")
                        .put("proposals", JSONArray()).toString()
                }
                "CONFIGURE_QUOTA", "REQUEST_CREDENTIALS" -> {
                    gatewayOperation = "IDLE"
                    gatewayOperationInFlight.set(false)
                    val prior = runCatching { JSONObject(internetGatewayStatusRaw) }.getOrNull() ?: JSONObject()
                    prior.put("available", false).put("reason", "control_plane_executor_unavailable")
                    internetGatewayStatusRaw = prior.toString()
                }
                else -> Unit
            }
            emit("Control-plane operation $operation could not be queued because the worker is stopping")
            false
        }
    }

    fun controlPlaneGovernanceStatusJson(): JSONObject = runCatching {
        JSONObject(governanceStatusRaw)
            .put("busy", governanceOperationInFlight.get())
            .put("operation", governanceOperation)
    }.getOrElse {
        JSONObject().put("available", false).put("reason", "status_unreadable")
            .put("proposals", JSONArray()).put("busy", governanceOperationInFlight.get())
            .put("operation", governanceOperation)
    }

    fun refreshAuthoritativeProposals(): Boolean {
        if (!governanceOperationInFlight.compareAndSet(false, true)) return false
        governanceOperation = "REFRESH"
        return enqueueControlPlaneOperation("REFRESH") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                val response = client.listProposals(groupId)
                val proposals = response.optJSONArray("proposals") ?: JSONArray()
                governanceStatusRaw = JSONObject().put("available", true).put("reason", JSONObject.NULL)
                    .put("groupId", groupId).put("updatedAt", System.currentTimeMillis() / 1000L)
                    .put("proposals", proposals).toString()
                emit("Loaded ${proposals.length()} authoritative control-plane proposal(s)")
            } catch (error: Exception) {
                governanceStatusRaw = JSONObject().put("available", false)
                    .put("reason", error.message?.take(240) ?: "control_plane_unavailable")
                    .put("proposals", JSONArray()).toString()
                emit("Authoritative proposal refresh failed: ${error.message?.take(160) ?: "control plane unavailable"}")
            } finally {
                governanceOperation = "IDLE"
                governanceOperationInFlight.set(false)
                emit("Signed group governance state updated")
            }
        }
    }

    fun createAuthoritativeProposal(titleInput: String, durationHours: Int): Boolean {
        val title = titleInput.trim()
        if (title.isEmpty() || title.length > 180 || durationHours !in 1..720) return false
        if (!governanceOperationInFlight.compareAndSet(false, true)) return false
        governanceOperation = "CREATE_PROPOSAL"
        return enqueueControlPlaneOperation("CREATE_PROPOSAL") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                val payloadHash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(title.toByteArray(Charsets.UTF_8)).joinToString("") {
                        "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff)
                    }
                val proposalId = UUID.randomUUID().toString().replace("-", "")
                val endsAt = Math.addExact(System.currentTimeMillis() / 1000L, durationHours.toLong() * 3600L)
                client.createProposal(groupId, proposalId, "GOVERNANCE", title, payloadHash, endsAt)
                val proposals = client.listProposals(groupId).optJSONArray("proposals") ?: JSONArray()
                governanceStatusRaw = JSONObject().put("available", true).put("reason", JSONObject.NULL)
                    .put("groupId", groupId).put("updatedAt", System.currentTimeMillis() / 1000L)
                    .put("proposals", proposals).toString()
                emit("Signed governance proposal created: $proposalId")
            } catch (error: Exception) {
                governanceStatusRaw = JSONObject().put("available", false)
                    .put("reason", error.message?.take(240) ?: "proposal_creation_failed")
                    .put("proposals", JSONArray()).toString()
                emit("Could not create signed proposal: ${error.message?.take(160) ?: "control plane unavailable"}")
            } finally {
                governanceOperation = "IDLE"
                governanceOperationInFlight.set(false)
                emit("Signed group governance state updated")
            }
        }
    }

    /**
     * Creates an authoritative arbitration vote with an odd, frozen panel selected only from
     * ACTIVE owner/manager/arbitrator records. The caller supplies the case-party IDs so they are
     * excluded; this does not claim an independent conflict-of-interest registry exists.
     */
    fun createAuthoritativeArbitrationProposal(
        titleInput: String,
        durationHours: Int,
        casePartyIdsInput: String
    ): Boolean {
        val title = titleInput.trim()
        if (title.isEmpty() || title.length > 180 || durationHours !in 1..720) return false
        if (!governanceOperationInFlight.compareAndSet(false, true)) return false
        governanceOperation = "CREATE_ARBITRATION"
        return enqueueControlPlaneOperation("CREATE_ARBITRATION") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                val parties = casePartyIdsInput.split(',', ';', '\n')
                    .map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                require(parties.all { it.matches(Regex("[A-Za-z0-9_-]{16,64}")) }) {
                    "Case-party IDs must be valid device IDs"
                }
                val roster = client.listMembers(groupId).optJSONArray("members") ?: JSONArray()
                val rosterRoles = linkedMapOf<String, String>()
                val candidates = (0 until roster.length()).mapNotNull { index ->
                    roster.optJSONObject(index)?.let { row ->
                        val id = row.optString("deviceId")
                        val role = row.optString("role")
                        if (id.matches(Regex("[A-Za-z0-9_-]{16,64}")) && role in setOf("owner", "manager", "arbitrator")) {
                            rosterRoles[id] = role
                            com.meshnet.app.roadmap.ArbitratorCandidate(
                                peerId = id, verified = true, suspended = false,
                                conflicts = emptySet(), reputation = 0
                            )
                        } else null
                    }
                }
                val callerId = deviceIdentity?.nodeId ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }.nodeId
                require(callerId !in parties) { "The proposal author is listed as a case party and cannot serve on the panel" }
                val eligibleCount = candidates.count { it.peerId !in parties && it.peerId in rosterRoles }
                val panelSize = minOf(21, eligibleCount).let { if (it % 2 == 0) it - 1 else it }
                val panel = com.meshnet.app.roadmap.ArbitratorEligibilityAndSelection.selectFromOwnerRoster(
                    candidates = candidates,
                    parties = parties,
                    panelSize = panelSize,
                    requiredVoter = callerId,
                    registry = com.meshnet.app.roadmap.ArbitratorRegistryVerifier { peerId ->
                        rosterRoles[peerId] in setOf("owner", "manager", "arbitrator")
                    }
                )
                require(panel.size == panelSize && panelSize in 3..21 && panelSize % 2 == 1) {
                    "At least three ACTIVE eligible non-party devices are required; the proposer must be on the panel"
                }
                val payloadHash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(title.toByteArray(Charsets.UTF_8)).joinToString("") {
                        "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff)
                    }
                val proposalId = UUID.randomUUID().toString().replace("-", "")
                val endsAt = Math.addExact(System.currentTimeMillis() / 1000L, durationHours.toLong() * 3600L)
                client.createProposal(groupId, proposalId, "ARBITRATION", title, payloadHash, endsAt,
                    arbitrationPanel = panel)
                val proposals = client.listProposals(groupId).optJSONArray("proposals") ?: JSONArray()
                governanceStatusRaw = JSONObject().put("available", true).put("reason", JSONObject.NULL)
                    .put("groupId", groupId).put("updatedAt", System.currentTimeMillis() / 1000L)
                    .put("proposals", proposals).toString()
                emit("Authoritative arbitration proposal created with ${panel.size}-device frozen panel: $proposalId")
            } catch (error: Exception) {
                governanceStatusRaw = JSONObject().put("available", false)
                    .put("reason", error.message?.take(240) ?: "arbitration_creation_failed")
                    .put("proposals", JSONArray()).toString()
                emit("Could not create signed arbitration proposal: ${error.message?.take(160) ?: "control plane unavailable"}")
            } finally {
                governanceOperation = "IDLE"
                governanceOperationInFlight.set(false)
                emit("Signed arbitration state updated")
            }
        }
    }

    fun castAuthoritativeVote(proposalIdInput: String, choiceInput: String): Boolean {
        val proposalId = proposalIdInput.trim()
        val choice = choiceInput.trim().uppercase(java.util.Locale.ROOT)
        if (!proposalId.matches(Regex("[A-Za-z0-9_-]{8,96}")) || choice !in setOf("YES", "NO", "ABSTAIN")) return false
        if (!governanceOperationInFlight.compareAndSet(false, true)) return false
        governanceOperation = "CAST_VOTE"
        return enqueueControlPlaneOperation("CAST_VOTE") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                client.vote(groupId, proposalId, choice)
                val proposals = client.listProposals(groupId).optJSONArray("proposals") ?: JSONArray()
                governanceStatusRaw = JSONObject().put("available", true).put("reason", JSONObject.NULL)
                    .put("groupId", groupId).put("updatedAt", System.currentTimeMillis() / 1000L)
                    .put("proposals", proposals).toString()
                emit("Signed $choice vote recorded for proposal $proposalId")
            } catch (error: Exception) {
                governanceStatusRaw = JSONObject().put("available", false)
                    .put("reason", error.message?.take(240) ?: "vote_submission_failed")
                    .put("proposals", JSONArray()).toString()
                emit("Could not record signed vote: ${error.message?.take(160) ?: "control plane unavailable"}")
            } finally {
                governanceOperation = "IDLE"
                governanceOperationInFlight.set(false)
                emit("Signed group governance state updated")
            }
        }
    }


    /** Owner-authorized group quota configuration for the restricted HTTP CONNECT gateway. */
    fun configureInternetGateway(enabled: Boolean, dailyQuotaBytes: Long): Boolean {
        if (dailyQuotaBytes !in 0L..1_000_000_000_000L ||
            (enabled && dailyQuotaBytes < 1_048_576L)) return false
        if (!gatewayOperationInFlight.compareAndSet(false, true)) return false
        gatewayOperation = "CONFIGURE_QUOTA"
        return enqueueControlPlaneOperation("CONFIGURE_QUOTA") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                val result = client.configureInternetGateway(groupId, enabled, dailyQuotaBytes)
                // Any quota or enablement change invalidates an earlier unclaimed bearer token.
                // A session already claimed by the gateway drains only within its reserved byte cap.
                internetGatewayStatusRaw = JSONObject().put("available", true)
                    .put("reason", JSONObject.NULL).put("groupId", groupId)
                    .put("enabled", enabled).put("dailyQuotaBytes", dailyQuotaBytes)
                    .put("committedBytes", result.optLong("committedBytes", 0L))
                    .put("reservedBytes", result.optLong("reservedBytes", 0L))
                    .put("revokedUnclaimedSessions", result.optInt("revokedUnclaimedSessions", 0))
                    .put("inUseSessionsDrain", result.optBoolean("inUseSessionsDrain", true))
                    .put("credentialsExpired", true).toString()
                emit("Group internet gateway quota updated by the control plane")
            } catch (error: Exception) {
                // A rejected policy change leaves the backend policy and any old, still-valid token
                // unchanged. Preserve that token in memory instead of silently stranding its reservation.
                val prior = runCatching { JSONObject(internetGatewayStatusRaw) }.getOrNull() ?: JSONObject()
                prior.put("available", false)
                    .put("reason", error.message?.take(240) ?: "gateway_configuration_failed")
                internetGatewayStatusRaw = prior.toString()
                emit("Could not configure group gateway: ${error.message?.take(160) ?: "control plane unavailable"}")
            } finally {
                gatewayOperation = "IDLE"
                gatewayOperationInFlight.set(false)
                emit("Internet gateway configuration state updated")
            }
        }
    }

    /** Requests one short-lived, single-use proxy session. Bearer credentials exist only in memory. */
    fun requestInternetGatewayCredentials(): Boolean {
        if (!gatewayOperationInFlight.compareAndSet(false, true)) return false
        gatewayOperation = "REQUEST_CREDENTIALS"
        return enqueueControlPlaneOperation("REQUEST_CREDENTIALS") {
            try {
                val (groupId, client) = activeSignedGroupControlPlane()
                val response = client.internetGatewayCredentials(groupId)
                val proxy = response.optString("proxy").trim()
                val token = response.optString("token").trim()
                val expiresAt = response.optLong("expiresAt", 0L)
                val maxBytes = response.optLong("maxBytes", 0L)
                val protocol = response.optString("protocol").trim()
                val endpoint = proxy.split(":", limit = 2)
                val port = endpoint.getOrNull(1)?.toIntOrNull() ?: 0
                require(endpoint.size == 2 && endpoint[0].matches(Regex("(?=.{1,253}$)[A-Za-z0-9.-]+")) &&
                    port in 1..65535 && token.length in 32..4096 &&
                    expiresAt > System.currentTimeMillis() / 1000L && maxBytes > 0L &&
                    protocol.contains("HTTP CONNECT", ignoreCase = true) &&
                    protocol.contains("TCP 80/443", ignoreCase = true)) {
                    "Control-plane returned invalid or unsupported gateway credentials"
                }
                internetGatewayStatusRaw = JSONObject().put("available", true).put("reason", JSONObject.NULL)
                    .put("groupId", groupId).put("proxy", proxy).put("token", token)
                    .put("expiresAt", expiresAt).put("maxBytes", maxBytes)
                    .put("protocol", protocol).put("credentialsExpired", false).toString()
                emit("Short-lived restricted gateway credentials issued; bearer token is held in memory only")
            } catch (error: Exception) {
                // A failed issuance does not revoke a previously issued token; keep it only if
                // its expiry has not elapsed. The status projection removes it on expiry.
                val prior = runCatching { JSONObject(internetGatewayStatusRaw) }.getOrNull() ?: JSONObject()
                val stillValid = prior.optString("token").isNotBlank() &&
                    prior.optLong("expiresAt", 0L) > System.currentTimeMillis() / 1000L
                if (!stillValid) {
                    prior.remove("token")
                    prior.put("credentialsExpired", true)
                }
                prior.put("available", false)
                    .put("reason", error.message?.take(240) ?: "gateway_credentials_unavailable")
                internetGatewayStatusRaw = prior.toString()
                emit("Could not obtain gateway credentials: ${error.message?.take(160) ?: "gateway unavailable"}")
            } finally {
                gatewayOperation = "IDLE"
                gatewayOperationInFlight.set(false)
                emit("Internet gateway session state updated")
            }
        }
    }

    fun internetGatewayStatusJson(): JSONObject = runCatching {
        val status = JSONObject(internetGatewayStatusRaw)
        val expiresAt = status.optLong("expiresAt", 0L)
        if (expiresAt > 0L && expiresAt <= System.currentTimeMillis() / 1000L) {
            status.remove("token")
            status.put("credentialsExpired", true)
            status.put("reason", "single_use_token_expired")
            internetGatewayStatusRaw = status.toString()
        }
        status.put("busy", gatewayOperationInFlight.get()).put("operation", gatewayOperation)
    }.getOrElse {
        JSONObject().put("available", false).put("reason", "status_unreadable")
            .put("credentialsExpired", true).put("busy", gatewayOperationInFlight.get())
    }

    /** Read-only lookup of a finalized escrow event indexed by the optional Solana watcher. */
    fun lookupFinalizedSettlement(orderPdaInput: String): Boolean {
        val orderPda = orderPdaInput.trim()
        if (!orderPda.matches(Regex("[1-9A-HJ-NP-Za-km-z]{32,44}"))) return false
        if (!settlementLookupInFlight.compareAndSet(false, true)) return false
        settlementLookupOperation = "LOOKUP_FINALIZED_EVENT"
        settlementLookupRaw = JSONObject().put("available", false)
            .put("reason", "query_pending").put("orderPda", orderPda).toString()
        try {
            governanceExecutor.execute {
                try {
                    val (_, client) = activeSignedGroupControlPlane()
                    val record = client.settlementStatus(orderPda)
                    settlementLookupRaw = JSONObject().put("available", true)
                        .put("reason", JSONObject.NULL).put("queriedAt", System.currentTimeMillis() / 1000L)
                        .put("orderPda", orderPda).put("record", record).toString()
                    emit("Read-only finalized escrow event loaded for order $orderPda")
                } catch (error: Exception) {
                    settlementLookupRaw = JSONObject().put("available", false)
                        .put("reason", error.message?.take(240) ?: "settlement_not_indexed")
                        .put("orderPda", orderPda).put("queriedAt", System.currentTimeMillis() / 1000L)
                        .toString()
                    emit("Finalized escrow lookup unavailable: ${error.message?.take(160) ?: "not indexed"}")
                } finally {
                    settlementLookupOperation = "IDLE"
                    settlementLookupInFlight.set(false)
                    emit("Settlement lookup state updated")
                }
            }
        } catch (rejected: java.util.concurrent.RejectedExecutionException) {
            settlementLookupOperation = "IDLE"
            settlementLookupInFlight.set(false)
            settlementLookupRaw = JSONObject().put("available", false)
                .put("reason", "control_plane_executor_unavailable").put("orderPda", orderPda).toString()
            emit("Settlement lookup could not be queued because the control-plane worker is stopping")
            return false
        }
        return true
    }

    fun settlementLookupStatusJson(): JSONObject = runCatching {
        JSONObject(settlementLookupRaw)
            .put("busy", settlementLookupInFlight.get())
            .put("operation", settlementLookupOperation)
    }.getOrElse {
        JSONObject().put("available", false).put("reason", "status_unreadable")
            .put("busy", settlementLookupInFlight.get())
    }

    /** Persist a public HTTPS origin only; credentials, paths and query strings are forbidden. */
    fun configureE2eeControlPlane(baseUrl: String): Boolean {
        val normalized = baseUrl.trim().trimEnd('/')
        val valid = runCatching {
            val url = URL(normalized)
            url.protocol == "https" && !url.host.isNullOrBlank() && url.userInfo == null &&
                (url.path.isNullOrEmpty() || url.path == "/") && url.query == null && url.ref == null
        }.getOrDefault(false)
        if (!valid) throw IllegalArgumentException("E2EE control-plane URL must be an HTTPS origin without credentials or path")
        val saved = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_E2EE_CONTROL_PLANE_URL, normalized).commit()
        if (saved) {
            e2eeStateLabel = "CONFIGURED"
            e2eeStateDetail = "Control-plane origin saved; E2EE remains off until every group device is ready"
            emit("E2EE control-plane origin configured")
        }
        return saved
    }

    fun e2eeStatusJson(): JSONObject {
        val groupId = localMembershipJoin?.groupId
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        val enabled = groupId != null && prefs.getBoolean(e2eeEnabledKey(groupId), false)
        return JSONObject()
            .put("configured", !prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null).isNullOrBlank())
            .put("controlPlaneUrl", prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, "") ?: "")
            .put("enabled", enabled)
            .put("groupId", groupId ?: JSONObject.NULL)
            .put("state", if (enabled) e2eeStateLabel else "DISABLED")
            .put("detail", e2eeStateDetail)
            .put("nativeProvider", "vodozemac-0.11.2")
    }

    /**
     * Explicit per-device opt-in for the global overlay. It never enables E2EE implicitly and
     * never creates a plaintext fallback: all bridge sends use the existing Olm/Megolm coordinator.
     */
    fun setGlobalBridgeEnabled(enabled: Boolean): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        if (enabled && (!isRunning() || !e2eeEnabled(groupId) ||
                getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
                    .getString(KEY_E2EE_CONTROL_PLANE_URL, null).isNullOrBlank())) return false
        val saved = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE).edit()
            .putBoolean(globalBridgeEnabledKey(groupId), enabled).commit()
        if (!saved) return false
        emit(if (enabled) {
            "Global mesh bridge enabled; only E2EE-protected frames and signed route records may use the HTTPS relay"
        } else {
            "Global mesh bridge disabled locally; already queued encrypted relay events remain protected and paused"
        })
        if (enabled) {
            publishAuthenticatedRouteAdvertisements(force = true)
            scheduleE2eeMaintenance()
        }
        return true
    }

    fun globalBridgeStatusJson(): JSONObject {
        val groupId = localMembershipJoin?.groupId
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        val optedIn = groupId != null && prefs.getBoolean(globalBridgeEnabledKey(groupId), false)
        val enabled = optedIn && groupId != null && e2eeEnabled(groupId)
        val ready = enabled && e2eeStateLabel == "ENABLED" && router != null
        val pending = groupId?.let { runCatching { outbox.globalBridgePendingCount(it) }.getOrDefault(0) } ?: 0
        val detail = when {
            !optedIn -> "Off; enable explicitly on each device that should bridge global traffic"
            !e2eeEnabled(groupId.orEmpty()) -> "Paused because group E2EE is disabled"
            !isRunning() -> "Waiting for the local mesh service to start"
            e2eeStateLabel != "ENABLED" -> "Waiting for every ACTIVE group device to complete E2EE setup"
            else -> "Ready over the configured HTTPS control plane; local BLE, Wi-Fi Direct and Wi-Fi Aware remain independent"
        }
        return JSONObject()
            .put("optedIn", optedIn)
            .put("enabled", enabled)
            .put("ready", ready)
            .put("pendingCount", pending)
            .put("detail", detail)
    }

    private fun globalBridgeEnabledKey(groupId: String): String = "global_bridge_enabled:$groupId"

    private fun globalBridgeEnabled(groupId: String): Boolean =
        getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE).getBoolean(globalBridgeEnabledKey(groupId), false) &&
            e2eeEnabled(groupId)

    private fun globalBridgeMessageId(groupId: String, payloadIdentity: String, targetDeviceId: String?): String {
        val material = "$groupId|$payloadIdentity|${targetDeviceId ?: "GROUP"}".toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(material)
        return "gb_" + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Queues one authenticated local frame in the global overlay; no ephemeral/media frames are bridged. */
    private fun queueGlobalBridgeFrame(frameBytes: ByteArray, targetDeviceId: String? = null): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        if (!globalBridgeEnabled(groupId)) return false
        val frame = runCatching { MeshFrame.decode(frameBytes) }.getOrNull() ?: return false
        if (frame.kind != MeshFrame.KIND_MESSAGE && frame.kind != MeshFrame.KIND_ACK) return false
        if (targetDeviceId != null && (!targetDeviceId.matches(Regex("[A-Za-z0-9_-]{16,32}")) || targetDeviceId == nodeId)) return false
        val now = System.currentTimeMillis()
        if (targetDeviceId == null && outbox.hasGlobalBridgeSeen(groupId, frame.id, now)) return true
        val payload = runCatching { MeshGlobalBridgeCodec.encodeFrame(groupId, nodeId, frameBytes, now) }.getOrNull() ?: return false
        val queued = outbox.enqueueGlobalBridgeMessage(
            messageId = globalBridgeMessageId(groupId, frame.id, targetDeviceId),
            groupId = groupId,
            targetDeviceId = targetDeviceId,
            payloadType = MeshGlobalBridgeCodec.FRAME,
            payload = payload,
            expiresAt = now + GLOBAL_BRIDGE_MESSAGE_TTL_MS,
            now = now
        )
        if (queued) outbox.markGlobalBridgeSeen(groupId, frame.id, now, now + GLOBAL_BRIDGE_MESSAGE_TTL_MS)
        return queued
    }

    private fun queueGlobalBridgeRoute(groupId: String, encodedRoute: String, expiresAt: Long, now: Long): Boolean {
        if (!globalBridgeEnabled(groupId) || expiresAt <= now) return false
        val payload = runCatching { MeshGlobalBridgeCodec.encodeRoute(groupId, nodeId, encodedRoute, now) }.getOrNull() ?: return false
        val queueExpiry = minOf(expiresAt, now + GLOBAL_BRIDGE_MESSAGE_TTL_MS)
        return outbox.enqueueGlobalBridgeMessage(
            messageId = globalBridgeMessageId(groupId, encodedRoute, null),
            groupId = groupId,
            targetDeviceId = null,
            payloadType = MeshGlobalBridgeCodec.ROUTE,
            payload = payload,
            expiresAt = queueExpiry,
            now = now
        )
    }

    /** Consumes only envelopes whose authenticated E2EE sender matches the embedded publisher. */
    private fun processGlobalBridgeInbox(coordinator: MeshE2eeCoordinator, groupId: String) {
        val bridgeEnabled = globalBridgeEnabled(groupId)
        val inbox = coordinator.pendingInbox(groupId)
        for (index in 0 until inbox.length()) {
            val item = inbox.optJSONObject(index) ?: continue
            if (item.optString("type") !in setOf("DIRECT_MESSAGE", "GROUP_MESSAGE")) continue
            val encoded = item.optString("plaintextBase64Url")
            val sequence = item.optLong("sequence", 0L)
            val sender = item.optString("senderDeviceId")
            if (encoded.isBlank() || sequence <= 0L || !sender.matches(Regex("[A-Za-z0-9_-]{16,32}"))) continue
            val activeMembers = runCatching { requireActiveLocalMessageMember() }.getOrNull() ?: continue
            if (sender !in activeMembers) {
                emit("Ignored global bridge event from a device that is no longer ACTIVE: $sender")
                coordinator.acknowledgeInboxEvent(groupId, sequence)
                continue
            }
            val raw = runCatching {
                Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrNull() ?: continue
            val isBridgeEnvelope = runCatching {
                JSONObject(raw.toString(Charsets.UTF_8)).optString("kind") == MeshGlobalBridgeCodec.ENVELOPE_KIND
            }.getOrDefault(false)
            if (!isBridgeEnvelope) continue
            // Group E2EE events reach every ACTIVE member. A device that did not opt into
            // bridging must consume (not display or indefinitely retain) bridge envelopes
            // without dispatching them into its local radio mesh.
            if (!bridgeEnabled || router == null) {
                coordinator.acknowledgeInboxEvent(groupId, sequence)
                continue
            }
            val envelope = MeshGlobalBridgeCodec.decode(raw, groupId, sender)
            if (envelope == null) {
                emit("Rejected malformed or mismatched global bridge envelope from $sender")
                coordinator.acknowledgeInboxEvent(groupId, sequence)
                continue
            }
            when (envelope.payloadType) {
                MeshGlobalBridgeCodec.FRAME -> {
                    val frame = runCatching { MeshFrame.decode(envelope.payload) }.getOrNull()
                    if (frame == null) {
                        emit("Rejected malformed global bridge frame from $sender")
                        coordinator.acknowledgeInboxEvent(groupId, sequence)
                        continue
                    }
                    val activeRouter = router ?: run {
                        coordinator.acknowledgeInboxEvent(groupId, sequence)
                        continue
                    }
                    val now = System.currentTimeMillis()
                    val result = MeshGlobalBridgeInboxGate.consume(
                        isSeen = { outbox.hasGlobalBridgeSeen(groupId, frame.id, now) },
                        dispatch = { activeRouter.receive(envelope.payload, "GLOBAL/$sender") },
                        markSeen = {
                            outbox.markGlobalBridgeSeen(
                                groupId, frame.id, now, now + GLOBAL_BRIDGE_MESSAGE_TTL_MS
                            )
                        },
                        acknowledge = { coordinator.acknowledgeInboxEvent(groupId, sequence) }
                    )
                    if (result == MeshGlobalBridgeInboxGate.Result.RETRY_LATER) {
                        emit("Global bridge frame ${frame.id} remains pending; durable dispatch/replay state needs retry")
                    }
                }
                MeshGlobalBridgeCodec.ROUTE -> {
                    val routePayload = envelope.payload.toString(Charsets.UTF_8)
                    acceptAuthenticatedRouteAdvertisement(sender, routePayload, "GLOBAL/$sender")
                    coordinator.acknowledgeInboxEvent(groupId, sequence)
                }
            }
        }
    }

    /** Transfers the bounded local spool into the E2EE coordinator's protected FIFO outbox. */
    private fun flushGlobalBridgeQueue(client: MeshControlPlaneClient, coordinator: MeshE2eeCoordinator, groupId: String) {
        if (!globalBridgeEnabled(groupId) || e2eeStateLabel != "ENABLED") return
        val pending = outbox.pendingGlobalBridgeMessages(groupId, limit = 24)
        for (message in pending) {
            val now = System.currentTimeMillis()
            if (message.expiresAt <= now) {
                outbox.completeGlobalBridgeMessage(message.messageId)
                continue
            }
            val retryDelay = minOf(5L * 60L * 1000L, 5_000L * (1L shl message.attempts.coerceIn(0, 6)))
            if (message.lastAttemptAt != null && now - message.lastAttemptAt < retryDelay) continue
            try {
                if (message.targetDeviceId != null) {
                    coordinator.sendToDevice(client, groupId, message.targetDeviceId, message.payload)
                } else {
                    coordinator.sendGroupMessage(client, groupId, message.payload)
                }
                // The coordinator atomically saved ciphertext, ratchet state and retry ID before returning.
                outbox.completeGlobalBridgeMessage(message.messageId)
            } catch (error: Exception) {
                outbox.noteGlobalBridgeAttempt(message.messageId)
                emit("Global bridge send deferred safely: ${error.message?.take(160) ?: "E2EE is not ready"}")
                break
            }
        }
    }

    /** Return the one process-local coordinator used by all UI and maintenance operations. */
    @Synchronized
    private fun e2eeCoordinatorFor(identity: MeshDeviceIdentity): MeshE2eeCoordinator =
        e2eeCoordinator ?: MeshE2eeCoordinator(applicationContext, identity).also { e2eeCoordinator = it }

    /** Serialize Forget with every operation on the current coordinator, then detach that generation. */
    @Synchronized
    private fun clearE2eeStateForForget() {
        try {
            val current = e2eeCoordinator
            if (current != null) current.clearAllState()
            else MeshE2eeStateStore(applicationContext).clearAll()
        } finally {
            e2eeCoordinator = null
        }
    }

    /** Enrollment and group-key distribution are asynchronous; the feature is never enabled on partial setup. */
    fun setGroupE2eeEnabled(enabled: Boolean): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        val identity = deviceIdentity ?: return false
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        if (!enabled) {
            val saved = prefs.edit().putBoolean(e2eeEnabledKey(groupId), false).commit()
            if (saved) {
                e2eeStateLabel = "DISABLED"
                e2eeStateDetail = "E2EE disabled locally; this does not delete existing cryptographic history"
                emit("Group E2EE disabled locally; no automatic downgrade was applied to already queued ciphertext")
            }
            return saved
        }
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null)?.takeIf { it.isNotBlank() } ?: return false
        if (!isRunning()) return false
        if (!e2eeMaintenanceInFlight.compareAndSet(false, true)) return false
        check(prefs.edit().putBoolean(e2eeEnabledKey(groupId), true).commit()) {
            "Could not persist the local E2EE opt-in"
        }
        e2eeStateLabel = "PREPARING"
        e2eeStateDetail = "Local opt-in saved; publishing signed Olm identity and waiting for every ACTIVE member"
        emit("Group E2EE opt-in saved. This device will publish its keys and wait until all ACTIVE members are ready")
        // Capture the coordinator generation when the user opts in, before this task can
        // wait in the executor queue. A later Forget then fences this stale queued operation.
        val coordinator = e2eeCoordinatorFor(identity)
        e2eeExecutor.execute {
            try {
                val client = MeshControlPlaneClient(baseUrl, identity)
                coordinator.initializeAndPublishPrekeys(client, allowActivationAfterForget = true)
                val readiness = client.e2eeReadiness(groupId)
                val ready = readiness.optInt("readyCount", 0)
                val total = readiness.optInt("memberCount", 0)
                if (readiness.optBoolean("allReady", false) && total >= 2) {
                    coordinator.ensureGroupEpochCurrent(client, groupId)
                    e2eeStateLabel = "ENABLED"
                    e2eeStateDetail = "All $total ACTIVE devices have signed identities and usable one-time prekeys; sender epoch is current"
                    emit("E2EE cryptographic setup is ready for all $total ACTIVE devices")
                } else {
                    e2eeStateLabel = "WAITING_FOR_MEMBERS"
                    e2eeStateDetail = "$ready/$total ACTIVE devices are ready; this opt-in remains saved and setup will retry automatically"
                    emit("E2EE is waiting for remaining group devices; no legacy or plaintext fallback is enabled")
                }
                coordinator.flushOutbox(client)
                runCatching { coordinator.syncGroupEvents(client, groupId) }
            } catch (error: LinkageError) {
                e2eeStateLabel = "NATIVE_UNAVAILABLE"
                e2eeStateDetail = error.message?.take(240) ?: "The Olm/Megolm native provider is not installed for this ABI"
                emit("E2EE remains opted in but unavailable; the native provider must be built for this device: $e2eeStateDetail")
            } catch (error: Exception) {
                // Keep the user's local opt-in. Maintenance retries safely; sends still fail closed
                // until every peer is ready and this device has a roster-bound outbound epoch.
                e2eeStateLabel = "DEGRADED"
                e2eeStateDetail = error.message?.take(240) ?: "E2EE setup will retry safely"
                emit("E2EE remains opted in but unavailable until setup recovers: $e2eeStateDetail")
            } finally {
                e2eeMaintenanceInFlight.set(false)
            }
        }
        return true
    }

    fun sendE2eeGroupMessage(message: String): Boolean = sendE2eeGroupMessageWithId(message).isNotBlank()

    /** Returns the stable control-plane message ID so the author can later edit/delete it. */
    fun sendE2eeGroupMessageWithId(message: String, expiresInSeconds: Long = 0L): String {
        val groupId = localMembershipJoin?.groupId ?: throw SecurityException("Join an active group before using E2EE")
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        check(prefs.getBoolean(e2eeEnabledKey(groupId), false)) { "Group E2EE is not enabled; refusing an implicit plaintext or legacy-protocol fallback" }
        require(message.isNotBlank() && message.toByteArray(Charsets.UTF_8).size <= 16_384) { "Encrypted group message must be 1..16384 UTF-8 bytes" }
        val identity = deviceIdentity ?: throw SecurityException("Device identity is unavailable")
        requireActiveLocalMessageMember()
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null) ?: throw IllegalStateException("E2EE control plane is not configured")
        val client = MeshControlPlaneClient(baseUrl, identity)
        val coordinator = e2eeCoordinatorFor(identity)
        require(expiresInSeconds == 0L || expiresInSeconds in 60L..(30L * 24L * 60L * 60L)) {
            "Message expiry must be 0 (never) or between one minute and 30 days"
        }
        val expiresAt = if (expiresInSeconds == 0L) null else
            Math.addExact(System.currentTimeMillis() / 1000L, expiresInSeconds)
        val result = coordinator.sendGroupMessage(client, groupId, message.toByteArray(Charsets.UTF_8), expiresAt)
        val messageId = result.getString("messageId")
        emit(if (result.optBoolean("queuedForRetry")) "E2EE group message $messageId encrypted and saved in the protected outbox" else "E2EE group message $messageId encrypted and accepted by the relay")
        return messageId
    }

    fun mutateE2eeGroupMessage(messageIdInput: String, kindInput: String, replacementText: String? = null): Boolean {
        val messageId = messageIdInput.trim()
        val kind = runCatching {
            com.meshnet.app.roadmap.MessageMutationKind.valueOf(kindInput.trim().uppercase(java.util.Locale.ROOT))
        }.getOrNull() ?: return false
        if (!messageId.matches(Regex("[A-Za-z0-9_-]{8,96}")) ||
            (kind == com.meshnet.app.roadmap.MessageMutationKind.EDIT && replacementText.isNullOrBlank()) ||
            (kind == com.meshnet.app.roadmap.MessageMutationKind.DELETE && replacementText != null)) return false
        val (groupId, client) = activeSignedGroupControlPlane()
        check(e2eeEnabled(groupId)) { "Group E2EE must be enabled to mutate encrypted messages" }
        val identity = deviceIdentity ?: throw SecurityException("Device identity is unavailable")
        val coordinator = e2eeCoordinatorFor(identity)
        val bytes = replacementText?.toByteArray(Charsets.UTF_8)
        val result = coordinator.mutateGroupMessage(client, groupId, messageId, kind, bytes)
        emit("E2EE message $messageId ${kind.name.lowercase(java.util.Locale.ROOT)} committed at revision ${result.optLong("revision")}")
        return true
    }

    fun ownedE2eeGroupMessagesJson(): JSONArray {
        val groupId = localMembershipJoin?.groupId ?: return JSONArray()
        if (!e2eeEnabled(groupId)) return JSONArray()
        val identity = deviceIdentity ?: return JSONArray()
        val coordinator = e2eeCoordinatorFor(identity)
        return coordinator.ownedGroupMessages(groupId)
    }

    /**
     * Encrypts a private file payload into one independently keyed envelope per ACTIVE,
     * key-verified recipient. The content keys are delivered over the authenticated Olm
     * direct channel and remain in each recipient's protected E2EE state vault.
     * The returned envelopes are consumed by the private MeshFileTransfer path; the caller
     * must not send their ciphertext bytes through the public/plain file-transfer mode.
     */
    fun encryptPrivateContentForRecipients(
        fileId: String,
        content: ByteArray,
        recipientNodeIds: Collection<String>
    ): List<com.meshnet.app.roadmap.PrivateContentEnvelope>? {
        val groupId = localMembershipJoin?.groupId ?: return null
        if (!e2eeEnabled(groupId) || !isRunning() ||
            !com.meshnet.app.roadmap.RoadmapPrimitives.isSha256(fileId) ||
            content.isEmpty() || content.size > PRIVATE_CONTENT_MAX_BYTES) return null
        val activeMembers = runCatching { requireActiveLocalMessageMember() }.getOrNull() ?: return null
        val ownerId = ensureLocalNodeId()
        if (ownerId !in activeMembers) return null
        val roster = runCatching { groupMembershipStore?.roster(groupId).orEmpty() }.getOrNull() ?: return null
        val selected = recipientNodeIds.distinct()
        if (selected.isEmpty() || selected.size != recipientNodeIds.size) return null
        val recipients = selected.map { recipientId ->
            val member = roster.singleOrNull { it.memberId == recipientId && it.status == "ACTIVE" } ?: return null
            if (!MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, recipientId)) return null
            com.meshnet.app.roadmap.PrivateContentRecipient(
                recipientId,
                com.meshnet.app.roadmap.RoadmapPrimitives.sha256(member.publicKey.toByteArray(Charsets.UTF_8))
            )
        }
        val identity = deviceIdentity ?: return null
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val coordinator = e2eeCoordinatorFor(identity)
        val localFingerprint = com.meshnet.app.roadmap.RoadmapPrimitives.sha256(identity.publicKey.toByteArray(Charsets.UTF_8))
        val protector = MeshE2eePrivateContentKeyProtector(
            groupId, ownerId, localFingerprint, coordinator, MeshControlPlaneClient(baseUrl, identity)
        )
        return com.meshnet.app.roadmap.PrivateContentEncryption(protector)
            .encryptForAuthorizedRecipients(content, groupId, fileId, ownerId, recipients)
    }

    /** Decrypts only an envelope addressed to this device identity and current group. */
    fun decryptPrivateContentEnvelope(
        envelope: com.meshnet.app.roadmap.PrivateContentEnvelope
    ): ByteArray? {
        val groupId = localMembershipJoin?.groupId ?: return null
        if (!e2eeEnabled(groupId) || envelope.groupId != groupId || envelope.recipientId != nodeId) return null
        val activeMembers = runCatching { requireActiveLocalMessageMember() }.getOrNull() ?: return null
        if (nodeId !in activeMembers) return null
        val access = privateFileAccessRuntime ?: return null
        if (!access.authorize(envelope.fileId, envelope.ownerId, FilePermission.READ) ||
            !access.authorize(envelope.fileId, envelope.ownerId, FilePermission.DOWNLOAD)) return null
        val identity = deviceIdentity ?: return null
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val coordinator = e2eeCoordinatorFor(identity)
        val localFingerprint = com.meshnet.app.roadmap.RoadmapPrimitives.sha256(identity.publicKey.toByteArray(Charsets.UTF_8))
        val protector = MeshE2eePrivateContentKeyProtector(
            groupId, nodeId, localFingerprint, coordinator, MeshControlPlaneClient(baseUrl, identity)
        )
        return com.meshnet.app.roadmap.PrivateContentEncryption(protector).decryptForRecipient(
            envelope, nodeId, localFingerprint
        )
    }

    fun sendE2eeDirectMessage(destinationDeviceId: String, message: String): Boolean {
        val groupId = localMembershipJoin?.groupId ?: throw SecurityException("Join an active group before using E2EE")
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        check(prefs.getBoolean(e2eeEnabledKey(groupId), false)) { "Group E2EE is not enabled" }
        require(destinationDeviceId.matches(Regex("[A-Za-z0-9_-]{16,64}")) && destinationDeviceId != nodeId)
        require(message.isNotBlank() && message.toByteArray(Charsets.UTF_8).size <= 16_384)
        val identity = deviceIdentity ?: throw SecurityException("Device identity is unavailable")
        require(destinationDeviceId in requireActiveLocalMessageMember()) { "Recipient is not an ACTIVE member of this group" }
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null) ?: throw IllegalStateException("E2EE control plane is not configured")
        val coordinator = e2eeCoordinatorFor(identity)
        val result = coordinator.sendToDevice(MeshControlPlaneClient(baseUrl, identity), groupId, destinationDeviceId, message.toByteArray(Charsets.UTF_8))
        emit(if (result.optBoolean("queuedForRetry")) "E2EE direct message encrypted and saved for retry" else "E2EE direct message encrypted and relayed")
        return true
    }

    fun e2eeInboxJson(): JSONArray {
        val groupId = localMembershipJoin?.groupId ?: return JSONArray()
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        if (!prefs.getBoolean(e2eeEnabledKey(groupId), false)) return JSONArray()
        val identity = deviceIdentity ?: return JSONArray()
        val coordinator = e2eeCoordinatorFor(identity)
        val source = coordinator.pendingInbox(groupId)
        val result = JSONArray()
        for (index in 0 until source.length()) {
            val row = source.getJSONObject(index)
            val item = JSONObject(row.toString())
            val encoded = item.optString("plaintextBase64Url")
            if (encoded.isNotBlank()) {
                val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                item.put("plaintext", bytes.toString(Charsets.UTF_8))
                item.remove("plaintextBase64Url")
            }
            result.put(item)
        }
        return result
    }

    fun acknowledgeE2eeInboxEvent(sequence: Long): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        val identity = deviceIdentity ?: return false
        val coordinator = e2eeCoordinatorFor(identity)
        coordinator.acknowledgeInboxEvent(groupId, sequence)
        return true
    }

    private fun e2eeEnabled(groupId: String): Boolean =
        getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE).getBoolean(e2eeEnabledKey(groupId), false)

    private fun e2eeEnabledKey(groupId: String): String = "enabled:$groupId"

    private fun scheduleE2eeMaintenance() {
        val groupId = localMembershipJoin?.groupId ?: return
        if (!e2eeEnabled(groupId) || !e2eeMaintenanceInFlight.compareAndSet(false, true)) return
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = e2eeLastMaintenanceAt.get()
        if (now - previous < E2EE_MAINTENANCE_INTERVAL_MS) {
            e2eeMaintenanceInFlight.set(false)
            return
        }
        e2eeLastMaintenanceAt.set(now)
        val prefs = getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE)
        val baseUrl = prefs.getString(KEY_E2EE_CONTROL_PLANE_URL, null) ?: run { e2eeMaintenanceInFlight.set(false); return }
        val identity = deviceIdentity ?: run { e2eeMaintenanceInFlight.set(false); return }
        e2eeExecutor.execute {
            try {
                val client = MeshControlPlaneClient(baseUrl, identity)
                val coordinator = e2eeCoordinatorFor(identity)
                coordinator.initializeAndPublishPrekeys(client)
                val readiness = client.e2eeReadiness(groupId)
                if (readiness.optBoolean("allReady", false) && readiness.optInt("memberCount", 0) >= 2) {
                    coordinator.ensureGroupEpochCurrent(client, groupId)
                    e2eeStateLabel = "ENABLED"
                    e2eeStateDetail = "All ACTIVE devices are ready; Megolm sender epoch matches the current roster"
                } else {
                    e2eeStateLabel = "WAITING_FOR_MEMBERS"
                    e2eeStateDetail = "${readiness.optInt("readyCount", 0)}/${readiness.optInt("memberCount", 0)} ACTIVE devices have signed prekeys; waiting without protocol downgrade"
                }
                coordinator.flushOutbox(client)
                processGlobalBridgeInbox(coordinator, groupId)
                val received = coordinator.syncGroupEvents(client, groupId)
                processGlobalBridgeInbox(coordinator, groupId)
                flushGlobalBridgeQueue(client, coordinator, groupId)
                if (received.length() > 0) emit("Received ${received.length()} encrypted E2EE event(s)")
            } catch (error: LinkageError) {
                e2eeStateLabel = "NATIVE_UNAVAILABLE"
                e2eeStateDetail = error.message?.take(200) ?: "The Olm/Megolm native provider is unavailable"
                emit("E2EE sync is paused safely until the native provider is installed: $e2eeStateDetail")
            } catch (error: Exception) {
                e2eeStateLabel = "DEGRADED"
                e2eeStateDetail = error.message?.take(200) ?: "E2EE sync failed"
                emit("E2EE sync paused safely: $e2eeStateDetail")
            } finally {
                e2eeMaintenanceInFlight.set(false)
            }
        }
    }

    /**
     * Fetches short-lived TURN ICE configuration from the authenticated control plane.
     * This performs network I/O; call it from Dispatchers.IO, then construct the call on the UI flow.
     */
    @Synchronized
    internal fun fetchTurnIceServers(baseUrl: String, groupId: String): List<MeshWebRtcVideoCall.IceServerConfig> {
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        nodeId = identity.nodeId
        val response = MeshControlPlaneClient(baseUrl, identity).turnCredentials(groupId)
        val entries = response.optJSONArray("iceServers") ?: throw IllegalStateException("TURN response has no ICE servers")
        return (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            val urlsJson = item.optJSONArray("urls")
            val urls = if (urlsJson != null) {
                (0 until urlsJson.length()).map { urlsJson.getString(it) }
            } else {
                listOf(item.getString("urls"))
            }
            MeshWebRtcVideoCall.IceServerConfig(
                urls = urls,
                username = item.optString("username").takeIf { it.isNotBlank() },
                credential = item.optString("credential").takeIf { it.isNotBlank() },
            )
        }.also { require(it.isNotEmpty()) { "TURN returned an empty ICE server list" } }
    }

    /** Creates the media/signalling session after permissions and the short-lived ICE config are ready. */
    @Synchronized
    internal fun createOneToOneVideoCall(
        baseUrl: String,
        groupId: String,
        roomId: String,
        isCaller: Boolean,
        iceServers: List<MeshWebRtcVideoCall.IceServerConfig>,
        listener: MeshOneToOneVideoCall.Listener,
    ): MeshOneToOneVideoCall {
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        nodeId = identity.nodeId
        return MeshOneToOneVideoCall(this, baseUrl, identity, groupId, roomId, isCaller, iceServers, listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP || action == ACTION_FORGET_CREDENTIALS) {
            if (action == ACTION_FORGET_CREDENTIALS) {
                try {
                    initializeLocalStores()
                } catch (error: Exception) {
                    android.util.Log.e("MeshForegroundService", "Could not initialize stores for credential removal", error)
                    runCatching { emit("Credential removal could not initialize local storage; no data was cleared") }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }
            if (storesInitialized) stopMesh()
            if (action == ACTION_FORGET_CREDENTIALS) {
                // Attempt every local cleanup independently: a failing secure-preference
                // deletion must not prevent the queue or membership database from being erased.
                val e2eeStateCleared = runCatching {
                    // This durable generation fence blocks old coordinator instances from
                    // recreating private pickles/ratchets after the vault is deleted.
                    clearE2eeStateForForget()
                }.onFailure { emit("Could not clear encrypted Olm/Megolm account, session and inbox state: ${it.message}") }
                    .isSuccess
                val e2eePreferencesCleared = runCatching {
                    getSharedPreferences(E2EE_PREFERENCES, MODE_PRIVATE).edit().clear().commit()
                }.getOrDefault(false)
                e2eeStateLabel = "DISABLED"
                e2eeStateDetail = "E2EE state was explicitly forgotten on this device"
                val secretCleared = runCatching { secretStore.clear() }
                    .onFailure { emit("Could not clear saved group credentials: ${it.message}") }
                    .isSuccess
                val queueCleared = runCatching { outbox.clearAll() }
                    .onFailure { emit("Could not clear the local message/delivery queue: ${it.message}") }
                    .isSuccess
                val membershipCleared = clearAllMembershipData()
                val libraryCleared = runCatching { MeshOfflineLibrary.clearAllNamespaces(this) }
                    .onFailure { emit("Could not clear offline-library group namespaces: ${it.message}") }
                    .isSuccess
                val featurePreferencesCleared = runCatching {
                    getSharedPreferences("meshnet_group_delivery_preferences_v1", MODE_PRIVATE).edit().clear().commit()
                }.getOrDefault(false)
                offlineLibrary = MeshOfflineLibrary(this, MeshOfflineLibrary.UNASSIGNED_GROUP_ID)
                pendingOfflineDownloadIds.clear()
                emit(if (secretCleared && queueCleared && membershipCleared && libraryCleared &&
                    featurePreferencesCleared && e2eeStateCleared && e2eePreferencesCleared) {
                    "Saved group credentials, encrypted E2EE vault and keys, local message queue, delivery evidence, membership history and offline-library data deleted"
                } else {
                    "Credential forgetting is incomplete; see preceding errors and retry before reusing this device"
                })
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (action != ACTION_START) {
            android.util.Log.w("MeshForegroundService", "Ignoring start without explicit ACTION_START")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notificationChannelReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID) != null
        val userInitiated = intent?.getBooleanExtra(EXTRA_USER_INITIATED, false) == true
        if (!ServiceLifecyclePolicy.canStartForeground(notificationChannelReady, userInitiated)) {
            android.util.Log.w("MeshForegroundService", "Foreground mesh start requires a ready notification channel and an explicit user action")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Android starts the foreground-service deadline when the service is launched.
        // Promote immediately after validating explicit user intent, before any Keystore,
        // SQLite, membership cleanup or passphrase work can delay this main-thread callback.
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification("Preparing local mesh…"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification("Preparing local mesh…"))
            }
        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            android.util.Log.e("MeshForegroundService", "Could not enter foreground before mesh startup", error)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val supplied = intent?.getStringExtra(EXTRA_PASSPHRASE)?.takeIf { it.isNotBlank() }
        if (supplied != null && supplied.length < MeshCrypto.MIN_PASSPHRASE_LENGTH) {
            serviceSessionState = ServiceSessionState.STOPPED
            emit("Group passphrase must contain at least ${MeshCrypto.MIN_PASSPHRASE_LENGTH} characters; existing group data was not changed")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            initializeLocalStores()
        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            android.util.Log.e("MeshForegroundService", "Could not initialize local stores after foreground promotion", error)
            runCatching { emit("Local storage could not be initialized; the mesh was not started") }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        serviceSessionState = ServiceSessionState.STARTING
        val stored = try { secretStore.load() } catch (error: Exception) {
            if (supplied == null) {
                serviceSessionState = ServiceSessionState.STOPPED
                emit(error.message ?: "Unable to unlock saved group credentials")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val cleared = runCatching { secretStore.clear(); true }.getOrDefault(false)
            if (!cleared) {
                serviceSessionState = ServiceSessionState.STOPPED
                emit("Saved credentials could not be safely reset; refusing to continue with a new group")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            null
        }

        val passphrase = try {
            if (supplied != null) {
                if (stored != supplied) {
                    // Capture the old group identity before stopMesh() clears the live
                    // membership objects. This also covers process-restart cases where
                    // the service has credentials but has not yet reconstructed the router.
                    val previousGroupId = localMembershipJoin?.groupId ?: stored?.let { previous ->
                        runCatching { MeshCrypto(previous.toCharArray()).groupId }.getOrNull()
                    }
                    stopMesh()
                    // The signed membership log is a separate SQLite database from the
                    // message outbox. Snapshot the affected events so a later outbox failure
                    // can restore them rather than leaving the old credential with no roster.
                    offlineLibrary = MeshOfflineLibrary(this, MeshOfflineLibrary.UNASSIGNED_GROUP_ID)
                    pendingOfflineDownloadIds.clear()
                    val membershipStore = MeshGroupMembershipStore(this)
                    try {
                        val membershipBackup = if (previousGroupId != null) {
                            membershipStore.events(previousGroupId)
                        } else {
                            membershipStore.allEvents()
                        }
                        var credentialWriteAttempted = false
                        var membershipCleared = false
                        try {
                            // Persist the replacement credential before deleting any old
                            // group data. A failed Keystore/SharedPreferences write must not
                            // destroy the only data that the still-active old credential opens.
                            credentialWriteAttempted = true
                            secretStore.save(supplied)
                            if (previousGroupId != null) membershipStore.clearGroup(previousGroupId)
                            else membershipStore.clearAll()
                            membershipCleared = true
                            // This is one SQLite transaction. If it fails, restore the
                            // membership snapshot and roll the credential back below.
                            outbox.clearAll()
                        } catch (error: Exception) {
                            var membershipRestored = true
                            if (membershipCleared) {
                                membershipRestored = runCatching {
                                    membershipStore.merge(membershipBackup)
                                }.onFailure { restoreError ->
                                    android.util.Log.e(
                                        "MeshForegroundService",
                                        "Previous group membership rollback failed",
                                        restoreError
                                    )
                                }.isSuccess
                            }
                            val credentialsRestored = if (credentialWriteAttempted) {
                                runCatching {
                                    if (stored != null) secretStore.save(stored) else secretStore.clear()
                                }.onFailure { rollbackError ->
                                    android.util.Log.e(
                                        "MeshForegroundService",
                                        "Previous group credential rollback failed",
                                        rollbackError
                                    )
                                }.isSuccess
                            } else {
                                true
                            }
                            if (!credentialsRestored) {
                                // Never allow old-key ciphertext to be replayed under a
                                // replacement credential when rollback itself is unavailable.
                                runCatching { outbox.clearAll() }.onFailure { clearError ->
                                    android.util.Log.e(
                                        "MeshForegroundService",
                                        "Could not fail closed after credential rollback failure",
                                        clearError
                                    )
                                }
                                emit("Group switch rollback could not restore the old credential; queued frames were cleared best-effort")
                            }
                            if (!membershipRestored) {
                                emit("Group switch rollback could not fully restore the previous membership log; reconnect and reconcile that group before relying on its roster")
                            }
                            throw IllegalStateException(
                                "Group switch failed; previous credentials and membership were restored where possible: ${error.message}",
                                error
                            )
                        }
                    } finally {
                        runCatching { membershipStore.close() }.onFailure { closeError ->
                            android.util.Log.e("MeshForegroundService", "Could not close membership store after group transition", closeError)
                        }
                    }
                    runCatching {
                        emit("Group changed; old encrypted frames, replay IDs and prior group membership history were discarded")
                    }
                } else {
                    secretStore.save(supplied)
                }
                supplied
            } else stored
        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            emit(error.message ?: "Unable to save group credentials")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (router == null && !passphrase.isNullOrBlank()) {
            startMesh(passphrase)
            serviceSessionState = if (router != null) ServiceSessionState.CONNECTED else ServiceSessionState.STOPPED
        } else if (router == null) {
            emit("No saved group credentials. Open MeshNet and enter the group passphrase.")
            serviceSessionState = ServiceSessionState.STOPPED
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        } else {
            serviceSessionState = ServiceSessionState.CONNECTED
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder
    fun setListener(callback: ((String) -> Unit)?) { listener = callback }
    fun isRunning(): Boolean = router != null && serviceSessionState == ServiceSessionState.CONNECTED
    fun connectedPeersJson(): org.json.JSONArray = if (router != null) peerRegistry.toJson() else org.json.JSONArray()
    fun observedRoutesJson(): org.json.JSONArray = if (router != null) routeRegistry.toJson() else org.json.JSONArray()
    fun localNodeIdValue(): String? = if (router != null) nodeId else null

    /** Publishes only paths learned from signed peer frames or verified route advertisements. */
    @Synchronized
    private fun publishAuthenticatedRouteAdvertisements(force: Boolean = false) {
        val activeRouter = router ?: return
        val identity = deviceIdentity ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastRouteAdvertisementAt < ROUTE_ADVERTISEMENT_INTERVAL_MS) return
        val paths = routeRegistry.authenticatedPathsForAdvertisement(nodeId, now)
        if (paths.isEmpty()) return
        var accepted = 0
        paths.forEach { path ->
            val destination = path.lastOrNull() ?: return@forEach
            if (path.size !in 2..8 || path.distinct().size != path.size) return@forEach
            val key = "route-sequence-$destination"
            val sequence = synchronized(routeControlPreferences) {
                val previous = routeControlPreferences.getLong(key, 0L)
                if (previous == Long.MAX_VALUE) return@synchronized 0L
                val next = previous + 1L
                if (routeControlPreferences.edit().putLong(key, next).commit()) next else 0L
            }
            if (sequence <= 0L) return@forEach
            val advertisement = AuthenticatedRouteAdvertisementCodec.create(
                identity, destination, path, sequence, now
            ) ?: return@forEach
            val encoded = runCatching { AuthenticatedRouteAdvertisementCodec.encode(advertisement) }.getOrNull()
                ?: return@forEach
            val localAccepted = runCatching { activeRouter.sendEphemeral(encoded) }.getOrDefault(false)
            val globalAccepted = localMembershipJoin?.groupId?.let { groupId ->
                queueGlobalBridgeRoute(groupId, encoded, advertisement.expiresAt, now)
            } == true
            if (localAccepted || globalAccepted) accepted++
        }
        if (accepted > 0) {
            lastRouteAdvertisementAt = now
            emit("Authenticated route updates queued for $accepted known destination(s)")
        }
    }

    /** Validates signed route controls against the current ACTIVE membership projection and exact key binding. */
    private fun acceptAuthenticatedRouteAdvertisement(outerOrigin: String, payload: String, ingressPeer: String?): Boolean {
        if (!payload.startsWith(AuthenticatedRouteAdvertisementCodec.PREFIX)) return false
        val route = AuthenticatedRouteAdvertisementCodec.decode(payload)
        if (route == null || route.origin != outerOrigin || ingressPeer.isNullOrBlank()) {
            emit("Rejected malformed or unauthenticated route advertisement")
            return true
        }
        val groupId = localMembershipJoin?.groupId ?: return true
        val store = groupMembershipStore ?: return true
        val member = runCatching { store.roster(groupId).singleOrNull { it.memberId == outerOrigin && it.status == "ACTIVE" } }
            .getOrNull()
        if (member == null || !MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, outerOrigin) ||
            !AuthenticatedRouteAdvertisementCodec.verify(member.publicKey, route)) {
            emit("Rejected route advertisement from a non-ACTIVE or mismatched device identity")
            return true
        }
        if (authenticatedRouteControl?.accept(route, nodeId) != true) {
            emit("Rejected stale, replayed or looping authenticated route advertisement")
            return true
        }
        if (routeRegistry.observeAuthenticatedPath(nodeId, route.path, ingressPeer)) {
            emit("Authenticated multi-hop route learned: ${(listOf(nodeId) + route.path).joinToString(" → ")}")
            // Re-sign the path with this relay as origin so downstream nodes can verify the exact route.
            publishAuthenticatedRouteAdvertisements(force = true)
        }
        return true
    }

    /** Read-only ACTIVE-member capability projection; reports the local per-group opt-in and readiness gate. */
    @Synchronized
    fun groupCapabilityStatusJson(): org.json.JSONObject {
        val now = System.currentTimeMillis()
        if (now - capabilityInventoryUpdatedAt < CAPABILITY_INVENTORY_CACHE_MS && capabilityInventoryJson != "{}") {
            return runCatching { org.json.JSONObject(capabilityInventoryJson) }.getOrDefault(org.json.JSONObject())
        }
        val groupId = localMembershipJoin?.groupId
        val store = groupMembershipStore
        val runtime = roadmapDeliveryRuntime
        if (groupId == null || store == null || runtime == null || router == null) {
            capabilityInventoryJson = org.json.JSONObject()
                .put("active", false)
                .put("optedIn", isExperimentalGroupDeliveryEnabled())
                .put("dataTransfersEnabled", false)
                .put("activeMemberCount", 0)
                .put("v7ReadyCount", 0)
                .put("v6OnlyCount", 0)
                .put("expiredCount", 0)
                .put("unknownCount", 0)
                .put("reason", "Mesh or capability inventory is not initialized")
                .put("members", org.json.JSONArray())
                .toString()
            capabilityInventoryUpdatedAt = now
            return org.json.JSONObject(capabilityInventoryJson)
        }
        val activeRoster = runCatching { store.roster(groupId) }.getOrDefault(emptyList())
        val optedIn = isExperimentalGroupDeliveryEnabled()
        val projected = runCatching {
            runtime.capabilityInventory(
                activeRoster.filter { it.status == "ACTIVE" }
                    .map { com.meshnet.app.roadmap.ActiveGroupMemberIdentity(it.memberId, it.publicKey) },
                v7OptIn = optedIn
            )
        }.getOrNull()
        val members = org.json.JSONArray()
        projected?.members?.forEach { member ->
            members.put(org.json.JSONObject()
                .put("memberId", member.memberId)
                .put("state", member.state.name)
                .put("issuedAt", member.issuedAt ?: org.json.JSONObject.NULL)
                .put("expiresAt", member.expiresAt ?: org.json.JSONObject.NULL))
        }
        val rosterComplete = activeRoster.none { it.status == "INCOMPLETE" || it.status == "CONFLICTED" }
        val dataReady = projected?.v7DataTransfersEnabled == true && rosterComplete
        val status = org.json.JSONObject()
            .put("active", projected != null)
            .put("optedIn", optedIn)
            .put("dataTransfersEnabled", dataReady)
            .put("reason", when {
                !optedIn -> "v7 group delivery is off; explicitly enable it on every participating device"
                projected == null -> "Capability inventory is unavailable; v7 delivery is blocked"
                !rosterComplete -> "Local membership replica is incomplete or conflicted; v7 group data is blocked"
                !dataReady -> "Waiting until every recorded ACTIVE recipient advertises the complete signed v7 capability profile"
                else -> "Experimental v7 transport enabled for the current locally observed ACTIVE roster; no v6 downgrade"
            })
            .put("activeMemberCount", projected?.activeMemberCount ?: 0)
            .put("v7ReadyCount", projected?.v7ReadyCount ?: 0)
            .put("v6OnlyCount", projected?.v6OnlyCount ?: 0)
            .put("expiredCount", projected?.expiredCount ?: 0)
            .put("unknownCount", projected?.unknownCount ?: 0)
            .put("members", members)
        capabilityInventoryJson = status.toString()
        capabilityInventoryUpdatedAt = now
        return org.json.JSONObject(capabilityInventoryJson)
    }
    /** Reports persisted delivery evidence separately from read availability. */
    @Synchronized
    fun groupDeliveryProgressStatusJson(limit: Int = 20): org.json.JSONObject {
        if (limit !in 1..50) return org.json.JSONObject()
            .put("available", false).put("reason", "invalid_limit").put("rows", org.json.JSONArray())
        val runtime = roadmapDeliveryRuntime ?: return org.json.JSONObject()
            .put("available", false).put("reason", "runtime_not_initialized").put("rows", org.json.JSONArray())
        return try {
            val rows = runtime.deliveryProgress(limit)
            val encoded = org.json.JSONArray().apply {
                rows.forEach { row ->
                    val memberRows = org.json.JSONArray().apply {
                        row.members.forEach { member ->
                            put(org.json.JSONObject()
                                .put("memberId", member.memberId)
                                .put("receipt", member.highestReceipt ?: org.json.JSONObject.NULL)
                                .put("updatedAt", member.updatedAt ?: org.json.JSONObject.NULL))
                        }
                    }
                    put(org.json.JSONObject()
                        .put("messageId", row.messageId)
                        .put("state", row.state.name)
                        .put("label", row.truthfulLabel())
                        .put("createdAt", row.createdAt)
                        .put("expiresAt", row.expiresAt)
                        .put("attempts", row.attempts)
                        .put("totalRecipients", row.totalRecipients)
                        .put("acceptedRecipients", row.acceptedRecipients)
                        .put("deliveredRecipients", row.deliveredRecipients)
                        .put("readRecipients", row.readRecipients)
                        .put("members", memberRows))
                }
            }
            org.json.JSONObject().put("available", true).put("reason", org.json.JSONObject.NULL).put("rows", encoded)
        } catch (_: Exception) {
            org.json.JSONObject().put("available", false)
                .put("reason", "delivery_evidence_unavailable").put("rows", org.json.JSONArray())
        }
    }

    /** Cancels only an OPEN message in the current group; terminal states cannot be rewritten. */
    @Synchronized
    fun cancelGroupDeliveryMessage(messageId: String): Boolean =
        roadmapDeliveryRuntime?.cancelGroupMessage(messageId) == true

    fun offlineNodeIpValue(): String? = ipPacketRouter?.localIp
    fun offlinePortalUrlValue(): String? {
        val id = localNodeIdValue() ?: return null
        if (offlinePortalServer?.isRunning != true) return null
        return "http://${MeshIpAddress.dnsNameForNodeId(id)}:${MeshOfflinePortalServer.DEFAULT_PORT}/"
    }
    fun reportExternalEvent(message: String) = emit(message)

    /**
     * Reserve a group-scoped CGNAT address in the encrypted group blob store. A device never
     * guesses a remote address: every peer advertises a signed, expiring address lease.
     */
    @Synchronized
    fun prepareIpOverlayAddress(): String {
        val groupId = localMembershipJoin?.groupId
            ?: throw IllegalStateException("Join a group before reserving an IP overlay address")
        val runtime = roadmapDeliveryRuntime
            ?: throw IllegalStateException("Encrypted group persistence is unavailable; refusing volatile IP leases")
        val store = ipAddressLeaseStore ?: com.meshnet.app.roadmap.AddressLeaseStore(
            com.meshnet.app.roadmap.FileAddressLeasePersistence(runtime.blobs)
        ).also { ipAddressLeaseStore = it }
        val now = System.currentTimeMillis()
        require(now > 0L)
        val previous = store.latestLeaseFor(nodeId)
        // Include recent expired leases too: delayed packets and replayed route claims
        // may outlive the active TTL, so their addresses are not recycled immediately.
        val active = store.retainedLeases().filter { it.peerId != nodeId }.map { it.ipv4 }.toSet()
        val currentAddress = store.leaseFor(nodeId)?.takeIf { it.ipv4 !in active }
            ?.ipv4?.let(MeshIpAddress::fromIpv4Long)
        val address = currentAddress ?: MeshIpAddress.selectAvailableGroupAddress(groupId, nodeId, active)
            ?: throw IllegalStateException("No unleased CGNAT address remains in this group's local lease view")
        val ipv4 = requireNotNull(MeshIpAddress.toIpv4Long(address))
        val generation = (previous?.generation ?: 0L) + 1L
        require(generation > 0L) { "IP address lease generation overflow" }
        val lease = com.meshnet.app.roadmap.AddressLease(
            ipv4 = ipv4,
            peerId = nodeId,
            generation = generation,
            expiresAt = now + IP_ADDRESS_LEASE_TTL_MS
        )
        if (!store.reserve(lease)) {
            throw IllegalStateException("Could not durably reserve the selected IP address; refusing to start the tunnel")
        }
        ipAddressLease = lease
        return address
    }

    fun startIpOverlay(localIp: String) {
        val activeMeshRouter = router
            ?: throw IllegalStateException("Start the local mesh before enabling its IP overlay")
        val reserved = ipAddressLease?.ipv4?.let(MeshIpAddress::fromIpv4Long)
            ?: prepareIpOverlayAddress()
        require(localIp == reserved) { "VPN address does not match this device's durable group lease" }
        if (ipPacketRouter != null) return
        val groupRuntime = roadmapDeliveryRuntime
            ?: throw IllegalStateException("Group-scoped encrypted persistence is unavailable; refusing memory-only VPN retry queue")
        // Keep DNS resolution bound to this overlay's address map across group switches.
        val packetRouterRef = arrayOfNulls<MeshIpPacketRouter>(1)
        val packetRouter = MeshIpPacketRouter(
            localNodeId = nodeId,
            localIp = localIp,
            sendToNode = { destination, payload -> activeMeshRouter.sendEphemeralTo(destination, payload) },
            onTransportStatus = ::emit,
            deliverPacket = { packet -> ipPacketListener?.invoke(packet) ?: false },
            resolveName = { name ->
                val target = MeshIpAddress.nodeIdFromDnsName(name)
                when {
                    target == nodeId -> localIp
                    target != null -> packetRouterRef[0]?.addressForNode(target)
                    else -> null
                }
            },
            forwardDnsQuery = { query -> ipDnsForwarder?.invoke(query) },
            retryQueueStore = groupRuntime.vpnRetryQueue,
            localAddressAnnouncement = { buildSignedIpAddressAnnouncement(localIp) },
            verifyRemoteAddressClaim = ::verifyRemoteIpAddressClaim,
            onRemoteAddressClaim = ::persistRemoteIpAddressClaim,
            recordOverlayTraffic = { peerId, direction, bytes ->
                val meterDirection = when (direction) {
                    "UPLOAD" -> com.meshnet.app.roadmap.MeteringDirection.UPLOAD
                    "DOWNLOAD" -> com.meshnet.app.roadmap.MeteringDirection.DOWNLOAD
                    else -> null
                }
                if (meterDirection != null) {
                    val accepted = groupRuntime.overlayTrafficLedger.record(
                        peerId, meterDirection, bytes, System.currentTimeMillis()
                    )
                    if (!accepted) emit("Private overlay traffic diagnostic counter could not be committed", containsPrivateContent = true)
                }
            }
        )
        packetRouterRef[0] = packetRouter
        ipPacketRouter = packetRouter
        offlinePortalServer = MeshOfflinePortalServer(localIp, offlineLibrary, onEvent = ::emit).also { it.start() }
        announceIpAddress()
        router?.sendEphemeral(IP_ADDRESS_QUERY)
        ipAnnouncementHandler.removeCallbacks(ipAnnouncementTicker)
        ipAnnouncementHandler.postDelayed(ipAnnouncementTicker, IP_ADDRESS_ANNOUNCE_INTERVAL_MS)
        ipAnnouncementHandler.removeCallbacks(ipPacketRetryTicker)
        ipAnnouncementHandler.postDelayed(ipPacketRetryTicker, IP_PACKET_RETRY_TICK_MS)
        emit("Offline IPv4 mesh active at $localIp · portal ${offlinePortalUrlValue()}")
    }

    fun setIpPacketListener(listener: ((ByteArray) -> Boolean)?) { ipPacketListener = listener }
    fun setIpDnsForwarder(forwarder: ((ByteArray) -> ByteArray?)?) { ipDnsForwarder = forwarder }
    internal fun sendIpPacketResult(packet: ByteArray): MeshIpPacketSendResult =
        ipPacketRouter?.sendWithResult(packet) ?: MeshIpPacketSendResult.REJECTED

    fun sendIpPacket(packet: ByteArray): Boolean =
        sendIpPacketResult(packet) == MeshIpPacketSendResult.ACCEPTED

    /**
     * Capture the current group router once per TUN packet. Retries use this same
     * session and are cancelled if a group switch replaces the router.
     */
    internal fun createIpPacketAdmissionSession(): MeshIpPacketAdmissionSession? {
        val current = ipPacketRouter ?: return null
        return MeshIpPacketAdmissionSession(current) { ipPacketRouter === current }
    }

    fun stopIpOverlay() {
        // Detach the active router before waking the TUN reader so its identity check
        // cannot pass and re-enter a wait on a router that is being stopped.
        val stoppingRouter = ipPacketRouter
        ipPacketRouter = null
        stoppingRouter?.wakePendingQueueWaiters()
        ipAnnouncementHandler.removeCallbacks(ipAnnouncementTicker)
        ipAnnouncementHandler.removeCallbacks(ipPacketRetryTicker)
        val wasActive = stoppingRouter != null || offlinePortalServer != null
        stoppingRouter?.let { pending ->
            if (pending.pendingPacketCount() > 0) {
                val count = pending.pendingPacketCount()
                if (pending.hasDurableRetryQueue()) {
                    emit("Paused with $count encrypted pending VPN packet(s); they remain group-scoped and expire after the bounded retry window")
                } else {
                    emit("Discarded $count unacknowledged in-memory VPN packet(s) when the overlay stopped")
                }
            }
        }
        offlinePortalServer?.close()
        offlinePortalServer = null
        ipPacketListener = null
        ipDnsForwarder = null
        ipAddressLease = null
        if (wasActive) emit("Offline IPv4 mesh stopped")
    }

    private fun buildSignedIpAddressAnnouncement(address: String): String {
        val groupId = localMembershipJoin?.groupId ?: throw IllegalStateException("No active group for IP lease claim")
        val identity = deviceIdentity ?: throw IllegalStateException("Device identity is unavailable")
        val store = ipAddressLeaseStore ?: throw IllegalStateException("Durable IP lease store is unavailable")
        val current = ipAddressLease ?: throw IllegalStateException("Local IP lease is unavailable")
        val now = System.currentTimeMillis()
        val expiresAt = now + IP_ADDRESS_LEASE_TTL_MS
        val refreshed = current.copy(expiresAt = expiresAt)
        if (!store.reserve(refreshed)) throw IllegalStateException("Could not refresh the durable IP lease")
        ipAddressLease = refreshed
        val publicKeyFingerprint = com.meshnet.app.roadmap.RoadmapPrimitives.sha256(identity.publicKey.toByteArray(Charsets.UTF_8))
        val payload = MeshAddressClaimCodec.canonicalPayload(
            groupId, nodeId, address, current.generation, now, expiresAt, publicKeyFingerprint
        )
        val signature = identity.signDetachedBytes(MeshAddressClaimCodec.SIGNATURE_DOMAIN, payload)
        val signatureText = Base64.encodeToString(signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "~IP1A2|$groupId|$address|${current.generation}|$now|$expiresAt|$publicKeyFingerprint|$signatureText"
    }

    private fun verifyRemoteIpAddressClaim(
        claimedGroupId: String,
        origin: String,
        address: String,
        generation: Long,
        issuedAt: Long,
        expiresAt: Long,
        keyFingerprint: String,
        signatureText: String
    ): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        if (claimedGroupId != groupId || !MeshIpAddress.isOverlayAddress(address)) return false
        val member = runCatching { groupMembershipStore?.roster(groupId)?.singleOrNull {
            it.memberId == origin && it.status == "ACTIVE"
        } }.getOrNull() ?: return false
        if (!MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, origin)) return false
        val actualFingerprint = com.meshnet.app.roadmap.RoadmapPrimitives.sha256(member.publicKey.toByteArray(Charsets.UTF_8))
        if (actualFingerprint != keyFingerprint) return false
        val signature = runCatching { Base64.decode(signatureText, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
            .getOrNull() ?: return false
        if (signature.size !in 64..128) return false
        val canonicalSignature = Base64.encodeToString(signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        if (canonicalSignature != signatureText) return false
        val ipv4 = MeshIpAddress.toIpv4Long(address) ?: return false
        val leaseStore = ipAddressLeaseStore ?: run {
            val runtime = roadmapDeliveryRuntime ?: return false
            com.meshnet.app.roadmap.AddressLeaseStore(
                com.meshnet.app.roadmap.FileAddressLeasePersistence(runtime.blobs)
            ).also { ipAddressLeaseStore = it }
        }
        val priorLease = runCatching { leaseStore.latestLeaseFor(origin) }.getOrElse { return false }
        if (priorLease != null && (generation < priorLease.generation ||
                (generation == priorLease.generation && ipv4 != priorLease.ipv4))) return false
        val claim = com.meshnet.app.roadmap.AuthenticatedAddressClaim(
            peerId = origin,
            publicKeyFingerprint = keyFingerprint,
            ipv4 = ipv4,
            generation = generation,
            issuedAt = issuedAt,
            expiresAt = expiresAt,
            signature = signature
        )
        return com.meshnet.app.roadmap.AuthenticatedAddressClaims(
            verifier = { candidate ->
                candidate.peerId == origin && candidate.publicKeyFingerprint == actualFingerprint &&
                    MeshDeviceIdentity.verifyDetachedBytes(
                        member.publicKey, origin, MeshAddressClaimCodec.SIGNATURE_DOMAIN,
                        MeshAddressClaimCodec.canonicalPayload(
                            groupId, origin, address, candidate.generation,
                            candidate.issuedAt, candidate.expiresAt, candidate.publicKeyFingerprint
                        ),
                        candidate.signature
                    )
            }
        ).accept(claim)
    }

    private fun persistRemoteIpAddressClaim(origin: String, address: String, generation: Long, expiresAt: Long): Boolean {
        val store = ipAddressLeaseStore ?: run {
            val runtime = roadmapDeliveryRuntime ?: return false
            com.meshnet.app.roadmap.AddressLeaseStore(
                com.meshnet.app.roadmap.FileAddressLeasePersistence(runtime.blobs)
            ).also { ipAddressLeaseStore = it }
        }
        val ipv4 = MeshIpAddress.toIpv4Long(address) ?: return false
        // A collision is not silently resolved to an arbitrary peer. The router adds a route
        // only after this durable, generation-monotonic lease write succeeds.
        return store.reserve(com.meshnet.app.roadmap.AddressLease(ipv4, origin, generation, expiresAt))
    }

    private fun announceIpAddress() {
        val address = runCatching { ipPacketRouter?.announcement() }.getOrNull() ?: return
        router?.sendEphemeral(address)
    }

    private fun handleEphemeralPayload(origin: String, plaintext: String) {
        if (plaintext.startsWith(MeshWifiLanHandshake.REQUEST_PREFIX) ||
            plaintext.startsWith(MeshWifiLanHandshake.RESPONSE_PREFIX)) return
        if (plaintext.startsWith("~V7C1|")) {
            // v7 packet/receipt data requires explicit local opt-in and a fresh signed capability
            // lease. POLICY records are independently authenticated against the ACTIVE roster
            // and may be replicated even when the experimental data plane is not opted in.
            val runtime = roadmapDeliveryRuntime ?: return
            val identity = deviceIdentity ?: return
            val groupId = localMembershipJoin?.groupId ?: return
            val activeRoster = runCatching { groupMembershipStore?.roster(groupId).orEmpty() }.getOrDefault(emptyList())
            val sender = activeRoster.singleOrNull { it.memberId == origin && it.status == "ACTIVE" }
            val senderReady = sender != null && runCatching {
                runtime.capabilityInventory(
                    activeRoster.filter { it.status == "ACTIVE" }
                        .map { com.meshnet.app.roadmap.ActiveGroupMemberIdentity(it.memberId, it.publicKey) },
                    v7OptIn = true
                ).members.singleOrNull { it.memberId == origin }?.state == com.meshnet.app.roadmap.CapabilityNegotiation.State.V7_READY
            }.getOrDefault(false)
            val allowData = isExperimentalGroupDeliveryEnabled() && senderReady && buildCurrentMembershipProjection()?.complete == true
            runCatching {
                runtime.acceptTransportChunk(origin, plaintext, nodeId, identity.publicKey, allowDataTransfers = allowData)
            }.onFailure { emit("Rejected v7 transport chunk: ${it.message}") }
            return
        }
        if (plaintext.startsWith("~L1A2|") || plaintext.startsWith("~L1R2|") || plaintext.startsWith("~L1R2B|")) {
            // Versioned offline-library controls use the authenticated ephemeral channel.
            // Legacy peers silently ignore unknown ephemeral payloads and still receive v1 frames.
            handleOfflineLibraryPayload(origin, plaintext)
            return
        }
        if (plaintext == IP_ADDRESS_QUERY) {
            if (ipPacketRouter != null) announceIpAddress()
            return
        }
        if (ipPacketRouter?.accept(origin, plaintext) == true) return
        liveVoiceCall?.accept(origin, plaintext)
    }
    private fun acceptGroupPolicyCommand(outerOrigin: String, encoded: ByteArray): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        val store = groupMembershipStore ?: return false
        val command = com.meshnet.app.roadmap.SignedGroupPolicyCommand.decode(encoded) ?: return false
        val member = runCatching { store.roster(groupId).singleOrNull { it.memberId == outerOrigin && it.status == "ACTIVE" } }
            .getOrNull() ?: return false
        val valid = command.actorId == outerOrigin && command.actorPublicKey == member.publicKey &&
            MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, outerOrigin) &&
            command.verify(outerOrigin, groupId)
        if (!valid) {
            emit("Rejected unsigned, stale, or non-member group policy command from ${outerOrigin.take(8)}…")
            return false
        }
        val saved = groupPolicyJournal?.append(command) == true
        if (saved) emit("Stored signed group ${command.kind.name.lowercase().replace('_', ' ')} from ${outerOrigin.take(8)}…; local replica only")
        return saved
    }

    fun publishGroupPolicyCommand(kindName: String, targetId: String, payload: String): Boolean {
        val groupId = localMembershipJoin?.groupId ?: throw IllegalStateException("Join the group before creating a policy command")
        val activeMembers = requireActiveLocalMessageMember()
        require(activeMembers.size >= 2) { "At least two locally ACTIVE members are required" }
        val identity = deviceIdentity ?: throw SecurityException("Device identity is unavailable")
        require(identity.nodeId in activeMembers) { "Local device is not active in this group" }
        val kind = runCatching { com.meshnet.app.roadmap.GroupPolicyCommandKind.valueOf(kindName.trim().uppercase()) }
            .getOrElse { throw IllegalArgumentException("Unsupported group policy command type") }
        val rawPayload = payload.trim()
        val cleanPayload = if (kind == com.meshnet.app.roadmap.GroupPolicyCommandKind.VOTE ||
            kind == com.meshnet.app.roadmap.GroupPolicyCommandKind.ARBITRATION_VOTE) rawPayload.uppercase() else rawPayload
        require(cleanPayload.toByteArray(Charsets.UTF_8).size in 1..com.meshnet.app.roadmap.SignedGroupPolicyCommand.MAX_PAYLOAD_BYTES) {
            "Policy payload must be 1..2048 UTF-8 bytes"
        }
        // Reports and appeals should reference a content hash, never send private evidence itself.
        when (kind) {
            com.meshnet.app.roadmap.GroupPolicyCommandKind.VOTE,
            com.meshnet.app.roadmap.GroupPolicyCommandKind.ARBITRATION_VOTE ->
                require(targetId.isNotBlank() && cleanPayload.uppercase() in setOf("YES", "NO", "ABSTAIN")) {
                    "Votes require a target proposal/case and YES, NO or ABSTAIN"
                }
            com.meshnet.app.roadmap.GroupPolicyCommandKind.REPORT,
            com.meshnet.app.roadmap.GroupPolicyCommandKind.APPEAL ->
                require(targetId.isNotBlank() && cleanPayload.matches(Regex("^evidence-sha256:[a-f0-9]{64}(\\|[A-Za-z0-9 ._-]{1,512})?$"))) {
                    "Reports and appeals must reference an evidence SHA-256 digest; private evidence is not transmitted"
                }
            com.meshnet.app.roadmap.GroupPolicyCommandKind.ENDORSEMENT ->
                require(targetId.isNotBlank() && cleanPayload.matches(Regex("^signal:evidence-sha256:[a-f0-9]{64}$"))) {
                    "Endorsements require a target and an evidence SHA-256 digest"
                }
            com.meshnet.app.roadmap.GroupPolicyCommandKind.REPUTATION_SIGNAL ->
                require(targetId.isNotBlank() && cleanPayload.matches(Regex("^signal:[+-]?[0-5]:evidence-sha256:[a-f0-9]{64}$"))) {
                    "Reputation signals require a target, a weight from -5 to 5 and an evidence SHA-256 digest"
                }
            else -> Unit
        }
        val command = com.meshnet.app.roadmap.SignedGroupPolicyCommand.create(
            identity, groupId, kind, targetId.trim(), cleanPayload
        )
        require(command.verify(nodeId, groupId)) { "Could not verify the locally signed policy command" }
        val journal = groupPolicyJournal ?: throw IllegalStateException("Encrypted group policy journal is unavailable")
        check(journal.append(command)) { "Policy command could not be committed to encrypted group storage" }
        val broadcast = roadmapDeliveryRuntime?.broadcastPolicyCommand(command.encode()) == true
        emit(if (broadcast) "Signed ${kind.name.lowercase().replace('_', ' ')} broadcast and stored locally; consensus is not authoritative" else
            "Signed ${kind.name.lowercase().replace('_', ' ')} stored locally; no complete radio broadcast was accepted — use retry")
        return true
    }

    fun retryGroupPolicyCommand(commandId: String): Boolean {
        require(commandId.matches(Regex("[a-f0-9]{32}"))) { "Invalid policy command ID" }
        val command = groupPolicyJournal?.entries()?.firstOrNull { it.commandId == commandId } ?: return false
        val accepted = roadmapDeliveryRuntime?.broadcastPolicyCommand(command.encode()) == true
        if (accepted) emit("Rebroadcast signed group policy command ${commandId.take(8)}…; remote append is idempotent")
        return accepted
    }

    fun groupPolicyJournalStatusJson(limit: Int = 30): org.json.JSONObject {
        if (limit !in 1..100) return org.json.JSONObject().put("available", false).put("reason", "invalid_limit").put("rows", org.json.JSONArray())
        val journal = groupPolicyJournal ?: return org.json.JSONObject().put("available", false).put("reason", "journal_unavailable").put("rows", org.json.JSONArray())
        val rows = journal.entries() ?: return org.json.JSONObject().put("available", false).put("reason", "encrypted_journal_corrupt_or_unreadable").put("rows", org.json.JSONArray())
        val encoded = org.json.JSONArray()
        rows.takeLast(limit).asReversed().forEach { command ->
            encoded.put(org.json.JSONObject()
                .put("commandId", command.commandId)
                .put("kind", command.kind.name)
                .put("actorId", command.actorId)
                .put("targetId", command.targetId)
                .put("payload", command.payload)
                .put("createdAt", command.createdAt))
        }
        return org.json.JSONObject().put("available", true).put("reason", org.json.JSONObject.NULL).put("rows", encoded)
    }

    fun groupPolicyTallyJson(): org.json.JSONObject {
        val groupId = localMembershipJoin?.groupId
            ?: return org.json.JSONObject().put("available", false).put("reason", "group_not_joined").put("proposals", org.json.JSONArray())
        val store = groupMembershipStore
            ?: return org.json.JSONObject().put("available", false).put("reason", "membership_unavailable").put("proposals", org.json.JSONArray())
        val journal = groupPolicyJournal
            ?: return org.json.JSONObject().put("available", false).put("reason", "journal_unavailable").put("proposals", org.json.JSONArray())
        val records = journal.entries()
            ?: return org.json.JSONObject().put("available", false).put("reason", "journal_corrupt_or_unreadable").put("proposals", org.json.JSONArray())
        val roster = runCatching { store.roster(groupId) }.getOrNull()
            ?: return org.json.JSONObject().put("available", false).put("reason", "membership_read_failed").put("proposals", org.json.JSONArray())
        val activeIds = roster.filter { it.status == "ACTIVE" }.map { it.memberId }.toSet()
        val rosterComplete = roster.none { it.status == "INCOMPLETE" || it.status == "CONFLICTED" }
        val proposals = org.json.JSONArray()
        val activeKeys = roster.filter { it.status == "ACTIVE" }.associate { it.memberId to it.publicKey }
        records.filter {
            it.kind == com.meshnet.app.roadmap.GroupPolicyCommandKind.PROPOSAL &&
                it.actorId in activeIds && activeKeys[it.actorId] == it.actorPublicKey &&
                it.verifySignature(it.actorId, groupId)
        }.forEach { proposal ->
            val latestVotes = records.filter {
                it.kind == com.meshnet.app.roadmap.GroupPolicyCommandKind.VOTE && it.targetId == proposal.commandId &&
                    it.actorId in activeIds && activeKeys[it.actorId] == it.actorPublicKey &&
                    it.verifySignature(it.actorId, groupId)
            }.groupBy { it.actorId }.values.mapNotNull { it.maxByOrNull { row -> row.createdAt } }
            val yes = latestVotes.count { it.payload == "YES" }
            val no = latestVotes.count { it.payload == "NO" }
            val abstain = latestVotes.count { it.payload == "ABSTAIN" }
            val tally = com.meshnet.app.roadmap.VoteTally(yes, no, abstain, activeIds.size)
            val passed = rosterComplete && com.meshnet.app.roadmap.VotingQuorumAndTieBreak.accepted(tally, 50)
            proposals.put(org.json.JSONObject()
                .put("proposalId", proposal.commandId)
                .put("proposal", proposal.payload)
                .put("yes", yes).put("no", no).put("abstain", abstain)
                .put("eligible", activeIds.size)
                .put("rosterComplete", rosterComplete)
                .put("localQuorumPassed", passed))
        }
        return org.json.JSONObject().put("available", true).put("reason", org.json.JSONObject.NULL).put("proposals", proposals)
    }

    /**
     * Typed projections over signed policy records. These are local, advisory summaries only;
     * they never change roles, membership eligibility, wallet balances or arbitration outcomes.
     */
    fun groupPolicyFeaturesJson(): org.json.JSONObject {
        val groupId = localMembershipJoin?.groupId
            ?: return org.json.JSONObject().put("available", false).put("reason", "group_not_joined")
        val store = groupMembershipStore
            ?: return org.json.JSONObject().put("available", false).put("reason", "membership_unavailable")
        val journal = groupPolicyJournal
            ?: return org.json.JSONObject().put("available", false).put("reason", "journal_unavailable")
        val records = journal.entries()
            ?: return org.json.JSONObject().put("available", false).put("reason", "journal_corrupt_or_unreadable")
        val roster = runCatching { store.roster(groupId) }.getOrNull()
            ?: return org.json.JSONObject().put("available", false).put("reason", "membership_read_failed")
        val events = runCatching { store.events(groupId) }.getOrNull()
            ?: return org.json.JSONObject().put("available", false).put("reason", "membership_events_unreadable")
        val active = roster.filter { it.status == "ACTIVE" }
        val activeKeys = active.associate { it.memberId to it.publicKey }
        // Tenure resets on a LEAVE/REJOIN cycle. Use the most recent counter event,
        // never the first historical JOIN for a device that has since left and rejoined.
        val joinedAt = events.groupBy { it.memberId }.mapNotNull { (memberId, memberEvents) ->
            val latest = memberEvents.maxByOrNull { it.counter } ?: return@mapNotNull null
            if (latest.type != MeshMembershipEvent.JOIN) return@mapNotNull null
            memberId to latest.createdAt
        }.toMap()
        val snapshot = com.meshnet.app.roadmap.GroupPolicyFeatureProjection().build(
            groupId = groupId,
            entries = records,
            activePublicKeys = activeKeys,
            joinedAtByMember = joinedAt,
            rosterComplete = roster.none { it.status == "INCOMPLETE" || it.status == "CONFLICTED" },
            now = System.currentTimeMillis()
        ) ?: return org.json.JSONObject().put("available", false).put("reason", "projection_rejected")

        val reports = org.json.JSONArray().apply {
            snapshot.reports.takeLast(50).forEach { row ->
                put(org.json.JSONObject()
                    .put("reportId", row.reportId)
                    .put("reporterId", row.reporterId)
                    .put("subjectId", row.subjectId)
                    .put("evidenceDigest", row.evidenceDigest)
                    .put("appealCount", row.appealCount)
                    .put("privateEvidence", row.privateEvidence)
                    .put("state", "OPEN_ADVISORY"))
            }
        }
        val endorsements = org.json.JSONArray().apply {
            snapshot.endorsements.takeLast(50).forEach { row ->
                put(org.json.JSONObject()
                    .put("subjectId", row.subjectId)
                    .put("endorserId", row.endorserId)
                    .put("evidenceDigest", row.evidenceDigest)
                    .put("createdAt", row.createdAt))
            }
        }
        val reputation = org.json.JSONArray().apply {
            snapshot.reputationSignals.takeLast(50).forEach { row ->
                put(org.json.JSONObject()
                    .put("subjectId", row.subjectId)
                    .put("sourceId", row.sourceId)
                    .put("weight", row.weight)
                    .put("evidenceDigest", row.evidenceDigest)
                    .put("evidenceVerified", row.evidenceVerified)
                    .put("createdAt", row.createdAt))
            }
        }
        val reputationScores = org.json.JSONArray().apply {
            snapshot.reputationScores.takeLast(50).forEach { row ->
                put(org.json.JSONObject()
                    .put("subjectId", row.subjectId)
                    .put("score", row.score)
                    .put("independentlyVerifiedSignalCount", row.independentlyVerifiedSignalCount))
            }
        }
        val arbitration = org.json.JSONArray().apply {
            snapshot.arbitrationTallies.takeLast(50).forEach { row ->
                put(org.json.JSONObject()
                    .put("caseId", row.caseId)
                    .put("yes", row.yes).put("no", row.no).put("abstain", row.abstain)
                    .put("voters", row.voters)
                    .put("bindingDecision", org.json.JSONObject.NULL))
            }
        }
        return org.json.JSONObject()
            .put("available", true)
            .put("reason", org.json.JSONObject.NULL)
            .put("verifiedJournalEntries", snapshot.verifiedJournalEntries)
            .put("activeMemberCount", snapshot.activeMemberCount)
            .put("rosterComplete", snapshot.rosterComplete)
            .put("locallyTenureEligibleCount", snapshot.locallyTenureEligibleCount)
            .put("reportCount", snapshot.reports.size)
            .put("endorsementCount", snapshot.endorsements.size)
            .put("reputationSignalCount", snapshot.reputationSignals.size)
            .put("reputationScores", reputationScores)
            .put("reports", reports)
            .put("endorsements", endorsements)
            .put("reputationSignals", reputation)
            .put("arbitrationTallies", arbitration)
            .put("bindingGovernanceEnabled", snapshot.bindingGovernanceEnabled)
            .put("ownerDeviceRegistryEnabled", snapshot.ownerDeviceRegistryEnabled)
            .put("moderatorAuthorityEnabled", snapshot.moderatorAuthorityEnabled)
            .put("arbitrationAuthorityEnabled", snapshot.arbitrationAuthorityEnabled)
            .put("authorityNote", "Local signed-event projections only; no owner-authoritative state or binding financial/arbitration outcome")
    }

    /** Local private-overlay byte counters; explicitly not public-gateway or billable accounting. */
    fun overlayTrafficStatusJson(limit: Int = 20): org.json.JSONObject {
        if (limit !in 1..100) return org.json.JSONObject()
            .put("available", false).put("reason", "invalid_limit").put("billable", false).put("rows", org.json.JSONArray())
        val runtime = roadmapDeliveryRuntime ?: return org.json.JSONObject()
            .put("available", false).put("reason", "encrypted_group_store_unavailable").put("billable", false).put("rows", org.json.JSONArray())
        val rows = runtime.overlayTrafficLedger.snapshot(limit = limit)
            ?: return org.json.JSONObject().put("available", false)
                .put("reason", "traffic_meter_corrupt_or_unreadable").put("billable", false).put("rows", org.json.JSONArray())
        var totalUp = 0L
        var totalDown = 0L
        rows.forEach { row ->
            totalUp = runCatching { Math.addExact(totalUp, row.bytesUp) }.getOrElse { Long.MAX_VALUE }
            totalDown = runCatching { Math.addExact(totalDown, row.bytesDown) }.getOrElse { Long.MAX_VALUE }
        }
        val encoded = org.json.JSONArray().apply {
            rows.forEach { row ->
                put(org.json.JSONObject()
                    .put("peerId", row.peerId)
                    .put("sessionId", row.sessionId)
                    .put("bytesUp", row.bytesUp)
                    .put("bytesDown", row.bytesDown)
                    .put("totalBytes", row.totalBytes ?: Long.MAX_VALUE)
                    .put("sequence", row.sequence)
                    .put("updatedAt", row.updatedAt))
            }
        }
        return org.json.JSONObject()
            .put("available", true)
            .put("reason", org.json.JSONObject.NULL)
            .put("billable", false)
            .put("scope", "private_ipv4_overlay")
            .put("accountingType", "logical_payload_bytes_accepted_or_delivered")
            .put("recentBytesUp", totalUp)
            .put("recentBytesDown", totalDown)
            .put("displayedRows", rows.size)
            .put("snapshotLimit", limit)
            .put("rows", encoded)
    }

    /** Exposes only key-verified ACTIVE group members for explicit private-file recipient selection. */
    fun privateFileRecipientsJson(): org.json.JSONArray = org.json.JSONArray().apply {
        runCatching { privateFileAccessRuntime?.activeRecipientNodeIds().orEmpty() }
            .getOrDefault(emptyList())
            .forEach { nodeId -> put(org.json.JSONObject().put("nodeId", nodeId).put("label", nodeId.take(10))) }
    }

    /** Private remote entries are exposed to the UI only while the current READ and DOWNLOAD grant is valid. */
    fun offlineLibraryJson(): org.json.JSONArray = org.json.JSONArray().apply {
        offlineLibrary.items().filter { item ->
            !item.isPrivate || (item.ownerId?.let { owner ->
                (item.local && owner == localNodeIdValue()) ||
                    (privateFileAccessRuntime?.authorize(item.id, owner, FilePermission.READ) == true &&
                        privateFileAccessRuntime?.authorize(item.id, owner, FilePermission.DOWNLOAD) == true)
            } == true)
        }.forEach { item -> put(org.json.JSONObject()
            .put("id", item.id).put("name", item.name).put("size", item.size)
            .put("createdAt", item.createdAt).put("local", item.local)
            .put("origin", item.origin ?: org.json.JSONObject.NULL).put("pending", item.pending)
            .put("visibility", item.visibility).put("ownerId", item.ownerId ?: org.json.JSONObject.NULL)) }
    }

    /**
     * Exports only the signed JOIN/LEAVE event history for the currently active group.
     * Device private keys, group credentials, messages, sync cursors and authorization are excluded.
     */
    @Synchronized
    fun exportGroupMembershipBackup(passphrase: CharArray): ByteArray {
        try {
            val groupId = localMembershipJoin?.groupId
                ?: throw IllegalStateException("Join the target group before exporting its membership history")
            val store = groupMembershipStore
                ?: throw IllegalStateException("Group membership storage is unavailable")
            return store.exportGroupBackup(groupId, passphrase)
        } finally {
            passphrase.fill('\u0000')
        }
    }

    /**
     * Restores signed history into the already active matching group. This does not restore
     * device identity, group credentials or membership authority for the current installation.
     */
    @Synchronized
    fun restoreGroupMembershipBackup(encryptedBundle: ByteArray, passphrase: CharArray): Int {
        try {
            val groupId = localMembershipJoin?.groupId
                ?: throw IllegalStateException("Join the target group before restoring its membership history")
            val store = groupMembershipStore
                ?: throw IllegalStateException("Group membership storage is unavailable")
            val inserted = store.restoreGroupBackup(groupId, encryptedBundle, passphrase)
            emit(
                if (inserted > 0) {
                    "Restored $inserted verified signed membership-history event(s); this device's identity and group authorization were not changed"
                } else {
                    "Membership-history backup is already present; no records were added"
                }
            )
            return inserted
        } finally {
            passphrase.fill('\u0000')
        }
    }

    /** Creates an encrypted, signed public identity proof. Private Keystore key material is never exported. */
    @Synchronized
    fun exportPublicDeviceIdentity(passphrase: CharArray): ByteArray {
        require(passphrase.size in 12..256) { "Use an export passphrase of at least 12 characters" }
        require(com.meshnet.app.roadmap.DataExportAndRecovery.allowed(
            com.meshnet.app.roadmap.ExportPolicy(
                includeMessages = false, includePublicIdentity = true, includePrivateKeys = false,
                encrypted = true, userConfirmed = true
            )
        )) { "Public identity export policy denied the request" }
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        val publicKeyBytes = Base64.decode(identity.publicKey, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val now = System.currentTimeMillis()
        val exporter = com.meshnet.app.roadmap.DeviceExportAndRecovery(
            com.meshnet.app.roadmap.PassphraseAesGcmRecoveryBundleProtector()
        )
        return try {
            val unsigned = exporter.canonicalUnsigned(identity.nodeId, publicKeyBytes, now)
                ?: throw SecurityException("Public device identity could not be canonicalized")
            val signature = identity.signDetachedBytes("meshnet-public-device-identity.v1", unsigned)
            exporter.exportPublicRecoveryBundle(identity.nodeId, publicKeyBytes, signature, passphrase, now)
                ?: throw SecurityException("Public identity export could not be encrypted")
        } finally {
            passphrase.fill('\u0000')
        }
    }

    /** Local authenticated search; private items are returned only with current READ and DOWNLOAD grants. */
    fun searchOfflineContent(query: String, maxResults: Int = 50): org.json.JSONArray {
        val normalized = query.trim().lowercase()
        require(normalized.length in 1..80) { "Enter a search term between 1 and 80 characters" }
        require(maxResults in 1..100) { "Search result limit is outside the supported range" }
        val groupId = localMembershipJoin?.groupId ?: throw SecurityException("Join the active group before searching shared storage")
        val activeMembers = requireActiveLocalMessageMember()
        require(nodeId in activeMembers) { "Local device is not an active group member" }
        val queryHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val request = SearchRequest(nodeId, groupId, queryHash, permissionVerified = true, maxResults = maxResults)
        require(AuthorizedSearch.allowed(request)) { "Authorized offline-library search was denied" }
        return org.json.JSONArray().apply {
            offlineLibrary.items().asSequence().filter { item ->
                val permitted = !item.isPrivate || (item.ownerId?.let { owner ->
                    (item.local && owner == nodeId) ||
                        (privateFileAccessRuntime?.authorize(item.id, owner, FilePermission.READ) == true &&
                            privateFileAccessRuntime?.authorize(item.id, owner, FilePermission.DOWNLOAD) == true)
                } == true)
                permitted && (item.name.lowercase().contains(normalized) || item.id.contains(normalized))
            }.take(maxResults).forEach { item ->
                put(org.json.JSONObject().put("id", item.id).put("name", item.name).put("size", item.size)
                    .put("local", item.local).put("pending", item.pending)
                    .put("visibility", item.visibility).put("ownerId", item.ownerId ?: org.json.JSONObject.NULL))
            }
        }
    }

    fun publishOfflineContent(uri: Uri): String {
        router ?: throw IllegalStateException("Start the local mesh before publishing offline content")
        val item = offlineLibrary.publish(uri, ensureLocalNodeId())
        announceOfflineItem(item)
        emit("Published offline content to the mesh: ${item.name} (${item.size} bytes)", containsPrivateContent = item.isPrivate)
        return item.id
    }

    fun requestOfflineContent(id: String): Boolean {
        val activeRouter = router ?: throw IllegalStateException("Start the local mesh before requesting content")
        val item = offlineLibrary.remoteItem(id) ?: throw IllegalArgumentException("Offline content is no longer advertised")
        val ownerId = item.ownerId ?: item.origin ?: throw IllegalStateException("Missing offline content owner")
        require(offlineLibrary.markPending(id)) { "This content is already downloading or unavailable" }
        pendingOfflineDownloadIds.add(id)
        val request = if (item.isPrivate) {
            val access = privateFileAccessRuntime ?: run {
                offlineLibrary.cancelPending(id); pendingOfflineDownloadIds.remove(id)
                throw IllegalStateException("Encrypted private-file authorization is unavailable")
            }
            val approval = access.createRecipientApproval(id, ownerId) ?: run {
                offlineLibrary.cancelPending(id); pendingOfflineDownloadIds.remove(id)
                throw IllegalStateException("A current owner grant is required before requesting this private file")
            }
            val token = Base64.encodeToString(
                access.encodeApproval(approval).toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            "~L1Q2|$id|$token"
        } else "~L1Q|$id"
        val accepted = try { activeRouter.sendMessageTo(ownerId, request, notify = !item.isPrivate) }
        catch (error: Exception) { offlineLibrary.cancelPending(id); pendingOfflineDownloadIds.remove(id); throw error }
        if (!accepted) { offlineLibrary.cancelPending(id); pendingOfflineDownloadIds.remove(id) }
        else if (item.isPrivate) emit("Sent signed approval and private-file request to $ownerId", containsPrivateContent = true)
        else emit("Requested ${item.name} from mesh node $ownerId")
        return accepted
    }

    /** Publishes a private item only to one explicitly selected ACTIVE group member. */
    fun publishPrivateOfflineContent(uri: Uri, recipientNodeId: String, lifetimeMs: Long = 7L * 24L * 60L * 60L * 1000L): String {
        val ownerId = ensureLocalNodeId()
        require(recipientNodeId != ownerId) { "A private-file recipient must be another group member" }
        val item = offlineLibrary.publish(uri, ownerId)
        val wasPublic = offlineLibrary.localItem(item.id)?.isPrivate != true
        val privateItem = offlineLibrary.markPrivate(item.id, ownerId)
        if (wasPublic) {
            offlineLibrary.localRevocations(ownerId).lastOrNull { it.id == item.id && it.revision != privateItem.revision }
                ?.let(::announceOfflineRevocation)
        }
        if (!grantPrivateOfflineContent(item.id, recipientNodeId, lifetimeMs)) {
            emit("Private file was stored locally, but its grant could not be queued to $recipientNodeId", containsPrivateContent = true)
            throw IllegalStateException("Private-file grant could not be queued; the item remains private on this device")
        }
        return item.id
    }

    /** Creates or renews an owner-signed grant for an existing private local item. */
    fun grantPrivateOfflineContent(id: String, recipientNodeId: String, lifetimeMs: Long = 7L * 24L * 60L * 60L * 1000L): Boolean {
        val activeRouter = router ?: throw IllegalStateException("Start the local mesh before granting access")
        val ownerId = ensureLocalNodeId()
        val item = offlineLibrary.localItem(id) ?: return false
        if (!item.local || !item.isPrivate || item.ownerId != ownerId) return false
        val access = privateFileAccessRuntime ?: return false
        val grant = access.createGrant(id, recipientNodeId, lifetimeMs = lifetimeMs) ?: return false
        return sendPrivateGrant(activeRouter, item, recipientNodeId, grant)
    }

    /** Revokes one recipient by issuing a higher owner-signed grant generation. */
    fun revokePrivateOfflineContent(id: String, recipientNodeId: String): Boolean {
        val activeRouter = router ?: throw IllegalStateException("Start the local mesh before revoking access")
        val ownerId = ensureLocalNodeId()
        val item = offlineLibrary.localItem(id) ?: return false
        if (!item.isPrivate || item.ownerId != ownerId) return false
        val access = privateFileAccessRuntime ?: return false
        val grant = access.createGrant(
            id, recipientNodeId, permissions = setOf(FilePermission.READ, FilePermission.DOWNLOAD), revoked = true
        ) ?: return false
        // The revoke and its per-recipient acknowledgement obligation must be committed to
        // the encrypted group store before network dispatch; reconnect replay drains this queue.
        if (!access.enqueueRevocations(listOf(recipientNodeId to grant))) {
            emit("Private-file revocation was not sent because its durable retry record could not be committed", containsPrivateContent = true)
            return false
        }
        return sendPrivateRevocationGrant(activeRouter, recipientNodeId, grant)
    }

    private fun sendPrivateGrant(
        activeRouter: MeshRouter,
        item: MeshOfflineLibrary.Item,
        recipientNodeId: String,
        grant: com.meshnet.app.roadmap.FileAccessGrant
    ): Boolean {
        val access = privateFileAccessRuntime ?: return false
        val envelope = org.json.JSONObject()
            .put("name", item.name)
            .put("size", item.size)
            .put("revision", item.revision)
            .put("grant", org.json.JSONObject(access.encodeGrant(grant)))
        val token = Base64.encodeToString(
            envelope.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val queued = activeRouter.sendMessageTo(recipientNodeId, "~L1G|$token", notify = false)
        if (queued) emit(if (grant.revoked) "Signed private-file revocation queued for $recipientNodeId" else "Signed private-file grant queued for $recipientNodeId", containsPrivateContent = true)
        return queued
    }

    fun removeOfflineContent(id: String): Boolean {
        val ownerId = ensureLocalNodeId()
        val existing = offlineLibrary.localItem(id)
        if (existing?.isPrivate == true && existing.ownerId == ownerId) {
            val access = privateFileAccessRuntime
            if (access == null) {
                emit("Private content was not removed: durable revocation storage is unavailable", containsPrivateContent = true)
                return false
            }
            val revocations = access.revokeAllForFile(id)
            if (revocations == null) {
                emit("Private content was not removed: at least one previous recipient could not be authenticated for revocation", containsPrivateContent = true)
                return false
            }
            if (revocations.isNotEmpty() && !access.enqueueRevocations(revocations)) {
                emit("Private content was not removed: signed revocations could not be committed to the encrypted durable queue", containsPrivateContent = true)
                return false
            }
            // Dispatch is best-effort; each record remains pending until that exact recipient
            // installs the signed revoked grant and returns an authenticated acknowledgement.
            retryPendingPrivateRevocations()
            if (revocations.isNotEmpty()) {
                emit("Persisted ${revocations.size} signed private-file revocation(s); delivery remains pending until per-device ACKs arrive", containsPrivateContent = true)
            }
        }
        val removed = offlineLibrary.removeLocal(id, ownerId)
        if (removed) {
            val tombstone = offlineLibrary.localRevocations(ownerId).lastOrNull { it.id == id }
            val announced = tombstone?.let(::announceOfflineRevocation) == true
            emit(if (announced) {
                "Removed local copy; versioned catalogue tombstone and durable private-grant revocations were retained"
            } else {
                "Removed local copy; versioned catalogue tombstone and any private-grant revocations will replay when peers reconnect"
            }, containsPrivateContent = existing?.isPrivate == true)
        }
        return removed
    }

    private fun sendPrivateRevocationGrant(
        activeRouter: MeshRouter,
        recipientNodeId: String,
        grant: com.meshnet.app.roadmap.FileAccessGrant
    ): Boolean {
        if (!grant.revoked || grant.recipientId.isBlank()) return false
        val access = privateFileAccessRuntime ?: return false
        val envelope = org.json.JSONObject().put("grant", org.json.JSONObject(access.encodeGrant(grant)))
        val token = Base64.encodeToString(
            envelope.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return activeRouter.sendMessageTo(recipientNodeId, "~L1G|$token", notify = false)
    }

    /** Retries the durable owner-side revocation queue; only recipient ACKs retire entries. */
    private fun retryPendingPrivateRevocations() {
        val activeRouter = router ?: return
        val access = privateFileAccessRuntime ?: return
        val deliveries = runCatching { access.pendingRevocationDeliveries(16) }.getOrDefault(emptyList())
        var queued = 0
        deliveries.forEach { (recipientNodeId, grant) ->
            if (sendPrivateRevocationGrant(activeRouter, recipientNodeId, grant)) queued++
        }
        if (queued > 0) emit("Replayed $queued pending signed private-file revocation delivery attempt(s); waiting for recipient ACKs", containsPrivateContent = true)
    }

    private fun ensureLocalNodeId(): String {
        val identity = deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        nodeId = identity.nodeId
        return identity.nodeId
    }

    private fun announceOfflineItem(item: MeshOfflineLibrary.Item) {
        if (item.isPrivate) return
        val activeRouter = router ?: return
        offlineLibrary.clearLocalRevocations(ensureLocalNodeId(), item.id)
        // v1 broadcast keeps old clients working. Versioned v2 controls travel over the
        // authenticated ephemeral channel, which legacy clients ignore without showing chat text.
        activeRouter.sendMessage("~L1A|${item.id}|${item.size}|${item.name}")
        activeRouter.sendEphemeral("~L1A2|${item.id}|${item.size}|${item.revision}|${item.name}")
    }

    private fun announceOfflineRevocation(item: MeshOfflineLibrary.Revocation): Boolean {
        val activeRouter = router ?: return false
        val messageSent = activeRouter.sendMessage("~L1R|${item.id}")
        val ephemeralSent = activeRouter.sendEphemeral("~L1R2|${item.id}|${item.revision}|${item.revokedAt}")
        return messageSent && ephemeralSent
    }

    private fun announceOfflineLibrary() {
        retryPendingPrivateRevocations()
        offlineLibrary.items().filter { it.local && !it.isPrivate }.forEach(::announceOfflineItem)
        val ownerId = ensureLocalNodeId()
        val pendingRevocations = offlineLibrary.localRevocations(ownerId)
        pendingRevocations.map { it.id }.distinct().forEach { id -> router?.sendMessage("~L1R|$id") }
        // Bounded batches keep replay frames compact while retaining every tombstone in the
        // durable catalogue until its TTL expires.
        pendingRevocations.chunked(16).forEach { batch ->
            val entries = batch.joinToString(";") { "${it.id},${it.revision},${it.revokedAt}" }
            router?.sendEphemeral("~L1R2B|$entries")
        }
    }

    private fun handleOfflineLibraryPayload(origin: String, plaintext: String): Boolean {
        if (plaintext.startsWith("~L1GA|")) {
            val fields = plaintext.split('|')
            if (fields.size != 3 || !fields[1].matches(Regex("[a-f0-9]{64}"))) return true
            val version = fields[2].toLongOrNull() ?: return true
            val acknowledged = privateFileAccessRuntime?.acknowledgeRevocation(fields[1], version, origin) == true
            if (acknowledged) emit("Private-file revocation acknowledgement recorded for ${origin.take(8)}…", containsPrivateContent = true)
            return true
        }
        if (plaintext.startsWith("~L1G|")) {
            val fields = plaintext.split('|', limit = 2)
            if (fields.size != 2 || fields[1].length > 24 * 1024) return true
            val envelope = runCatching {
                val bytes = Base64.decode(fields[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                require(bytes.size in 1..16 * 1024)
                org.json.JSONObject(bytes.toString(Charsets.UTF_8))
            }.getOrNull() ?: return true
            val access = privateFileAccessRuntime ?: return true
            val grant = access.decodeGrant(envelope.optJSONObject("grant")?.toString().orEmpty()) ?: return true
            val id = grant.fileId
            val size = envelope.optLong("size", -1L)
            val name = envelope.optString("name")
            val revision = envelope.optString("revision")
            if (!grant.revoked && (size !in 1..MeshOfflineLibrary.MAX_FILE_BYTES.toLong() ||
                    name.isBlank() || name.length > 128 || !revision.matches(Regex("[a-f0-9]{32}")))) return true
            if (!access.grantMatchesPeers(grant, origin, ensureLocalNodeId())) return true
            if (!access.installGrant(grant)) {
                emit("Rejected untrusted, stale or invalid private-file grant from $origin", containsPrivateContent = true)
                return true
            }
            if (grant.revoked) {
                offlineLibrary.removePrivateRemote(origin, id)
                pendingOfflineDownloadIds.remove(id)
                offlineLibrary.cancelPending(id)
                // ACK only after the signed tombstone is durably installed (or an exact
                // retransmission of that same generation is recognized as idempotent).
                val acknowledged = router?.sendEphemeralTo(origin, "~L1GA|$id|${grant.version}") == true
                emit(if (acknowledged) {
                    "Owner revocation installed; authenticated per-device acknowledgement queued. An already downloaded copy is not remotely erased"
                } else {
                    "Owner revocation installed locally; acknowledgement will be requested again by the owner's durable retry queue"
                }, containsPrivateContent = true)
                return true
            }
            val observed = runCatching {
                offlineLibrary.observePrivateRemote(origin, id, size, name, revision, origin)
            }.getOrDefault(false)
            if (observed) emit("Received owner-signed private-file grant for $name", containsPrivateContent = true)
            return true
        }
        if (plaintext.startsWith("~L1R2B|")) {
            val encodedEntries = plaintext.substringAfter("~L1R2B|")
            if (encodedEntries.length > 4096) return true
            val entries = encodedEntries.split(';').take(16)
            entries.forEach { entry ->
                val fields = entry.split(',')
                if (fields.size != 3 || !fields[0].matches(Regex("[a-f0-9]{64}")) ||
                    !fields[1].matches(Regex("[a-f0-9]{32}"))) return@forEach
                val revokedAt = fields[2].toLongOrNull() ?: return@forEach
                runCatching { offlineLibrary.recordRemoteRevocation(origin, fields[0], fields[1], revokedAt) }
                    .onSuccess { removed -> if (removed) pendingOfflineDownloadIds.remove(fields[0]) }
                    .onFailure { emit("Ignored invalid batched offline revocation: ${it.message}") }
            }
            return true
        }
        if (plaintext.startsWith("~L1R2|")) {
            val fields = plaintext.split('|')
            if (fields.size != 4 || !fields[1].matches(Regex("[a-f0-9]{64}")) ||
                !fields[2].matches(Regex("[a-f0-9]{32}"))) return true
            val revokedAt = fields[3].toLongOrNull() ?: return true
            val previouslyPrivate = offlineLibrary.remoteItem(fields[1])?.isPrivate == true
            runCatching { offlineLibrary.recordRemoteRevocation(origin, fields[1], fields[2], revokedAt) }
                .onSuccess { removed ->
                    if (removed) {
                        pendingOfflineDownloadIds.remove(fields[1])
                        emit(
                            if (previouslyPrivate) "Private offline content publication revoked by its provider"
                            else "Versioned offline content publication revoked by its provider: ${fields[1]}",
                            containsPrivateContent = previouslyPrivate
                        )
                    }
                }
                .onFailure { emit("Ignored invalid offline content revocation: ${it.message}") }
            return true
        }
        if (plaintext.startsWith("~L1A2|")) {
            val fields = plaintext.split('|', limit = 5)
            if (fields.size != 5 || !fields[1].matches(Regex("[a-f0-9]{64}")) ||
                !fields[3].matches(Regex("[a-f0-9]{32}"))) return true
            val size = fields[2].toLongOrNull() ?: return true
            runCatching { offlineLibrary.observeRemoteVersioned(origin, fields[1], size, fields[4], fields[3]) }
                .onSuccess { if (it) emit("Discovered versioned offline content: ${fields[4]}") }
                .onFailure { emit("Ignored invalid versioned offline content advertisement: ${it.message}") }
            return true
        }
        if (plaintext.startsWith("~L1R|")) {
            val fields = plaintext.split('|')
            if (fields.size != 2 || !fields[1].matches(Regex("[a-f0-9]{64}"))) return true
            if (offlineLibrary.removeRemote(origin, fields[1])) {
                pendingOfflineDownloadIds.remove(fields[1])
                emit("Offline content advertisement revoked by its provider: ${fields[1]}")
            }
            return true
        }
        if (plaintext.startsWith("~L1A|")) {
            val fields = plaintext.split('|', limit = 4)
            if (fields.size != 4) return true
            val size = fields[2].toLongOrNull() ?: return true
            runCatching { offlineLibrary.observeRemote(origin, fields[1], size, fields[3]) }
                .onSuccess { if (it) emit("Discovered offline content: ${fields[3]}") }
                .onFailure { emit("Ignored invalid offline content advertisement: ${it.message}") }
            return true
        }
        if (plaintext.startsWith("~L1Q2|")) {
            val fields = plaintext.split('|', limit = 3)
            if (fields.size != 3 || !fields[1].matches(Regex("[a-f0-9]{64}"))) return true
            val id = fields[1]
            val item = offlineLibrary.localItem(id) ?: return true
            if (!item.isPrivate || item.ownerId != ensureLocalNodeId()) return true
            val access = privateFileAccessRuntime ?: return true
            val approvalText = runCatching {
                val bytes = Base64.decode(fields[2], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                require(bytes.size in 1..8 * 1024)
                bytes.toString(Charsets.UTF_8)
            }.getOrNull() ?: return true
            val approval = access.decodeApproval(approvalText) ?: return true
            // verifyRecipientApproval checks the requester's signature and the owner's stored
            // grant for that exact requester. The owner must not call authorize() as if it were
            // the recipient; that local-self check would incorrectly reject every valid grant.
            if (!access.verifyRecipientApproval(approval, id, ensureLocalNodeId(), origin)) {
                emit("Rejected private-file request without valid owner grant and recipient-signed approval", containsPrivateContent = true)
                return true
            }
            val file = offlineLibrary.localFile(id) ?: return true
            val responseKey = "$id:$origin"
            if (activeLibraryResponses.size >= MAX_LIBRARY_RESPONSES || !activeLibraryResponses.add(responseKey)) return true
            Thread({
                try {
                    emit("Preparing recipient-specific E2EE private content for ${origin.take(8)}", containsPrivateContent = true)
                    if (!sendEncryptedPrivateOfflineContent(item, file, origin)) {
                        emit("Private content remains available locally; encrypted transfer did not complete", containsPrivateContent = true)
                    }
                } catch (error: Exception) {
                    emit("Private offline content transfer failed: ${error.message}", containsPrivateContent = true)
                } finally { activeLibraryResponses.remove(responseKey) }
            }, "meshnet-private-library-send").apply { isDaemon = true; start() }
            return true
        }
        if (plaintext.startsWith("~L1Q|")) {
            val fields = plaintext.split('|')
            if (fields.size != 2 || !fields[1].matches(Regex("[a-f0-9]{64}"))) return true
            val id = fields[1]
            // Legacy group-visible requests must never bypass a private-file grant.
            if (offlineLibrary.localItem(id)?.isPrivate == true) return true
            val file = offlineLibrary.localFile(id) ?: return true
            val responseKey = "$id:$origin"
            if (activeLibraryResponses.size >= MAX_LIBRARY_RESPONSES || !activeLibraryResponses.add(responseKey)) return true
            Thread({
                try {
                    emit("Serving explicitly published offline content: ${file.name}")
                    fileTransfer?.sendTo(origin, Uri.fromFile(file))
                } catch (error: Exception) {
                    emit("Offline content transfer failed: ${error.message}")
                } finally { activeLibraryResponses.remove(responseKey) }
            }, "meshnet-library-send").apply { isDaemon = true; start() }
            return true
        }
        return false
    }

    private fun authorizeIncomingOfflineTransfer(origin: String?, encodedDigest: String, permission: String): Boolean {
        val id = runCatching {
            val bytes = Base64.decode(encodedDigest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            require(bytes.size == 32)
            bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }.getOrNull() ?: return false
        val privateItem = offlineLibrary.items().firstOrNull { it.id == id && it.isPrivate }
        val access = privateFileAccessRuntime
        // Unknown/public digests are permitted only when no private grant history exists.
        // If a revoke/catalogue tombstone removed the private row, its persisted grant history
        // still identifies the digest as protected and prevents a public-transfer downgrade.
        if (privateItem == null) {
            // A private row can disappear before its separately directed revocation arrives.
            // While any owner-grant history exists for this digest, absence is not a public fallback.
            return access?.hasGrantRecord(id) != true
        }
        if (origin == null || privateItem.ownerId != origin) return false
        val required = runCatching { FilePermission.valueOf(permission) }.getOrNull() ?: return false
        return access?.authorize(id, origin, required) == true
    }

    private fun authorizeIncomingPrivateTransfer(origin: String?, fileId: String, permission: String): Boolean {
        if (origin == null || !fileId.matches(Regex("[a-f0-9]{64}"))) return false
        val item = offlineLibrary.localItem(fileId)
            ?: runCatching { offlineLibrary.remoteItem(fileId) }.getOrNull()
            ?: return false
        if (!item.isPrivate || item.ownerId != origin || (!item.local && item.origin != origin)) return false
        val required = runCatching { FilePermission.valueOf(permission) }.getOrNull() ?: return false
        return privateFileAccessRuntime?.authorize(fileId, origin, required) == true
    }

    private fun decryptIncomingPrivateEnvelope(fileId: String, origin: String?, encoded: ByteArray): ByteArray? {
        if (origin == null || !fileId.matches(Regex("[a-f0-9]{64}")) ||
            encoded.isEmpty() || encoded.size > MeshFileTransfer.MAX_FILE_BYTES) return null
        val envelope = com.meshnet.app.roadmap.PrivateContentEnvelopeCodec.decode(encoded) ?: return null
        if (envelope.fileId != fileId || envelope.ownerId != origin || envelope.recipientId != nodeId) return null
        return decryptPrivateContentEnvelope(envelope)
    }

    /**
     * Encrypts a private catalogue item for the single requester that supplied a valid,
     * owner-verified signed approval. A temporary envelope file is deleted after the durable
     * transfer attempt; only the recipient-specific AES-GCM envelope enters MeshFileTransfer.
     */
    private fun sendEncryptedPrivateOfflineContent(
        item: MeshOfflineLibrary.Item,
        source: java.io.File,
        recipientNodeId: String
    ): Boolean {
        // The source filename is presentation only; authorization is bound to the immutable
        // digest, private catalogue entry, and current owner identity.
        if (!item.local || !item.isPrivate || item.ownerId != ensureLocalNodeId()) return false
        if (!source.isFile || source.length() != item.size ||
            item.size !in 1..PRIVATE_CONTENT_MAX_BYTES.toLong()) return false
        val clear = runCatching { source.readBytes() }.getOrNull() ?: return false
        if (clear.size.toLong() != item.size || sha256Hex(clear) != item.id) {
            clear.fill(0)
            emit("Private source file failed its immutable content-ID check", containsPrivateContent = true)
            return false
        }
        val temporary = java.io.File(cacheDir, "mesh-private-${UUID.randomUUID()}.mnpe")
        return try {
            val envelope = encryptPrivateContentForRecipients(item.id, clear, listOf(recipientNodeId))
                ?.singleOrNull() ?: return false
            val encoded = com.meshnet.app.roadmap.PrivateContentEnvelopeCodec.encode(envelope) ?: return false
            if (encoded.size !in 1..MeshFileTransfer.MAX_FILE_BYTES) return false
            FileOutputStream(temporary).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            fileTransfer?.sendPrivateTo(recipientNodeId, item.id, Uri.fromFile(temporary), item.name) == true
        } catch (error: Exception) {
            emit("Encrypted private-file transfer failed: ${error.message}", containsPrivateContent = true)
            false
        } finally {
            clear.fill(0)
            temporary.delete()
        }
    }

    private fun sha256Hex(content: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(content).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun onOfflineFileCompleted(file: java.io.File) {
        val digest = runCatching {
            java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
        }.getOrNull()
        val item = offlineLibrary.items().firstOrNull {
            !it.local && it.id in pendingOfflineDownloadIds && it.id == digest && it.size == file.length()
        }
        if (item != null && offlineLibrary.completeDownload(item.id, file)) {
            pendingOfflineDownloadIds.remove(item.id)
            emit("Downloaded and verified offline content: ${item.name}", containsPrivateContent = item.isPrivate)
        }
    }

    private fun recordPeerConnection(transportName: String, address: String, connected: Boolean) {
        peerRegistry.setConnected(transportName, address, connected)
        if (connected && router != null) {
            announceOfflineLibrary()
            announceIpAddress()
            router?.sendEphemeral(IP_ADDRESS_QUERY)
            localMembershipJoin?.let { membershipSync?.publish(it) }
            membershipSync?.requestSync(force = true)
            publishCapabilityPreview(force = true)
            publishAuthenticatedRouteAdvertisements(force = true)
        }
        if (!connected) {
            val routeTransport = when (transportName) {
                "BLE/GATT" -> "BLE"
                "Wi-Fi Direct" -> "P2P"
                "Wi-Fi Aware" -> "AWARE"
                "Wi-Fi LAN" -> "LAN"
                else -> null
            }
            if (routeTransport != null) {
                val peer = "$routeTransport/$address"
                routeRegistry.removePeer(peer)
                linkQualityRegistry.remove(peer)
                publishAuthenticatedRouteAdvertisements(force = true)
            }
        }
        emit("$transportName peer ${if (connected) "connected" else "disconnected"}: $address")
    }

    private fun groupDeliveryPreferenceKey(groupId: String): String = "v7_group_delivery_${groupId}"

    private fun isExperimentalGroupDeliveryEnabled(): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        return getSharedPreferences("meshnet_group_delivery_preferences_v1", MODE_PRIVATE)
            .getBoolean(groupDeliveryPreferenceKey(groupId), false)
    }

    fun setExperimentalGroupDeliveryEnabled(enabled: Boolean): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        val store = groupMembershipStore ?: return false
        val prefs = getSharedPreferences("meshnet_group_delivery_preferences_v1", MODE_PRIVATE)
        val saved = prefs.edit().putBoolean(groupDeliveryPreferenceKey(groupId), enabled).commit()
        if (!saved) return false
        capabilityInventoryUpdatedAt = 0L
        publishCapabilityPreview(force = true)
        if (!enabled) emit("Experimental v7 group delivery disabled locally; new group messages use v6")
        else {
            val active = runCatching { store.roster(groupId).filter { it.status == "ACTIVE" } }.getOrDefault(emptyList())
            val ready = roadmapDeliveryRuntime?.capabilityInventory(
                active.map { com.meshnet.app.roadmap.ActiveGroupMemberIdentity(it.memberId, it.publicKey) },
                v7OptIn = true
            )?.v7DataTransfersEnabled == true
            emit(if (ready) "Experimental v7 group delivery enabled; all recorded ACTIVE recipients are ready" else
                "Experimental v7 group delivery opted in; sends are blocked until every recorded ACTIVE recipient is ready")
        }
        return true
    }

    private fun buildCurrentMembershipProjection(): com.meshnet.app.roadmap.MembershipProjection? {
        val join = localMembershipJoin ?: return null
        val store = groupMembershipStore ?: return null
        val events = runCatching { store.events(join.groupId) }.getOrNull() ?: return null
        val roster = runCatching { store.roster(join.groupId) }.getOrNull() ?: return null
        if (events.isEmpty() || roster.isEmpty()) return null
        val complete = roster.none { it.status == "INCOMPLETE" || it.status == "CONFLICTED" }
        val active = roster.filter { it.status == "ACTIVE" }
        val joins = events.groupBy { it.memberId }.mapNotNull { (memberId, memberEvents) ->
            val latest = memberEvents.maxByOrNull { it.counter } ?: return@mapNotNull null
            if (latest.type != MeshMembershipEvent.JOIN) return@mapNotNull null
            memberId to latest.createdAt
        }.toMap()
        val members = active.map { member ->
            val joinedAt = joins[member.memberId] ?: return null
            com.meshnet.app.roadmap.MembershipMember(member.memberId, member.publicKey, joinedAt)
        }
        return com.meshnet.app.roadmap.MembershipProjection(
            groupId = join.groupId,
            generation = events.size.toLong(),
            complete = complete,
            conflicted = roster.any { it.status == "CONFLICTED" },
            observedAt = System.currentTimeMillis(),
            members = members
        )
    }

    /**
     * Publishes a signed, short-lived capability statement over the authenticated v6 ephemeral
     * overlay. It advertises v6 preview unless the user explicitly opts this group into v7.
     */
    @Synchronized
    private fun publishCapabilityPreview(force: Boolean = false) {
        val activeRouter = router ?: return
        val runtime = roadmapDeliveryRuntime ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastCapabilityPreviewAt < CAPABILITY_PREVIEW_INTERVAL_MS) return
        val optedIn = isExperimentalGroupDeliveryEnabled()
        val encoded = runtime.createCapabilityPreview(enableV7 = optedIn, now = now) ?: return
        val chunks = V7TransferChunker.encode(V7TransferKind.CAPABILITY, encoded) ?: return
        var accepted = 0
        chunks.forEach { chunk -> if (runCatching { activeRouter.sendEphemeral(chunk) }.getOrDefault(false)) accepted++ }
        if (accepted > 0) {
            lastCapabilityPreviewAt = now
            if (accepted == chunks.size) emit(if (optedIn) "Signed v7 capability profile broadcast; sends remain blocked until every recipient is ready" else "Signed v6 capability preview broadcast; v7 group delivery remains off")
            else emit("Capability preview partially queued ($accepted/${chunks.size}); it will retry on a later service tick")
        }
    }

    private fun acceptCapabilityPreview(
        outerOrigin: String,
        announcement: com.meshnet.app.roadmap.V7CapabilityAnnouncement
    ): Boolean {
        val groupId = localMembershipJoin?.groupId ?: return false
        val store = groupMembershipStore ?: return false
        val member = store.roster(groupId).singleOrNull {
            it.memberId == outerOrigin && it.status == "ACTIVE"
        } ?: return false
        val accepted = roadmapDeliveryRuntime?.acceptCapabilityPreview(
            outerOrigin, announcement, member.publicKey
        ) == true
        if (accepted) {
            capabilityInventoryUpdatedAt = 0L
            emit("Authenticated capability profile recorded for member ${outerOrigin.take(8)}…")
        }
        return accepted
    }

    /** Resolves the local sender from the signed, locally observed membership projection. */
    private fun requireActiveLocalMessageMember(): Set<String> {
        val join = localMembershipJoin ?: throw SecurityException("Join the active group before sending messages")
        val identity = deviceIdentity ?: throw SecurityException("Device identity is unavailable")
        val store = groupMembershipStore ?: throw SecurityException("Group membership is unavailable")
        val roster = store.roster(join.groupId)
        val active = roster.filter { it.status == "ACTIVE" }.map { it.memberId }.toSet()
        val local = roster.singleOrNull { it.memberId == identity.nodeId && it.status == "ACTIVE" }
            ?: throw SecurityException("Local device is not ACTIVE in the signed local membership roster")
        if (local.publicKey != identity.publicKey || identity.nodeId != nodeId) {
            throw SecurityException("Local membership identity does not match the active device key")
        }
        return active
    }

    fun sendMessage(message: String): Boolean {
        val activeRouter = router ?: throw IllegalStateException("Mesh service is not ready")
        val activeMembers = requireActiveLocalMessageMember()
        val actor = deviceIdentity?.nodeId ?: throw SecurityException("Device identity is unavailable")
        val acl = com.meshnet.app.roadmap.ConversationAcl(
            conversationId = localMembershipJoin?.groupId ?: throw SecurityException("No active group"),
            group = true, ownerId = actor, members = activeMembers, moderators = emptySet(), directPeer = null
        )
        if (!com.meshnet.app.roadmap.GroupAclAndDirectAcl.allowed(
                acl, actor, com.meshnet.app.roadmap.MessageAction.SEND
            )) throw SecurityException("Group ACL denied message send")
        if (!isExperimentalGroupDeliveryEnabled()) {
            // Calling sendMessage is the user's explicit choice to use the group's current
            // best-effort transport. The v6 path is never used for v7 receipts or reliable sends.
            val allowed = com.meshnet.app.roadmap.V6Interoperability.allowed(
                com.meshnet.app.roadmap.V6Interoperability.Action.BEST_EFFORT_BROADCAST,
                explicitUserChoice = true,
                hasV7Snapshot = false
            )
            if (!allowed) throw SecurityException("Legacy group broadcast is not permitted for this action")
            return activeRouter.sendMessage(message)
        }
        require(message.toByteArray(Charsets.UTF_8).size in 1..16_384) { "Experimental v7 group message must be 1..16384 UTF-8 bytes" }
        val runtime = roadmapDeliveryRuntime ?: throw IllegalStateException("v7 group delivery storage is unavailable; refusing protocol downgrade")
        val projection = buildCurrentMembershipProjection()
            ?: throw SecurityException("A complete, conflict-free local membership projection is required")
        val fingerprints = projection.members.filterNot { it.memberId == actor }.associate { member ->
            member.memberId to com.meshnet.app.roadmap.RoadmapPrimitives.sha256(member.publicKey.toByteArray(Charsets.UTF_8))
        }
        val result = runtime.sendGroupMessage(
            messageId = java.util.UUID.randomUUID().toString().replace("-", ""),
            projection = projection,
            peerFingerprints = fingerprints,
            requiredFeatures = com.meshnet.app.roadmap.V7CapabilityProfile.REQUIRED_FEATURES,
            plaintext = message.toByteArray(Charsets.UTF_8),
            expiresAt = System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L
        )
        return when (result) {
            com.meshnet.app.roadmap.GroupDeliveryServiceIntegration.SendResult.DISPATCHED -> {
                emit("Experimental v7 group message durably queued; awaiting per-member receipts")
                true
            }
            com.meshnet.app.roadmap.GroupDeliveryServiceIntegration.SendResult.DISPATCH_FAILED -> {
                emit("Experimental v7 group message is durably queued; transport dispatch will retry")
                true
            }
            com.meshnet.app.roadmap.GroupDeliveryServiceIntegration.SendResult.WAITING_CAPABILITIES ->
                throw IllegalStateException("Every recorded ACTIVE recipient must opt in and advertise the complete signed v7 profile; no v6 downgrade was attempted")
            com.meshnet.app.roadmap.GroupDeliveryServiceIntegration.SendResult.STALE_MEMBERSHIP ->
                throw SecurityException("Group membership is stale, incomplete, or conflicted")
            else -> throw IllegalStateException("Experimental v7 group message was not queued: $result")
        }
    }

    fun sendDirectMessage(destinationNodeId: String, message: String): Boolean {
        val activeRouter = router ?: throw IllegalStateException("Mesh service is not ready")
        requireActiveLocalMessageMember()
        val actor = deviceIdentity?.nodeId ?: throw SecurityException("Device identity is unavailable")
        if (!com.meshnet.app.roadmap.V6Interoperability.allowed(
                com.meshnet.app.roadmap.V6Interoperability.Action.DIRECT_UNICAST,
                explicitUserChoice = true,
                hasV7Snapshot = false
            )) throw SecurityException("Direct unicast transport is not permitted")
        require(destinationNodeId.matches(Regex("[A-Za-z0-9_-]{1,32}")) && destinationNodeId != actor) {
            "Invalid or local direct-message destination"
        }
        val acl = com.meshnet.app.roadmap.ConversationAcl(
            conversationId = "direct:$actor:$destinationNodeId", group = false, ownerId = actor,
            members = setOf(actor, destinationNodeId), moderators = emptySet(), directPeer = actor
        )
        if (!com.meshnet.app.roadmap.GroupAclAndDirectAcl.allowed(
                acl, actor, com.meshnet.app.roadmap.MessageAction.SEND
            )) throw SecurityException("Direct-message ACL denied message send")
        val queued = activeRouter.sendMessageTo(destinationNodeId, message, notify = false)
        emit(
            if (queued) "Direct message encrypted and queued" else "Direct message could not be queued",
            containsPrivateContent = true
        )
        return queued
    }

    /** Sends transient packet-plane frames without placing them in the durable outbox. */
    private fun sendEphemeralMeshFrameToPeer(frame: ByteArray, peer: String): Boolean {
        val separator = peer.indexOf('/')
        if (separator <= 0 || separator == peer.lastIndex) return false
        val transportName = peer.substring(0, separator)
        val address = peer.substring(separator + 1)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val accepted = when (transportName) {
            "BLE" -> transport?.sendToPeer(frame, address) == true
            "P2P" -> wifiTransport?.sendToPeer(frame, address) == true
            "AWARE" -> wifiAwareTransport?.sendToPeer(frame, address) == true
            "LAN" -> wifiLanTransport?.sendToPeer(frame, address) == true
            else -> false
        }
        linkQualityRegistry.record(peer, accepted, android.os.SystemClock.elapsedRealtime() - startedAt)
        return accepted
    }

    private fun sendMeshFrameToPeer(frame: ByteArray, peer: String): Boolean {
        val separator = peer.indexOf('/')
        if (separator <= 0 || separator == peer.lastIndex) return false
        if (!outbox.containsFrame(frame) && !outbox.enqueue(frame)) return false
        val transportName = peer.substring(0, separator)
        val address = peer.substring(separator + 1)
        if (transportName == "GLOBAL") {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val accepted = queueGlobalBridgeFrame(frame, address)
            linkQualityRegistry.record(peer, accepted, android.os.SystemClock.elapsedRealtime() - startedAt)
            return accepted
        }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val accepted = when (transportName) {
            "BLE" -> transport?.sendToPeer(frame, address) == true
            "P2P" -> wifiTransport?.sendToPeer(frame, address) == true
            "AWARE" -> wifiAwareTransport?.sendToPeer(frame, address) == true
            "LAN" -> wifiLanTransport?.sendToPeer(frame, address) == true
            else -> false
        }
        linkQualityRegistry.record(peer, accepted, android.os.SystemClock.elapsedRealtime() - startedAt)
        if (accepted && runCatching { MeshFrame.decode(frame).kind == MeshFrame.KIND_ACK }.getOrDefault(false)) {
            outbox.retireAcknowledgement(frame)
        }
        return accepted
    }

    private fun sendMeshFrameToOthers(frame: ByteArray, ingress: String?, durable: Boolean = true): Boolean {
        if (durable && !outbox.containsFrame(frame) && !outbox.enqueue(frame)) return false
        val globalAccepted = if (durable) queueGlobalBridgeFrame(frame) else false
        val separator = ingress?.indexOf('/') ?: -1
        val ingressTransport = if (separator > 0) ingress!!.substring(0, separator) else null
        val ingressAddress = if (separator > 0) ingress!!.substring(separator + 1) else ingress
        val bleSent = transport?.sendToPeers(frame, if (ingressTransport == "BLE") ingressAddress else null) == true
        val p2pSent = wifiTransport?.sendToPeers(frame, if (ingressTransport == "P2P") ingressAddress else null) == true
        val awareSent = wifiAwareTransport?.sendToPeers(frame, if (ingressTransport == "AWARE") ingressAddress else null) == true
        val lanSent = wifiLanTransport?.sendToPeers(frame, if (ingressTransport == "LAN") ingressAddress else null) == true
        val accepted = bleSent || p2pSent || awareSent || lanSent || globalAccepted
        if (durable && (bleSent || p2pSent || awareSent || lanSent) && runCatching { MeshFrame.decode(frame).kind == MeshFrame.KIND_ACK }.getOrDefault(false)) {
            outbox.retireAcknowledgement(frame)
        }
        return accepted
    }

    fun offlineWalletAddress(): String = offlineWallet.address()

    @Synchronized
    fun sendOfflinePayment(recipientAddress: String, amountMinor: Long): Boolean {
        router ?: throw IllegalStateException("Start the offline mesh before sending a wallet transfer")
        val voucher = offlineWallet.createPayment(recipientAddress, amountMinor)
        val transferId = org.json.JSONObject(voucher).getString("id")
        offlineWallet.recordOutgoing(voucher)
        val queued = sendOfflineWalletEnvelope(OFFLINE_PAYMENT_PREFIX, transferId, voucher)
        if (queued) emit("Signed offline transfer queued · waiting for a signed recipient acknowledgement")
        return queued
    }

    /** Requeue unchanged signed vouchers whose recipient acknowledgement has not arrived. */
    @Synchronized
    fun retryPendingOfflinePayments(): Int {
        router ?: throw IllegalStateException("Start the offline mesh before retrying wallet transfers")
        val pending = offlineWallet.pendingOutgoingVouchers()
        var queued = 0
        pending.forEach { voucher ->
            if (sendOfflineWalletEnvelope(OFFLINE_PAYMENT_PREFIX, voucher.id, voucher.payload)) queued++
        }
        emit("Requeued $queued of ${pending.size} unconfirmed offline wallet transfers")
        return queued
    }

    private fun retryPendingOfflineWalletTransfers() {
        val now = System.currentTimeMillis()
        if (now - lastWalletRetryAt < WALLET_AUTO_RETRY_INTERVAL_MS) return
        lastWalletRetryAt = now
        val pending = runCatching { offlineWallet.pendingOutgoingVouchers() }.getOrDefault(emptyList())
        pending.forEach { voucher ->
            if (sendOfflineWalletEnvelope(OFFLINE_PAYMENT_PREFIX, voucher.id, voucher.payload)) {
                emit("Retrying unconfirmed offline wallet transfer " + voucher.id.take(8))
            }
        }
    }

    private fun sendOfflineWalletEnvelope(prefix: String, transferId: String, payload: String): Boolean {
        val activeRouter = router ?: return false
        val encoded = android.util.Base64.encodeToString(
            payload.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val chunks = encoded.chunked(OFFLINE_PAYMENT_CHUNK_SIZE)
        require(chunks.size in 1..MAX_OFFLINE_PAYMENT_CHUNKS) { "Offline wallet envelope is too large" }
        for ((index, chunk) in chunks.withIndex()) {
            val message = "$prefix|$transferId|$index|${chunks.size}|$chunk"
            if (message.toByteArray(Charsets.UTF_8).size > 120 || !activeRouter.sendMessage(message)) {
                emit("Offline wallet envelope queued only partially; it remains unconfirmed")
                return false
            }
        }
        return true
    }

    private fun handleRouterMessage(message: String) {
        if (!message.startsWith("$OFFLINE_PAYMENT_PREFIX|") && !message.startsWith("$OFFLINE_ACK_PREFIX|")) {
            emit(message)
            return
        }
        try {
            val fields = message.split('|', limit = 5)
            require(fields.size == 5 && fields[0] in setOf(OFFLINE_PAYMENT_PREFIX, OFFLINE_ACK_PREFIX)) {
                "Malformed offline wallet packet"
            }
            val isAcknowledgement = fields[0] == OFFLINE_ACK_PREFIX
            val transferId = fields[1]
            require(transferId.length in 1..64) { "Invalid offline wallet transfer ID" }
            val index = fields[2].toInt()
            val count = fields[3].toInt()
            require(count in 1..MAX_OFFLINE_PAYMENT_CHUNKS && index in 0 until count) {
                "Invalid offline wallet chunk index"
            }
            require(
                fields[4].isNotEmpty() &&
                    fields[4].length <= OFFLINE_PAYMENT_CHUNK_SIZE &&
                    (index == count - 1 || fields[4].length == OFFLINE_PAYMENT_CHUNK_SIZE)
            ) { "Offline wallet chunk has an invalid length" }
            val now = System.currentTimeMillis()
            val expired = pendingOfflinePayments.entries.removeAll { now - it.value.createdAt > WALLET_ENVELOPE_TTL_MS }
            val state = pendingOfflinePayments[transferId]
            val envelope = if (state == null) {
                require(pendingOfflinePayments.size < MAX_PENDING_OFFLINE_PAYMENTS) {
                    "Too many pending offline wallet transfers"
                }
                PendingOfflineWalletEnvelope(count, fields[0], mutableMapOf(), now)
                    .also { pendingOfflinePayments[transferId] = it }
            } else {
                require(state.count == count && state.prefix == fields[0]) { "Offline wallet envelope metadata changed" }
                state
            }
            val previous = envelope.chunks[index]
            require(previous == null || previous == fields[4]) { "Conflicting duplicate wallet chunk" }
            envelope.chunks[index] = fields[4]
            persistPendingOfflinePayments()
            if (envelope.chunks.size == count) {
                val encoded = (0 until count).joinToString("") {
                    envelope.chunks[it] ?: error("Offline wallet transfer is incomplete")
                }
                val payload = String(
                    android.util.Base64.decode(encoded, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP),
                    Charsets.UTF_8
                )
                validateOfflineWalletEnvelopeId(transferId, payload, isAcknowledgement)
                if (isAcknowledgement) {
                    val acknowledgementJson = org.json.JSONObject(payload)
                    if (acknowledgementJson.optString("sender") != offlineWallet.address()) {
                        pendingOfflinePayments.remove(transferId)
                        persistPendingOfflinePayments()
                        return
                    }
                    val acknowledged = offlineWallet.acceptAcknowledgement(payload)
                    emit("Recipient acknowledgement verified · ${acknowledged.amountMinor} minor units · ${acknowledged.recipient.take(12)}…")
                } else {
                    val json = org.json.JSONObject(payload)
                    if (json.optString("recipient") != offlineWallet.address()) {
                        pendingOfflinePayments.remove(transferId)
                        persistPendingOfflinePayments()
                        return
                    }
                    val receiptId = json.getString("id")
                    val receipt = try {
                        offlineWallet.acceptPayment(payload)
                    } catch (error: IllegalArgumentException) {
                        if (error.message?.contains("already imported on this device") == true) {
                            offlineWallet.receiptById(receiptId) ?: throw error
                        } else throw error
                    }
                    emit("Offline wallet receipt verified and saved · ${receipt.amountMinor} minor units · ${receipt.sender.take(12)}…")
                    val acknowledgement = offlineWallet.createAcknowledgement(receipt)
                    if (sendOfflineWalletEnvelope(OFFLINE_ACK_PREFIX, receipt.id, acknowledgement)) {
                        emit("Signed recipient acknowledgement queued")
                    }
                }
                pendingOfflinePayments.remove(transferId)
                persistPendingOfflinePayments()
            }
        } catch (error: Exception) {
            emit("Rejected offline wallet envelope: ${error.message ?: "invalid packet"}")
        }
    }

    fun sendFile(uri: Uri): Boolean {
        val transfer = fileTransfer ?: throw IllegalStateException("Mesh service is not ready")
        return transfer.send(uri)
    }

    fun cancelFileTransfers(): Boolean = fileTransfer?.cancelOutgoing() ?: false

    fun latestReceivedVoiceNote(): java.io.File? = fileTransfer?.latestVoiceNote()
    fun isLiveVoiceActive(): Boolean = liveVoiceCall?.isActive() == true

    fun startLiveVoiceCall(): String {
        val call = liveVoiceCall ?: throw IllegalStateException("Mesh service is not ready")
        promoteForMicrophone()
        return try { call.startOutgoing() } catch (error: Exception) {
            demoteMicrophoneForeground()
            throw error
        }
    }

    fun joinIncomingLiveVoiceCall(): String {
        val call = liveVoiceCall ?: throw IllegalStateException("Mesh service is not ready")
        promoteForMicrophone()
        return try { call.joinIncoming() } catch (error: Exception) {
            demoteMicrophoneForeground()
            throw error
        }
    }

    fun endLiveVoiceCall() {
        liveVoiceCall?.end()
        demoteMicrophoneForeground()
    }

    private fun promoteForMicrophone() {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID, notification("MeshNet live voice active"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        }
    }

    private fun demoteMicrophoneForeground() {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification("MeshNet running"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    fun discoverWifiDirect() {
        wifiAwareTransport?.stop()
        val wifi = wifiTransport ?: throw IllegalStateException("Wi-Fi Direct is not ready")
        wifi.start()
        wifi.discover()
    }
    fun createWifiDirectGroup() {
        wifiAwareTransport?.stop()
        val wifi = wifiTransport ?: throw IllegalStateException("Wi-Fi Direct is not ready")
        wifi.start()
        wifi.createGroup()
    }
    fun connectWifiDirect(address: String) {
        wifiAwareTransport?.stop()
        val wifi = wifiTransport ?: throw IllegalStateException("Wi-Fi Direct is not ready")
        wifi.start()
        wifi.connect(address)
    }
    fun resumeWifiAware() {
        wifiTransport?.stop()
        wifiAwareTransport?.start() ?: throw IllegalStateException("Wi-Fi Aware is not ready")
    }

    /**
     * Starts an Android-managed local-only hotspot for nearby MeshNet devices.
     * Android owns the radio lifecycle and credentials; the passphrase is returned only
     * to the foreground Activity that explicitly requested it and is never logged/notified.
     */
    @Synchronized
    fun startLocalOnlyHotspot(onReady: (String, String) -> Unit) {
        check(router != null && serviceSessionState == ServiceSessionState.CONNECTED) {
            "Start the local MeshNet session before creating a hotspot"
        }
        localHotspotReservation?.let {
            val ssid = localHotspotSsid ?: throw IllegalStateException("Local hotspot SSID is unavailable")
            val passphrase = localHotspotPassphrase ?: ""
            onReady(ssid, passphrase)
            return
        }
        if (localHotspotStarting) {
            localHotspotReadyListener = onReady
            emit("Local-only hotspot startup is already in progress")
            return
        }
        val manager = getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("Android Wi-Fi service is unavailable")
        localHotspotStarting = true
        localHotspotReadyListener = onReady
        localHotspotGeneration += 1L
        val generation = localHotspotGeneration
        try {
            manager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                    val credentials = runCatching {
                        @Suppress("DEPRECATION")
                        val credentials = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val config = reservation.softApConfiguration
                            (config.ssid ?: throw IllegalStateException("Android did not return hotspot SSID")) to (config.passphrase ?: "")
                        } else {
                            val config = reservation.wifiConfiguration
                                ?: throw IllegalStateException("Android did not return hotspot configuration")
                            config.SSID.trim('"') to (config.preSharedKey ?: "")
                        }
                        require(MeshLocalHotspotPolicy.hasProtectedCredentials(credentials.first, credentials.second)) {
                            "Android did not provide a WPA-protected local hotspot configuration"
                        }
                        credentials
                    }.getOrElse { error ->
                        runCatching { reservation.close() }
                        synchronized(this@MeshForegroundService) {
                            if (localHotspotGeneration == generation) {
                                localHotspotStarting = false
                                localHotspotReadyListener = null
                            }
                        }
                        if (localHotspotGeneration == generation) {
                            emit("Local-only hotspot credentials could not be read: ${error.message}")
                        }
                        return
                    }
                    val callback = synchronized(this@MeshForegroundService) {
                        if (localHotspotGeneration != generation ||
                            router == null || serviceSessionState != ServiceSessionState.CONNECTED) {
                            runCatching { reservation.close() }
                            if (localHotspotGeneration == generation) {
                                localHotspotStarting = false
                                localHotspotReadyListener = null
                            }
                            null
                        } else {
                            localHotspotReservation = reservation
                            localHotspotSsid = credentials.first
                            localHotspotPassphrase = credentials.second
                            localHotspotStarting = false
                            localHotspotReadyListener.also { localHotspotReadyListener = null }
                        }
                    }
                    if (callback == null) return
                    emit("Android local-only hotspot is ready; this network has no Internet uplink")
                    runCatching { callback(credentials.first, credentials.second) }
                        .onFailure { error ->
                            emit("Hotspot is running, but credentials could not be shown in the app: ${error.message}")
                        }
                }

                override fun onStopped() {
                    val current = synchronized(this@MeshForegroundService) {
                        if (localHotspotGeneration != generation) false else {
                            localHotspotReservation = null
                            localHotspotSsid = null
                            localHotspotPassphrase = null
                            localHotspotStarting = false
                            localHotspotReadyListener = null
                            true
                        }
                    }
                    if (current) emit("Android local-only hotspot stopped by the system or user")
                }

                override fun onFailed(reason: Int) {
                    val current = synchronized(this@MeshForegroundService) {
                        if (localHotspotGeneration != generation) false else {
                            localHotspotStarting = false
                            localHotspotReadyListener = null
                            true
                        }
                    }
                    if (!current) return
                    val detail = when (reason) {
                        ERROR_NO_CHANNEL -> "no compatible Wi-Fi channel"
                        ERROR_INCOMPATIBLE_MODE -> "Wi-Fi is in an incompatible operating mode"
                        ERROR_TETHERING_DISALLOWED -> "Android or device policy disallows local tethering"
                        else -> "Android could not create the local Wi-Fi network (code $reason)"
                    }
                    emit("Local-only hotspot unavailable: $detail")
                }
            }, Handler(Looper.getMainLooper()))
        } catch (error: Exception) {
            if (localHotspotGeneration == generation) {
                localHotspotStarting = false
                localHotspotReadyListener = null
            }
            throw error
        }
    }

    @Synchronized
    fun stopLocalOnlyHotspot() {
        val reservation = localHotspotReservation
        val wasStarting = localHotspotStarting
        localHotspotGeneration += 1L
        localHotspotReservation = null
        localHotspotSsid = null
        localHotspotPassphrase = null
        localHotspotReadyListener = null
        localHotspotStarting = false
        runCatching { reservation?.close() }
            .onFailure { emit("Android local-only hotspot could not be released: ${it.message}") }
        if (reservation != null || wasStarting) emit("MeshNet local-only hotspot stop requested")
    }

    private fun startMesh(passphrase: String) {
        capabilityInventoryUpdatedAt = 0L
        capabilityInventoryJson = "{}"
        val identity = try {
            deviceIdentity ?: MeshDeviceIdentity.loadOrCreate(this).also { deviceIdentity = it }
        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            emit("Device identity could not be unlocked or created: ${error.message}")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        nodeId = identity.nodeId
        val crypto = try {
            MeshCrypto(passphrase.toCharArray())
        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            emit(error.message ?: "Invalid group passphrase")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        try {
            // The content catalogue, blobs, pending downloads and revocation tombstones are
            // isolated per derived group ID. Never reuse the unassigned or another group's store.
            offlineLibrary = MeshOfflineLibrary(this, crypto.groupId, quotaGuard = { incomingBytes, usedBytes, now ->
                val owner = nodeId
                val quota = StorageQuota(
                    ownerId = owner,
                    maxBytes = MeshOfflineLibrary.MAX_STORAGE_BYTES,
                    usedBytes = usedBytes,
                    expiresAt = Long.MAX_VALUE
                )
                QuotaExpiryAndBackup.canStore(quota, incomingBytes, now)
            })
            roadmapDeliveryRuntime = runCatching {
                AndroidGroupDeliveryRuntime(outbox, crypto.groupId, identity, crypto)
            }.onFailure { error ->
                emit("Reliable v7 group-delivery persistence is unavailable; v6 remains active: ${error.message}")
            }.getOrNull()
            groupPolicyJournal = roadmapDeliveryRuntime?.let { runtime ->
                com.meshnet.app.roadmap.SignedGroupPolicyJournal(runtime.blobs, expectedGroupId = crypto.groupId)
            }
            deviceTrustRuntime = roadmapDeliveryRuntime?.let { runtime ->
                runCatching { AndroidDeviceTrustRuntime(crypto.groupId, identity, runtime.blobs) }
                    .onFailure { error -> emit("Encrypted owner-device trust cache is unavailable: ${error.message}") }
                    .getOrNull()
            }
            if (roadmapDeliveryRuntime != null) {
                emit("Encrypted group policy journal and signed v7 message stores initialized; experimental v7 remains opt-in")
            }
            pendingOfflineDownloadIds.clear()
            offlineLibrary.items().filter { it.pending }.forEach { pendingOfflineDownloadIds.add(it.id) }

            val membershipStore = MeshGroupMembershipStore(this)
            groupMembershipStore = membershipStore
            routeControlPreferences = getSharedPreferences(ROUTE_CONTROL_PREFERENCES, MODE_PRIVATE)
            authenticatedRouteControl = AuthenticatedRouteControlPlane(
                verifier = { route ->
                    val activeMember = runCatching { membershipStore.roster(crypto.groupId).singleOrNull {
                        it.memberId == route.origin && it.status == "ACTIVE"
                    } }.getOrNull()
                    activeMember != null && MeshDeviceIdentity.verifyPublicKeyBinding(activeMember.publicKey, route.origin) &&
                        AuthenticatedRouteAdvertisementCodec.verify(activeMember.publicKey, route)
                },
                watermarkStore = object : RouteSequenceWatermarkStore {
                    private fun key(origin: String, destination: String): String {
                        val material = "${crypto.groupId}\u0000$origin\u0000$destination".toByteArray(Charsets.UTF_8)
                        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(material)
                            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        return "$RECEIVED_ROUTE_SEQUENCE_PREFIX$digest"
                    }
                    override fun lastSequence(origin: String, destination: String): Long =
                        routeControlPreferences.getLong(key(origin, destination), 0L)
                    override fun recordSequence(origin: String, destination: String, sequence: Long): Boolean =
                        synchronized(routeControlPreferences) {
                            val preferenceKey = key(origin, destination)
                            val previous = routeControlPreferences.getLong(preferenceKey, 0L)
                            if (sequence <= previous || sequence <= 0L) return@synchronized false
                            val tracked = routeControlPreferences.all.keys.count { it.startsWith(RECEIVED_ROUTE_SEQUENCE_PREFIX) }
                            if (previous == 0L && tracked >= MAX_RECEIVED_ROUTE_SEQUENCE_RECORDS) return@synchronized false
                            routeControlPreferences.edit().putLong(preferenceKey, sequence).commit()
                        }
                }
            )
            val localCounter = membershipStore.events(crypto.groupId)
                .filter { it.memberId == nodeId }
                .maxOfOrNull { it.counter }?.plus(1L) ?: 1L
            val localJoin = MeshMembershipEvent.create(
                identity, crypto.groupId, localCounter, MeshMembershipEvent.JOIN
            )
            membershipStore.append(localJoin)
            localMembershipJoin = localJoin
            privateFileAccessRuntime = roadmapDeliveryRuntime?.let { runtime ->
                runCatching {
                    AndroidPrivateFileAccessRuntime(crypto.groupId, identity, runtime.blobs, membershipStore)
                }.onFailure { error -> emit("Private-file grant storage is unavailable; private transfers remain blocked: ${error.message}", containsPrivateContent = true) }
                    .getOrNull()
            }
            fileTransfer = MeshFileTransfer(
                context = this,
                sendMessage = { text -> router?.sendMessage(text) ?: false },
                onEvent = ::emit,
                canQueueBatch = outbox::canAcceptBatch,
                onCompleted = ::onOfflineFileCompleted,
                sendMessageTo = { destination, text -> router?.sendMessageTo(destination, text, notify = false) == true },
                localNodeId = nodeId,
                authorizeIncoming = ::authorizeIncomingOfflineTransfer,
                authorizePrivateIncoming = ::authorizeIncomingPrivateTransfer,
                decryptPrivateEnvelope = ::decryptIncomingPrivateEnvelope,
                onPrivateEvent = { message -> emit(message, containsPrivateContent = true) }
            )
            router = MeshRouter(
                nodeId = nodeId,
                crypto = crypto,
                send = { frame ->
                    if (!outbox.enqueue(frame)) {
                        emit("Outbox is full or frame is invalid; message was not queued")
                        false
                    } else {
                        // Persist the local copy first, then optionally hand the same authenticated frame
                        // to the global E2EE relay spool. The bridge never accepts EPHEMERAL/media frames.
                        val globalAccepted = queueGlobalBridgeFrame(frame)
                        // A receipt has no ACK-of-ACK. Once a connected peer accepts it into
                        // an available local transport write queue, retain only the ability to regenerate it
                        // when the original message is seen again.
                        val bleAccepted = transport?.sendToPeers(frame) == true
                        val wifiAccepted = wifiTransport?.sendToPeers(frame) == true
                        val awareAccepted = wifiAwareTransport?.sendToPeers(frame) == true
                        val lanAccepted = wifiLanTransport?.sendToPeers(frame) == true
                        if (bleAccepted || wifiAccepted || awareAccepted || lanAccepted) outbox.retireAcknowledgement(frame)
                        bleAccepted || wifiAccepted || awareAccepted || lanAccepted || globalAccepted || outbox.containsFrame(frame)
                    }
                },
                onMessage = ::emit,
                hasReceived = outbox::hasReceived,
                markReceived = outbox::markReceived,
                acknowledge = outbox::acknowledge,
                validateAcknowledgement = outbox::receiptMatches,
                recordDestination = outbox::recordDestination,
                forgetDestination = outbox::forgetDestination,
                identity = identity,
                authorizeInboundFrame = { frame, plaintext, _ ->
                    // A verified self-asserted device signature is necessary but not sufficient:
                    // regular traffic must also match one ACTIVE member's exact enrolled key.
                    // The only bootstrap exception is the signed membership anti-entropy control
                    // plane; it can replicate membership events but cannot carry user messages.
                    val rows = runCatching {
                        groupMembershipStore?.roster(crypto.groupId).orEmpty().filter { it.memberId == frame.origin }
                    }.getOrDefault(emptyList())
                    when (rows.size) {
                        0 -> frame.kind == MeshFrame.KIND_EPHEMERAL && plaintext.startsWith("~GM2|")
                        1 -> {
                            val member = rows.single()
                            val keyBound = member.publicKey == frame.deviceKey &&
                                MeshDeviceIdentity.verifyPublicKeyBinding(member.publicKey, frame.origin)
                            when (member.status) {
                                "ACTIVE" -> if (plaintext.startsWith(MeshWifiLanHandshake.REQUEST_PREFIX) ||
                                    plaintext.startsWith(MeshWifiLanHandshake.RESPONSE_PREFIX)) {
                                    MeshWifiLanPolicy.mayAdmitLanHandshake(member.status, keyBound)
                                } else keyBound
                                // An incomplete replica may receive only membership sync pages so
                                // anti-entropy can repair the local projection; no application data.
                                "INCOMPLETE" -> keyBound && frame.kind == MeshFrame.KIND_EPHEMERAL &&
                                    plaintext.startsWith("~GM2|")
                                else -> false
                            }
                        }
                        else -> false
                    }
                },
                onFramePayload = { origin, plaintext ->
                    handleOfflineLibraryPayload(origin, plaintext) || fileTransfer?.accept(origin, plaintext) == true
                },
                onPayload = { plaintext ->
                    if (plaintext.startsWith("$OFFLINE_PAYMENT_PREFIX|") || plaintext.startsWith("$OFFLINE_ACK_PREFIX|")) {
                        handleRouterMessage(plaintext)
                        true
                    } else false
                },
                sendEphemeralFrame = { frame ->
                    val bleSent = transport?.sendToPeers(frame) == true
                    val p2pSent = wifiTransport?.sendToPeers(frame) == true
                    val awareSent = wifiAwareTransport?.sendToPeers(frame) == true
                    val lanSent = wifiLanTransport?.sendToPeers(frame) == true
                    bleSent || p2pSent || awareSent || lanSent
                },
                onEphemeralPayload = { origin, plaintext ->
                    if (membershipSync?.accept(origin, plaintext) != true) {
                        handleEphemeralPayload(origin, plaintext)
                    }
                },
                sendRelay = { frame, ingress ->
                    sendMeshFrameToOthers(frame, ingress)
                    val queued = outbox.containsFrame(frame)
                    if (queued) emit("Relay frame remains durable until a transport can accept it")
                    else emit("Relay frame could not be stored in the durable outbox")
                    queued
                },
                sendEphemeralRelay = { frame, ingress -> sendMeshFrameToOthers(frame, ingress, durable = false) },
                resolveNextHops = routeRegistry::nextHopsFor,
                sendToPeer = ::sendMeshFrameToPeer,
                sendEphemeralToPeer = ::sendEphemeralMeshFrameToPeer,
                onRouteObserved = { path, ingress ->
                    if (routeRegistry.observe(path, ingressPeer = ingress)) emit("Observed mesh route: ${path.joinToString(" → ")}")
                    val remoteOrigin = path.firstOrNull()
                    val activeMember = remoteOrigin?.let { memberId ->
                        runCatching { groupMembershipStore?.roster(crypto.groupId)?.singleOrNull { it.memberId == memberId && it.status == "ACTIVE" } }
                            .getOrNull()
                    }
                    if (remoteOrigin != null && activeMember != null && ingress != null &&
                        MeshDeviceIdentity.verifyPublicKeyBinding(activeMember.publicKey, remoteOrigin) &&
                        routeRegistry.observeAuthenticatedNeighbor(nodeId, remoteOrigin, ingress)) {
                        publishAuthenticatedRouteAdvertisements(force = true)
                    }
                },
                onAuthenticatedControlPayload = ::acceptAuthenticatedRouteAdvertisement,
                onPrivateMessage = { message ->
                    emit(message, containsPrivateContent = true, privateGroupMessage = true)
                }
            )
            roadmapDeliveryRuntime?.let { runtime ->
                runCatching {
                    runtime.configureTransport(
                        sendBroadcastChunk = { payload -> router?.sendEphemeral(payload) == true },
                        sendDirectedChunk = { destination, payload -> router?.sendEphemeralTo(destination, payload) == true },
                        onCommittedMessage = { frame, plaintext ->
                            emit("${frame.origin}: ${String(plaintext, Charsets.UTF_8)}", containsPrivateContent = true, privateGroupMessage = true)
                        },
                        onCapabilityAnnouncement = ::acceptCapabilityPreview,
                        onPolicyCommand = ::acceptGroupPolicyCommand
                    )
                    publishCapabilityPreview(force = true)
                }.onFailure { error ->
                    roadmapDeliveryRuntime = null
                    emit("v7 integration initialization failed closed; v6 remains active: ${error.message}")
                }
            }
            membershipSync = MeshMembershipSyncProtocol(
                groupId = crypto.groupId,
                localNodeId = nodeId,
                store = membershipStore,
                send = { destination, payload ->
                    val activeRouter = router
                    if (destination == null) activeRouter?.sendEphemeral(payload) == true
                    else activeRouter?.sendEphemeralTo(destination, payload) == true
                },
                onEvent = ::emit
            )
            ipAnnouncementHandler.removeCallbacks(membershipSyncTicker)
            ipAnnouncementHandler.postDelayed(membershipSyncTicker, MEMBERSHIP_SYNC_TICK_MS)
            processCompletedPendingOfflinePayments()
            liveVoiceCall = MeshLiveVoiceCall(
                context = this,
                localNodeId = nodeId,
                sendEphemeral = { text -> router?.sendEphemeral(text) ?: false },
                onEvent = { message ->
                    emit(message)
                    if (message.contains("ended by another participant")) demoteMicrophoneForeground()
                }
            )
            transport = MeshBleTransport(
                this,
                { address, connected -> recordPeerConnection("BLE/GATT", address, connected) },
                { peer, payload -> router?.receive(payload, "BLE/$peer") },
                { state ->
                    emit(state)
                    handleTransportState(state)
                },
                { address, rssi -> linkQualityRegistry.recordRssi("BLE/$address", rssi) }
            )
                runCatching { transport?.start() }.onFailure { error ->
                    emit("BLE unavailable on this device; continuing with local Wi-Fi transports: ${error.message}")
                    runCatching { transport?.stop() }
                    transport = null
                }
                wifiTransport = MeshWifiDirectTransport(
                    this,
                    { peer, payload -> router?.receive(payload, "P2P/$peer") },
                    { state ->
                        emit(state)
                        if (state.contains("data channel ready")) handleTransportState("Wi-Fi Direct channel ready")
                    },
                    { address, connected -> recordPeerConnection("Wi-Fi Direct", address, connected) }
                )
                wifiAwareTransport = MeshWifiAwareTransport(
                    this,
                    passphrase,
                    { peer, payload -> router?.receive(payload, "AWARE/$peer") },
                    { state ->
                        emit(state)
                        if (state.contains("data channel ready")) handleTransportState("Wi-Fi Aware channel ready")
                    },
                    { address, connected -> recordPeerConnection("Wi-Fi Aware", address, connected) }
                )
                runCatching { wifiAwareTransport?.start() }
                    .onFailure { emit("Wi-Fi Aware unavailable; other transports remain active: ${it.message}") }
                wifiLanTransport = MeshWifiLanTransport(
                    this,
                    nodeId,
                    { remoteNodeId, payload ->
                        router?.createEphemeralFrame(payload, destination = remoteNodeId, ttl = MeshFrame.MAX_TTL)
                    },
                    { peer, frame, expectedPayload ->
                        router?.authenticateEphemeralHandshake(frame, "LAN/$peer", expectedPayload) == true
                    },
                    { peer, payload -> router?.receive(payload, "LAN/$peer") == true },
                    { state ->
                        emit(state)
                        handleTransportState(state)
                    },
                    { address, connected -> recordPeerConnection("Wi-Fi LAN", address, connected) }
                )
                runCatching { wifiLanTransport?.start() }
                    .onFailure { emit("Wi-Fi LAN/hotspot transport unavailable; BLE and peer-to-peer Wi-Fi remain active: ${it.message}") }
                if (transport == null) startWifiDirectFallback("BLE could not initialize")
                emit("Mesh service started · BLE ${if (transport != null) "initialized" else "unavailable"} · Node $nodeId; local Wi-Fi fallback is available when supported")
                localMembershipJoin?.let { membershipSync?.publish(it) }
                announceOfflineLibrary()

        } catch (error: Exception) {
            serviceSessionState = ServiceSessionState.STOPPED
            android.util.Log.e("MeshForegroundService", "Group startup initialization failed", error)
            runCatching { emit(error.message ?: "Unable to initialize the local group") }
            runCatching { stopMesh() }.onFailure { cleanup ->
                android.util.Log.e("MeshForegroundService", "Partial group startup cleanup failed", cleanup)
            }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    @Synchronized
    private fun handleTransportState(state: String) {
        if (state.contains("BLE advertising failed") ||
            state.contains("BLE scanning failed") ||
            state.contains("GATT service registration failed") ||
            state.contains("missing radio role")) {
            startWifiDirectFallback(state)
        }
        when {
            state.contains("channel ready") -> {
                if (!replayActive) beginOutboxReplay() else pumpOutboxReplay()
                retryPendingOfflineWalletTransfers()
                retryPendingPrivateRevocations()
            }
            state.contains("write queue drained") || state.contains("write queue available") ->
                pumpOutboxReplay()
        }
    }

    @Synchronized
    private fun startWifiDirectFallback(reason: String) {
        if (wifiDirectFallbackAttempted) return
        val wifi = wifiTransport ?: return
        wifiDirectFallbackAttempted = true
        runCatching { wifi.start() }
            .onSuccess { emit("Wi-Fi Direct fallback discovery started after: $reason") }
            .onFailure { emit("Wi-Fi Direct fallback unavailable: ${it.message}; Wi-Fi Aware/BLE may still be used") }
    }

    @Synchronized
    private fun beginOutboxReplay() {
        replayFrames = outbox.pending()
        replayIndex = 0
        replayActive = true
        pumpOutboxReplay()
    }

    @Synchronized
    private fun pumpOutboxReplay() {
        if (!replayActive) return
        while (replayIndex < replayFrames.size) {
            val frame = replayFrames[replayIndex]
            // A receipt may have retired this message after the replay snapshot was created.
            if (!outbox.containsFrame(frame)) {
                replayIndex++
                continue
            }
            // A full per-peer BLE queue pauses this pass. Queue-drained callbacks resume it.
            val bleAccepted = transport?.sendToPeers(frame) == true
            val wifiAccepted = wifiTransport?.sendToPeers(frame) == true
            val awareAccepted = wifiAwareTransport?.sendToPeers(frame) == true
            val lanAccepted = wifiLanTransport?.sendToPeers(frame) == true
            if (!bleAccepted && !wifiAccepted && !awareAccepted && !lanAccepted) return
            outbox.noteReplay(frame)
            outbox.retireAcknowledgement(frame)
            replayIndex++
        }
        val queued = replayFrames.size
        replayFrames = emptyList()
        replayIndex = 0
        replayActive = false
        emit("Queued $queued durable frames across available local transports; messages retire on group receipt")
    }

    private fun clearMembershipGroupData(groupId: String): Boolean {
        val store = MeshGroupMembershipStore(this)
        return try {
            val removed = store.clearGroup(groupId)
            emit("Cleared $removed local membership event(s) for the previous group")
            true
        } catch (error: Exception) {
            emit("Could not clear previous group membership history: ${error.message}")
            false
        } finally {
            store.close()
        }
    }

    private fun clearAllMembershipData(): Boolean {
        val store = MeshGroupMembershipStore(this)
        return try {
            store.clearAll()
            true
        } catch (error: Exception) {
            emit("Could not clear all local membership history: ${error.message}")
            false
        } finally {
            store.close()
        }
    }

    @Synchronized
    private fun stopMesh() {
        // A local-only hotspot owns an Android reservation independent of the mesh sockets.
        // Release it on every normal/partial shutdown, including group switches and service stop.
        stopLocalOnlyHotspot()
        serviceSessionState = ServiceSessionState.STOPPED
        val activeJoin = localMembershipJoin
        val membershipStore = groupMembershipStore
        val signingIdentity = deviceIdentity
        if (activeJoin != null && membershipStore != null && signingIdentity != null) {
            runCatching {
                val lastCounter = membershipStore.events(activeJoin.groupId)
                    .filter { it.memberId == nodeId }
                    .maxOfOrNull { it.counter } ?: 0L
                require(lastCounter < Long.MAX_VALUE) { "Membership event counter exhausted" }
                val leave = MeshMembershipEvent.create(
                    signingIdentity, activeJoin.groupId, lastCounter + 1L, MeshMembershipEvent.LEAVE
                )
                membershipStore.append(leave)
                membershipSync?.publish(leave)
            }.onFailure { emit("Could not record local group departure: ${it.message}") }
        }
        localMembershipJoin = null
        roadmapDeliveryRuntime = null
        groupPolicyJournal = null
        privateFileAccessRuntime = null
        lastCapabilityPreviewAt = 0L
        capabilityInventoryUpdatedAt = 0L
        capabilityInventoryJson = "{}"
        stopIpOverlay()
        stopLocalOnlyHotspot()
        // A group switch must not retain a lease-store adapter backed by the previous
        // group's encrypted blob database.
        ipAddressLeaseStore = null
        ipAddressLease = null
        stopService(Intent(this, MeshVpnService::class.java))
        liveVoiceCall?.end()
        liveVoiceCall = null
        fileTransfer?.cancelOutgoing()
        fileTransfer?.close()
        fileTransfer = null
        // Detach the router before closing sockets so late reader callbacks cannot
        // repopulate route observations while transports are shutting down.
        router = null
        ipAnnouncementHandler.removeCallbacks(membershipSyncTicker)
        membershipSync = null
        localMembershipJoin = null
        groupMembershipStore?.close()
        groupMembershipStore = null
        transport?.stop()
        transport = null
        wifiTransport?.stop()
        wifiTransport = null
        wifiAwareTransport?.stop()
        wifiAwareTransport = null
        wifiLanTransport?.stop()
        wifiLanTransport = null
        peerRegistry.clear()
        routeRegistry.clear()
        authenticatedRouteControl = null
        lastRouteAdvertisementAt = 0L
        replayFrames = emptyList()
        replayIndex = 0
        replayActive = false
        wifiDirectFallbackAttempted = false
        activeLibraryResponses.clear()
        pendingOfflineDownloadIds.clear()
    }

    private fun restorePendingOfflinePayments() {
        pendingOfflinePayments.clear()
        val stored = runCatching {
            org.json.JSONArray(walletEnvelopePreferences.getString(KEY_PENDING_WALLET_ENVELOPES, "[]"))
        }.getOrDefault(org.json.JSONArray())
        val now = System.currentTimeMillis()
        for (i in 0 until stored.length()) {
            runCatching {
                val item = stored.getJSONObject(i)
                val id = item.getString("id")
                val count = item.getInt("count")
                val createdAt = item.getLong("createdAt")
                require(id.length in 1..64 && count in 1..MAX_OFFLINE_PAYMENT_CHUNKS)
                require(createdAt > 0L && now - createdAt <= WALLET_ENVELOPE_TTL_MS)
                val chunkObject = item.getJSONObject("chunks")
                val chunks = mutableMapOf<Int, String>()
                val keys = chunkObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val index = key.toInt()
                    val value = chunkObject.getString(key)
                    require(index in 0 until count && value.length <= OFFLINE_PAYMENT_CHUNK_SIZE)
                    chunks[index] = value
                }
                val prefix = item.getString("prefix")
                require(prefix == OFFLINE_PAYMENT_PREFIX || prefix == OFFLINE_ACK_PREFIX)
                require(chunks.size <= count)
                if (pendingOfflinePayments.size < MAX_PENDING_OFFLINE_PAYMENTS) {
                    pendingOfflinePayments[id] = PendingOfflineWalletEnvelope(count, prefix, chunks, createdAt)
                }
            }
        }
        persistPendingOfflinePayments()
    }

    private fun processCompletedPendingOfflinePayments() {
        pendingOfflinePayments.toList().forEach { (id, envelope) ->
            if (envelope.chunks.size == envelope.count) {
                val lastIndex = envelope.count - 1
                val lastChunk = envelope.chunks[lastIndex] ?: return@forEach
                handleRouterMessage("${envelope.prefix}|$id|$lastIndex|${envelope.count}|$lastChunk")
            }
        }
    }

    @Synchronized
    private fun persistPendingOfflinePayments() {
        val stored = org.json.JSONArray()
        pendingOfflinePayments.forEach { (id, envelope) ->
            val chunks = org.json.JSONObject()
            envelope.chunks.forEach { (index, value) -> chunks.put(index.toString(), value) }
            stored.put(
                org.json.JSONObject()
                    .put("id", id)
                    .put("count", envelope.count)
                    .put("prefix", envelope.prefix)
                    .put("createdAt", envelope.createdAt)
                    .put("chunks", chunks)
            )
        }
        check(walletEnvelopePreferences.edit().putString(KEY_PENDING_WALLET_ENVELOPES, stored.toString()).commit()) {
            "Could not persist pending offline wallet chunks"
        }
    }

    private fun emit(message: String, containsPrivateContent: Boolean = false, privateGroupMessage: Boolean = false) {
        // Keep private message content in the active app UI, never in the OS notification shade.
        listener?.invoke(message)
        val notificationText = MeshServiceNotificationText.forEvent(message, containsPrivateContent, privateGroupMessage)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(notificationText))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "MeshNet connectivity", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("MeshNet is running")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("MeshNet is running")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    override fun onDestroy() {
        if (storesInitialized) {
            runCatching { stopMesh() }.onFailure { error ->
                android.util.Log.e("MeshForegroundService", "Service shutdown cleanup failed", error)
            }
        }
        ipAnnouncementHandler.removeCallbacks(membershipSyncTicker)
        e2eeExecutor.shutdownNow()
        governanceExecutor.shutdownNow()
        if (storesInitialized) runCatching { outbox.close() }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.meshnet.app.START"
        const val ACTION_STOP = "com.meshnet.app.STOP"
        const val ACTION_FORGET_CREDENTIALS = "com.meshnet.app.FORGET_CREDENTIALS"
        const val EXTRA_PASSPHRASE = "group_passphrase"
        const val EXTRA_USER_INITIATED = "user_initiated_start"
        private const val CHANNEL_ID = "meshnet_connection"
        private const val NOTIFICATION_ID = 73
        private const val MEMBERSHIP_SYNC_TICK_MS = 1_000L
        private const val GLOBAL_BRIDGE_MESSAGE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private const val CAPABILITY_PREVIEW_INTERVAL_MS = 60_000L
        private const val CAPABILITY_INVENTORY_CACHE_MS = 5_000L
        private const val OFFLINE_PAYMENT_PREFIX = "MESHOP1"
        private const val OFFLINE_ACK_PREFIX = "MESHACK1"
        private const val WALLET_ENVELOPE_PREFERENCES = "meshnet_wallet_envelope_v1"
        private const val E2EE_PREFERENCES = "meshnet_e2ee_preferences_v1"
        private const val KEY_E2EE_CONTROL_PLANE_URL = "control_plane_url"
        private const val E2EE_MAINTENANCE_INTERVAL_MS = 5_000L
        private const val ROUTE_CONTROL_PREFERENCES = "meshnet_authenticated_route_control_v1"
        private const val RECEIVED_ROUTE_SEQUENCE_PREFIX = "received-route-sequence-"
        private const val MAX_RECEIVED_ROUTE_SEQUENCE_RECORDS = 4096
        private const val ROUTE_ADVERTISEMENT_INTERVAL_MS = 20_000L
        private const val KEY_PENDING_WALLET_ENVELOPES = "pending_envelopes"
        private const val WALLET_ENVELOPE_TTL_MS = 24L * 60L * 60L * 1000L
        private const val WALLET_AUTO_RETRY_INTERVAL_MS = 30_000L
        private const val OFFLINE_PAYMENT_CHUNK_SIZE = 48
        private const val MAX_OFFLINE_PAYMENT_CHUNKS = 32
        private const val MAX_PENDING_OFFLINE_PAYMENTS = 16
        private const val MAX_LIBRARY_RESPONSES = 2
        // Leave bounded room for the private envelope codec, nonce, recipient key token and metadata.
        private const val PRIVATE_CONTENT_MAX_BYTES = MeshFileTransfer.MAX_FILE_BYTES - 8192
        private const val IP_ADDRESS_QUERY = "~IP1Q"
        private const val IP_ADDRESS_LEASE_TTL_MS = 5L * 60L * 1000L
        private const val IP_ADDRESS_ANNOUNCE_INTERVAL_MS = 60_000L
        private const val IP_PACKET_RETRY_TICK_MS = 250L
    }
}


/**
 * Bind the transport-level chunk envelope to the signed voucher/acknowledgement identity.
 * The transport ID is not trusted merely because the payload is group-encrypted.
 */
internal fun validateOfflineWalletEnvelopeId(
    transferId: String,
    payload: String,
    isAcknowledgement: Boolean
) {
    require(transferId.length in 1..64) { "Invalid offline wallet transfer ID" }
    val json = org.json.JSONObject(payload)
    val payloadId = if (isAcknowledgement) json.getString("voucherId") else json.getString("id")
    require(payloadId == transferId) { "Offline wallet envelope ID does not match its signed payload" }
}
