package com.meshnet.app.roadmap

import com.meshnet.app.MeshCrypto
import com.meshnet.app.MeshDeviceIdentity
import com.meshnet.app.MeshQueueStore

/**
 * Production Android composition root for the roadmap delivery stores and cryptographic adapters.
 * It runs on MeshForegroundService's active group lifecycle. The v7 payloads are carried as
 * bounded chunks over MeshRouter's authenticated v6 ephemeral overlay; outer origin is checked
 * against the inner frame/receipt. No new transport socket or key material is introduced.
 */
internal class AndroidGroupDeliveryRuntime(
    queue: MeshQueueStore,
    groupId: String,
    private val identity: MeshDeviceIdentity,
    groupCrypto: MeshCrypto,
    keyProvider: DatabaseKeyProvider = AndroidKeyStoreDatabaseKeyProvider()
) {
    val groupNamespace: String = groupId.also { require(RoadmapPrimitives.isSha256(it)) }
    val atRestCipher: AuthenticatedBlobCipher =
        AndroidAtRestCipherFactory(keyProvider).forGroup(groupNamespace)
            ?: throw IllegalStateException("Group-specific AndroidKeyStore encryption key is unavailable")
    val blobs = SqliteRoadmapBlobPersistence(queue, groupNamespace, atRestCipher)
    val vpnRetryQueue: DurableIpRetryStore = GroupScopedEncryptedIpRetryStore(blobs)
    /** Private-overlay diagnostics only; never used as billable relay accounting. */
    val overlayTrafficLedger = EncryptedOverlayTrafficLedger(blobs, groupNamespace)
    // FileGroupInboundStore atomically commits the v7 message and replay marker; a second
    // independent replay write here would break retry safety if the message commit failed.
    val inboundMessages = FileGroupInboundStore(blobs, atRestCipher)
    val receiptDispatchOutbox: ReceiptDispatchOutbox = FileReceiptDispatchOutbox(blobs)
    val receiptStateStore: AtomicMemberReceiptStore = SqliteMemberReceiptStore(queue)
    val capabilityLeases: CapabilityLeasePersistence = FileCapabilityLeaseStore(blobs)
    val protocolFloors: ProtocolFloorStore = FileProtocolFloorStore(blobs)
    private val downgradePolicy = DowngradePolicy(protocolFloors)

    val identityCrypto = AndroidIdentityRoadmapAdapter(identity)
    private val capabilityIdentity = AndroidCapabilityIdentityAdapter(identity)
    val payloadCipher = AndroidMeshCryptoV7PayloadCipher(groupCrypto)
    val frameFactory = V7GroupFrameFactory(identityCrypto, payloadCipher)
    val frameDecryptor = V7GroupFrameDecryptor(payloadCipher)
    val snapshotProvider = GroupSnapshotProvider(identityCrypto)
    val senderOutbox: DurableGroupOutbox = SqliteAtomicGroupOutbox(queue, identityCrypto, identityCrypto)
    val senderEnqueuer = GroupMessageEnqueuer(snapshotProvider, identityCrypto, identityCrypto, senderOutbox)
    val memberReceiptVerifier = PerMemberReceiptVerifier(identityCrypto, receiptStateStore, identityCrypto)
    val capabilityNegotiation = CapabilityNegotiation()
    val capabilityInventory = GroupCapabilityInventory(capabilityLeases)

    private val chunkAssembler = V7TransferAssembler()
    @Volatile private var groupDispatcher: V7GroupTransportDispatcher? = null
    @Volatile private var receiptTransport: PerMemberReceiptTransport? = null
    @Volatile private var receiverRouter: GroupDeliveryRouterIntegration? = null
    @Volatile private var capabilityAnnouncementHandler: ((String, V7CapabilityAnnouncement) -> Boolean)? = null
    @Volatile private var policyCommandHandler: ((String, ByteArray) -> Boolean)? = null
    @Volatile private var broadcastChunkSender: ((String) -> Boolean)? = null

    /**
     * Connects v7 chunks to the app's established router. The outer router has already verified
     * the ephemeral sender's device signature and group encryption before this callback runs.
     */
    @Synchronized
    fun configureTransport(
        sendBroadcastChunk: (String) -> Boolean,
        sendDirectedChunk: (destination: String, payload: String) -> Boolean,
        onCommittedMessage: (ProtocolV7Frame, ByteArray) -> Unit,
        onCapabilityAnnouncement: (outerOrigin: String, announcement: V7CapabilityAnnouncement) -> Boolean,
        onPolicyCommand: (outerOrigin: String, encoded: ByteArray) -> Boolean = { _, _ -> false }
    ) {
        broadcastChunkSender = sendBroadcastChunk
        groupDispatcher = V7GroupTransportDispatcher(senderOutbox, sendBroadcastChunk)
        val sender = ReceiptSender { destination, encoded ->
            val chunks = V7TransferChunker.encode(V7TransferKind.RECEIPT, encoded) ?: return@ReceiptSender false
            var accepted = true
            chunks.forEach { if (!runCatching { sendDirectedChunk(destination, it) }.getOrDefault(false)) accepted = false }
            accepted
        }
        val transport = PerMemberReceiptTransport(identityCrypto, receiptDispatchOutbox, sender)
        receiptTransport = transport
        val emitter = PerMemberGroupReceiptEmitter(
            LocalReceiptIdentityProvider { LocalReceiptIdentity(identity.nodeId, identity.publicKey) },
            transport
        )
        receiverRouter = GroupDeliveryRouterIntegration(
            identityCrypto, frameDecryptor, identityCrypto, inboundMessages, emitter, onCommittedMessage
        )
        capabilityAnnouncementHandler = onCapabilityAnnouncement
        policyCommandHandler = onPolicyCommand
    }

    /** Local preview advertisement deliberately excludes v7 from the negotiated versions. */
    fun createCapabilityPreview(enableV7: Boolean = false, now: Long = System.currentTimeMillis()): ByteArray? {
        val announcement = V7CapabilityAnnouncement.create(
            groupId = groupNamespace,
            memberId = identity.nodeId,
            publicKey = identity.publicKey,
            versions = if (enableV7) setOf(6, 7) else setOf(6),
            features = if (enableV7) V7CapabilityProfile.REQUIRED_FEATURES else setOf(V7CapabilityProfile.PREVIEW_FEATURE),
            signer = capabilityIdentity,
            now = now
        ) ?: return null
        return runCatching { announcement.encode() }.getOrNull()
    }

    /** Accepts a lease only when both the inner signature and the locally observed active roster agree. */
    fun acceptCapabilityPreview(
        outerOrigin: String,
        announcement: V7CapabilityAnnouncement,
        trustedRosterPublicKey: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        val v6Preview = announcement.versions == setOf(6) &&
            announcement.features == setOf(V7CapabilityProfile.PREVIEW_FEATURE)
        val v7Ready = announcement.versions == setOf(6, 7) &&
            announcement.features == V7CapabilityProfile.REQUIRED_FEATURES
        if (announcement.groupId != groupNamespace || announcement.memberId != outerOrigin ||
            announcement.publicKey != trustedRosterPublicKey || (!v6Preview && !v7Ready) ||
            !announcement.verify(capabilityIdentity, now)) return false
        val fingerprint = RoadmapPrimitives.sha256(announcement.publicKey.toByteArray(Charsets.UTF_8))
        val floor = protocolFloors.floor(outerOrigin, fingerprint) ?: return false
        if (v6Preview && floor >= 7) return false
        if (v7Ready && downgradePolicy.decide(
                outerOrigin, fingerprint, advertised = 7, authenticated = true,
                explicitBestEffortV6 = false
            ) != DowngradePolicy.Result.ACCEPT_V7) return false
        return capabilityLeases.save(
            PeerCapabilityLease(
                announcement.groupId, announcement.memberId, fingerprint,
                announcement.versions, announcement.features, announcement.expiresAt, announcement.issuedAt
            ), now
        )
    }

    fun dispatchPendingGroupMessages(): V7GroupTransportDispatcher.DispatchReport =
        groupDispatcher?.dispatchPending() ?: V7GroupTransportDispatcher.DispatchReport(0, 0, 0, 0)

    /** Sends a signed policy journal record as bounded chunks on the authenticated ephemeral overlay. */
    fun broadcastPolicyCommand(encoded: ByteArray): Boolean {
        val sender = broadcastChunkSender ?: return false
        val chunks = V7TransferChunker.encode(V7TransferKind.POLICY, encoded) ?: return false
        var accepted = 0
        chunks.forEach { if (runCatching { sender(it) }.getOrDefault(false)) accepted++ }
        return accepted == chunks.size && chunks.isNotEmpty()
    }

    fun dispatchGroupMessage(messageId: String): Boolean = groupDispatcher?.dispatchMessage(messageId) == true

    fun retryPendingGroupReceipts(): Int = receiptTransport?.retryPending() ?: 0

    fun capabilityInventory(
        activeMembers: List<ActiveGroupMemberIdentity>,
        v7OptIn: Boolean = false
    ): GroupCapabilityInventorySnapshot =
        capabilityInventory.snapshot(groupNamespace, identity.nodeId, activeMembers, v7OptIn)

    fun deliveryProgress(limit: Int = 50): List<GroupDeliveryProgressRecord> =
        senderOutbox.deliveryProgress(groupNamespace, limit)

    fun cancelGroupMessage(messageId: String): Boolean =
        senderOutbox.cancel(groupNamespace, messageId)

    fun senderCoordinator(): GroupDeliveryServiceIntegration = GroupDeliveryServiceIntegration(
        capabilityNegotiation, capabilityLeases, senderEnqueuer,
        dispatch = { frame -> groupDispatcher?.dispatchMessage(frame.messageId) == true }
    )

    fun sendGroupMessage(
        messageId: String,
        projection: MembershipProjection,
        peerFingerprints: Map<String, String>,
        requiredFeatures: Set<String>,
        plaintext: ByteArray,
        expiresAt: Long
    ): GroupDeliveryServiceIntegration.SendResult {
        if (projection.groupId != groupNamespace) return GroupDeliveryServiceIntegration.SendResult.STALE_MEMBERSHIP
        return senderCoordinator().send(
            messageId, identity.nodeId, projection, peerFingerprints, requiredFeatures
        ) { snapshot ->
            frameFactory.create(
                snapshot.messageId, snapshot.groupId, snapshot.senderId, snapshot.senderPublicKey,
                snapshot.digest, plaintext, expiresAt
            )
        }
    }

    /** Returns true for every v7-prefixed payload, including rejects, so it cannot fall through as chat. */
    fun acceptTransportChunk(
        outerOrigin: String,
        payload: String,
        localMemberId: String,
        localPublicKey: String,
        allowDataTransfers: Boolean = false
    ): Boolean {
        return when (val result = chunkAssembler.accept(outerOrigin, payload)) {
            V7ChunkResult.NotChunk -> false
            V7ChunkResult.Pending, is V7ChunkResult.Rejected -> true
            is V7ChunkResult.Complete -> {
                val transfer = result.transfer
                when (transfer.kind) {
                    V7TransferKind.GROUP_PACKET -> {
                        if (!allowDataTransfers) return true
                        val record = GroupDeliveryPacketCodec.decode(
                            transfer.bytes, identityCrypto, identityCrypto
                        ) ?: return true
                        if (record.frame.origin != outerOrigin || record.frame.groupId != groupNamespace) return true
                        val senderFingerprint = RoadmapPrimitives.sha256(record.frame.deviceKey.toByteArray(Charsets.UTF_8))
                        if (downgradePolicy.decide(
                                peerId = outerOrigin,
                                fingerprint = senderFingerprint,
                                advertised = ProtocolV7Frame.VERSION,
                                authenticated = true,
                                explicitBestEffortV6 = false
                            ) != DowngradePolicy.Result.ACCEPT_V7) return true
                        receiverRouter?.receive(
                            record.frame, record.snapshot, groupNamespace, localMemberId, localPublicKey
                        )
                    }
                    V7TransferKind.RECEIPT -> {
                        if (!allowDataTransfers) return true
                        val receipt = SignedMemberReceiptCodec.decode(transfer.bytes) ?: return true
                        if (receipt.memberId != outerOrigin || receipt.groupId != groupNamespace) return true
                        val snapshot = senderOutbox.snapshotFor(receipt.groupId, receipt.messageId) ?: return true
                        memberReceiptVerifier.verify(receipt, snapshot, outerOrigin, receipt.memberPublicKey)
                    }
                    V7TransferKind.CAPABILITY -> {
                        val announcement = V7CapabilityAnnouncement.decode(transfer.bytes) ?: return true
                        capabilityAnnouncementHandler?.invoke(outerOrigin, announcement)
                    }
                    V7TransferKind.POLICY -> policyCommandHandler?.invoke(outerOrigin, transfer.bytes)
                }
                true
            }
        }
    }

    /** Removes this group's auxiliary state only; credential-forget clears the complete shared DB. */
    fun clearGroupState(): Boolean = blobs.clearNamespace()
}
