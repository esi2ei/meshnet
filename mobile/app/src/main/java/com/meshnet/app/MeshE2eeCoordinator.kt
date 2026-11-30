package com.meshnet.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

internal const val MESH_E2EE_PRIVATE_CONTENT_KEY_KIND = "PRIVATE_CONTENT_KEY_V1"
internal const val MESH_E2EE_PRIVATE_CONTENT_KEY_TTL_MS = 90L * 24L * 60L * 60L * 1000L

/**
 * Application-level Olm/Megolm coordinator.
 *
 * - Olm sessions are per-device and persist only as AES-GCM/Keystore protected vault records.
 * - Megolm sessions are group senders; their session keys are distributed to every active
 *   member through that member's authenticated Olm session.
 * - Server messages remain opaque ciphertext and the server never receives a session pickle.
 * - Failed sends remain in an encrypted local outbox and can be retried with the same message ID.
 */
internal class MeshE2eeCoordinator(context: Context, private val identity: MeshDeviceIdentity) {
    private val state = MeshE2eeStateStore(context)
    private val lock = Any()

    /** Wait for any in-flight coordinator operation, then destructively remove all private E2EE state. */
    fun clearAllState() = synchronized(lock) {
        state.clearAll()
    }

    /** Create or restore the Olm account and maintain a replenishable pool of published OTKs. */
    fun initializeAndPublishPrekeys(
        client: MeshControlPlaneClient,
        allowActivationAfterForget: Boolean = false
    ): JSONObject = synchronized(lock) {
        // Only the explicit UI opt-in may release a forgotten-state fence. Scheduled
        // maintenance is deliberately read/write-only within its existing generation.
        if (allowActivationAfterForget) state.activateAfterExplicitOptIn() else state.assertActive()
        val status = client.prekeyStatus()
        var accountPickle = state.read(ACCOUNT_RECORD)
        if (accountPickle == null) {
            check(!status.optBoolean("signedPreKeyPublished", false) &&
                status.optInt("unconsumedOneTimePrekeys", 0) == 0) {
                "Server has E2EE prekeys but this device lost its private Olm account; recovery is required"
            }
            val created = MeshE2eeNative.call("account_create", JSONObject().put("oneTimeKeyCount", INITIAL_OTK_COUNT))
            accountPickle = created.getString("accountPickle")
            // Persist private identity before publishing any corresponding public material.
            state.write(ACCOUNT_RECORD, accountPickle)
        }

        var bundle = MeshE2eeNative.call("account_public_bundle", JSONObject().put("accountPickle", accountPickle))
        var publicKeys = bundle.getJSONArray("oneTimePreKeys")
        val serverCount = status.optInt("unconsumedOneTimePrekeys", 0)
        if (publicKeys.length() == 0 && serverCount < OTK_REPLENISH_THRESHOLD) {
            val amount = (INITIAL_OTK_COUNT).coerceAtMost(100 - serverCount).coerceAtLeast(1)
            val generated = MeshE2eeNative.call(
                "account_generate_one_time_keys",
                JSONObject().put("accountPickle", accountPickle).put("count", amount)
            )
            accountPickle = generated.getString("accountPickle")
            bundle = generated.getJSONObject("bundle")
            publicKeys = bundle.getJSONArray("oneTimePreKeys")
            state.write(ACCOUNT_RECORD, accountPickle)
        }

        val shouldPublishSignedIdentity = !status.optBoolean("signedPreKeyPublished", false)
        if (publicKeys.length() > 0 || shouldPublishSignedIdentity) {
            val curve = decodeCanonical(bundle.getString("curve25519IdentityKey"))
            val ed = decodeCanonical(bundle.getString("ed25519Fingerprint"))
            val oneTimes = ArrayList<Pair<Int, ByteArray>>(publicKeys.length())
            for (index in 0 until publicKeys.length()) {
                val key = publicKeys.getJSONObject(index)
                oneTimes += key.getInt("keyId") to decodeCanonical(key.getString("publicKey"))
            }
            client.publishPrekeys(SIGNED_PREKEY_ID, curve, ed, oneTimes)
            accountPickle = MeshE2eeNative.call(
                "account_mark_prekeys_published", JSONObject().put("accountPickle", accountPickle)
            ).getString("accountPickle")
            state.write(ACCOUNT_RECORD, accountPickle)
        }
        JSONObject()
            .put("deviceId", identity.nodeId)
            .put("signedPreKeyPublished", true)
            .put("unconsumedOneTimePrekeys", client.prekeyStatus().optInt("unconsumedOneTimePrekeys", 0))
            .put("cryptographicProvider", "vodozemac-0.11.2")
    }

    /** Establish an Olm session, encrypt a direct payload and send it through the group relay. */
    fun sendToDevice(
        client: MeshControlPlaneClient,
        groupId: String,
        targetDeviceId: String,
        plaintext: ByteArray
    ): JSONObject = synchronized(lock) {
        state.assertActive()
        require(targetDeviceId != identity.nodeId) { "Cannot create an outbound peer session to this device" }
        require(plaintext.isNotEmpty() && plaintext.size <= MAX_PLAINTEXT_BYTES)
        checkOutboxCapacity(plaintext.size)
        val sessionRecord = olmRecord(targetDeviceId)
        val existing = state.read(sessionRecord)
        val encrypted = if (existing == null) {
            val bundle = client.fetchPrekeyBundle(groupId, targetDeviceId)
            val signed = bundle.getJSONObject("signedPreKey")
            verifySignedIdentity(targetDeviceId, signed)
            val oneTime = bundle.optJSONObject("oneTimePreKey")
                ?: throw IllegalStateException("Recipient has no unused signed one-time prekey; retry after recipient replenishes keys")
            verifySignedOneTimePreKey(targetDeviceId, signed, oneTime)
            val account = requireNotNull(state.read(ACCOUNT_RECORD)) { "Local Olm account is not initialized" }
            val result = MeshE2eeNative.call(
                "olm_start",
                JSONObject()
                    .put("accountPickle", account)
                    .put("peerIdentityKey", signed.getString("publicKey"))
                    .put("peerOneTimeKey", oneTime.getString("publicKey"))
                    .put("plaintextBase64Url", encode(plaintext))
            )
            result.getString("ciphertext") to result.getString("sessionPickle")
        } else {
            val result = MeshE2eeNative.call(
                "olm_encrypt",
                JSONObject().put("sessionPickle", existing).put("plaintextBase64Url", encode(plaintext))
            )
            result.getString("ciphertext") to result.getString("sessionPickle")
        }
        val ciphertext = encrypted.first
        val nextSessionPickle = encrypted.second
        val messageId = UUID.randomUUID().toString().replace('-', '_')
        val transport = encode(
            JSONObject()
                .put("v", 1)
                .put("algorithm", OLM_TRANSPORT)
                .put("senderDeviceId", identity.nodeId)
                .put("recipientDeviceId", targetDeviceId)
                .put("ciphertext", ciphertext)
                .toString().toByteArray(Charsets.UTF_8)
        )
        enqueueOutbox(groupId, messageId, transport, mapOf(sessionRecord to nextSessionPickle))
        flushOutbox(client)
        JSONObject().put("messageId", messageId).put("recipientDeviceId", targetDeviceId)
            .put("algorithm", "Olm").put("queuedForRetry", isPending(messageId))
    }

    /**
     * Pull, decrypt and durably advance the group event cursor. Crypto state and the cursor are
     * committed atomically, so a crash cannot persist a ratchet step while replaying its event.
     */
    fun syncGroupEvents(client: MeshControlPlaneClient, groupId: String): JSONArray = synchronized(lock) {
        state.assertActive()
        val cursorRecord = cursorRecord(groupId)
        var cursor = state.read(cursorRecord)?.toLongOrNull() ?: 0L
        val page = client.fetchEvents(groupId, cursor).getJSONArray("events")
        val results = JSONArray()
        for (index in 0 until page.length()) {
            val event = page.getJSONObject(index)
            val sequence = event.getLong("seq")
            if (sequence <= cursor) continue
            val actor = event.optString("actor_device_id")
            if (actor == identity.nodeId) {
                state.write(cursorRecord, sequence.toString())
                cursor = sequence
                continue
            }
            val processed = receiveEvent(client, groupId, event, sequence)
            if (processed != null) results.put(processed)
            cursor = sequence
        }
        results
    }

    /** Process a single group event. Ratchet pickle, imported group key and cursor commit together. */
    fun receiveEvent(
        client: MeshControlPlaneClient,
        groupId: String,
        event: JSONObject,
        eventSequence: Long = event.optLong("seq", 0L)
    ): JSONObject? = synchronized(lock) {
        state.assertActive()
        val sequence = eventSequence
        require(sequence > 0) { "A positive server event sequence is required" }
        val cursorKey = cursorRecord(groupId)
        val currentCursor = state.read(cursorKey)?.toLongOrNull() ?: 0L
        if (sequence <= currentCursor) return null
        val raw = event.optString("ciphertext_b64")
        if (raw.isBlank()) {
            val eventType = event.optString("event_type")
            val updates = mutableMapOf(cursorKey to sequence.toString())
            if (eventType in setOf("DELETE", "EXPIRE")) {
                val inbox = inboxWith(
                    groupId, sequence,
                    JSONObject().put("type", if (eventType == "DELETE") "MESSAGE_DELETED" else "MESSAGE_EXPIRED")
                        .put("messageId", event.optString("message_id"))
                        .put("actorDeviceId", event.optString("actor_device_id"))
                )
                updates[inboxRecord(groupId)] = inbox
            }
            state.writeBatch(updates)
            return null
        }
        val wrapperBytes = decodeCanonical(raw)
        val wrapper = runCatching { JSONObject(wrapperBytes.toString(Charsets.UTF_8)) }.getOrNull()
            ?: throw IllegalArgumentException("Unsupported MeshNet ciphertext transport")
        if (wrapper.optInt("v") != 1) throw IllegalArgumentException("Unsupported ciphertext wrapper version")
        when (wrapper.optString("algorithm")) {
            OLM_TRANSPORT -> {
                if (wrapper.optString("recipientDeviceId") != identity.nodeId) {
                    state.write(cursorKey, sequence.toString())
                    return null
                }
                val sender = wrapper.getString("senderDeviceId")
                require(sender.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "Invalid Olm sender device ID" }
                require(event.optString("actor_device_id") == sender) { "Olm sender does not match the authenticated server event actor" }
                val decrypted = decryptOlm(client, groupId, sender, wrapper.getString("ciphertext"))
                val updates = decrypted.stateUpdates.toMutableMap()
                val removals = mutableSetOf<String>()
                val payload = runCatching { JSONObject(decrypted.plaintext.toString(Charsets.UTF_8)) }.getOrNull()
                var inboxValue: String? = null
                val result = if (payload != null && payload.optString("kind") == GROUP_KEY_KIND) {
                    require(payload.getString("groupId") == groupId) { "Received group key belongs to another group" }
                    require(payload.getString("senderDeviceId") == sender) { "Group key sender binding mismatch" }
                    val inboundRecord = megolmInboundRecord(groupId, payload.getString("sessionId"))
                    val keyHashRecord = megolmKeyHashRecord(groupId, payload.getString("sessionId"))
                    val keyHash = sha256Hex(payload.getString("sessionKey").toByteArray(Charsets.US_ASCII))
                    val ownerAndHash = "$sender|$keyHash"
                    val priorHash = state.read(keyHashRecord)
                    if (priorHash != null) {
                        require(priorHash == ownerAndHash) { "A Megolm session ID was reused by another owner or with different key material" }
                    } else {
                        val imported = MeshE2eeNative.call("megolm_import", JSONObject().put("sessionKey", payload.getString("sessionKey")))
                        require(imported.getString("sessionId") == payload.getString("sessionId")) { "Megolm session key ID mismatch" }
                        updates[inboundRecord] = imported.getString("sessionPickle")
                        updates[keyHashRecord] = ownerAndHash
                    }
                    JSONObject().put("type", "GROUP_SESSION_INSTALLED").put("senderDeviceId", sender)
                        .put("sessionId", payload.getString("sessionId"))
                } else if (payload != null && payload.optString("kind") == MESH_E2EE_PRIVATE_CONTENT_KEY_KIND) {
                    // A malformed key-control message must not stall this device's entire
                    // Olm event cursor. Reject it, commit the ratchet/cursor, and keep it out
                    // of the user-visible inbox.
                    val fingerprint = sha256Hex(identity.publicKey.toByteArray(Charsets.UTF_8))
                    val tokenId = payload.optString("keyToken")
                    val contextHash = payload.optString("contextHash")
                    val expiresAt = payload.optLong("expiresAt", 0L)
                    val clearKey = runCatching { decodeCanonical(payload.optString("contentKeyBase64Url")) }.getOrNull()
                    val valid = payload.optString("groupId") == groupId &&
                        payload.optString("senderDeviceId") == sender &&
                        payload.optString("ownerDeviceId") == sender &&
                        payload.optString("recipientDeviceId") == identity.nodeId &&
                        payload.optString("recipientKeyFingerprint") == fingerprint &&
                        tokenId.matches(Regex("[A-Za-z0-9_-]{16,64}")) &&
                        contextHash.matches(Regex("[a-f0-9]{64}")) &&
                        expiresAt > System.currentTimeMillis() &&
                        expiresAt <= System.currentTimeMillis() + MESH_E2EE_PRIVATE_CONTENT_KEY_TTL_MS + 300_000L &&
                        clearKey?.size == 32
                    if (!valid || clearKey == null) {
                        clearKey?.fill(0)
                        JSONObject().put("type", "PRIVATE_CONTENT_KEY_REJECTED").put("sequence", sequence)
                    } else {
                        try {
                            val recordKey = privateContentKeyRecord(groupId, tokenId)
                            val indexKey = privateContentKeyIndexRecord(groupId)
                            val value = JSONObject()
                                .put("ownerDeviceId", sender)
                                .put("recipientDeviceId", identity.nodeId)
                                .put("recipientKeyFingerprint", fingerprint)
                                .put("contextHash", contextHash)
                                .put("expiresAt", expiresAt)
                                .put("contentKeyBase64Url", encode(clearKey))
                                .toString()
                            val previous = state.read(recordKey)
                            val storedIndex = JSONArray(state.read(indexKey) ?: "[]")
                            val index = JSONArray()
                            val now = System.currentTimeMillis()
                            val knownTokens = linkedSetOf<String>()
                            // Expired wrapped keys must not consume the bounded index forever.
                            // Their records are removed atomically with the new key and cursor.
                            for (position in 0 until storedIndex.length()) {
                                val oldToken = storedIndex.optString(position)
                                if (!oldToken.matches(Regex("[A-Za-z0-9_-]{16,64}"))) continue
                                val oldRecordKey = privateContentKeyRecord(groupId, oldToken)
                                val oldExpiry = runCatching {
                                    JSONObject(state.read(oldRecordKey) ?: return@runCatching 0L).optLong("expiresAt", 0L)
                                }.getOrDefault(0L)
                                if (oldExpiry > now) {
                                    if (knownTokens.add(oldToken)) index.put(oldToken)
                                } else {
                                    removals.add(oldRecordKey)
                                }
                            }
                            if (previous != null && previous != value ||
                                previous == null && tokenId !in knownTokens && index.length() >= MAX_PRIVATE_CONTENT_KEYS) {
                                JSONObject().put("type", "PRIVATE_CONTENT_KEY_REJECTED").put("sequence", sequence)
                            } else {
                                if (previous == null) updates[recordKey] = value
                                if (tokenId !in knownTokens) index.put(tokenId)
                                // Repair an index that was interrupted after a prior record write.
                                if (tokenId !in knownTokens || state.read(indexKey) != index.toString()) {
                                    updates[indexKey] = index.toString()
                                }
                                JSONObject().put("type", "PRIVATE_CONTENT_KEY_INSTALLED").put("keyToken", tokenId)
                            }
                        } finally {
                            clearKey.fill(0)
                        }
                    }
                } else {
                    val item = JSONObject().put("type", "DIRECT_MESSAGE").put("senderDeviceId", sender)
                        .put("messageId", event.optString("message_id"))
                        .put("plaintextBase64Url", encode(decrypted.plaintext))
                    inboxValue = inboxWith(groupId, sequence, item)
                    item
                }
                updates[cursorKey] = sequence.toString()
                if (inboxValue != null) updates[inboxRecord(groupId)] = inboxValue!!
                state.writeBatch(updates, removals)
                result
            }
            MEGOLM_TRANSPORT -> {
                val sessionId = wrapper.getString("sessionId")
                val sender = event.optString("actor_device_id")
                val keyOwnerAndHash = requireNotNull(state.read(megolmKeyHashRecord(groupId, sessionId))) {
                    "Megolm session key has not been received from an authenticated member"
                }
                require(keyOwnerAndHash.substringBefore('|') == sender) {
                    "Megolm session owner does not match the authenticated server event actor"
                }
                val result = MeshE2eeNative.call(
                    "megolm_decrypt",
                    JSONObject()
                        .put("sessionPickle", requireNotNull(state.read(megolmInboundRecord(groupId, sessionId))) {
                            "Megolm inbound session is missing"
                        })
                        .put("ciphertext", wrapper.getString("ciphertext"))
                )
                val eventType = event.optString("event_type")
                val item = JSONObject().put(
                    "type", if (eventType == "EDIT") "GROUP_MESSAGE_EDIT" else "GROUP_MESSAGE"
                ).put("sessionId", sessionId)
                    .put("senderDeviceId", event.optString("actor_device_id"))
                    .put("messageId", event.optString("message_id"))
                    .put("revision", event.optLong("revision", 1L))
                    .put("messageIndex", result.getLong("messageIndex"))
                    .put("plaintextBase64Url", result.getString("plaintextBase64Url"))
                val inbox = inboxWith(groupId, sequence, item)
                state.writeBatch(mapOf(
                    megolmInboundRecord(groupId, sessionId) to result.getString("sessionPickle"),
                    cursorKey to sequence.toString(),
                    inboxRecord(groupId) to inbox
                ))
                item
            }
            else -> {
                // Preserve forward compatibility: surface an unsupported record to the caller
                // while advancing the cursor, rather than permanently blocking event sync.
                state.write(cursorKey, sequence.toString())
                JSONObject().put("type", "UNSUPPORTED_CIPHERTEXT")
                    .put("eventType", event.optString("event_type")).put("sequence", sequence)
            }
        }
    }

    /** Decrypted messages/events survive process death until the application acknowledges them. */
    fun pendingInbox(groupId: String): JSONArray = synchronized(lock) {
        JSONArray(state.read(inboxRecord(groupId)) ?: "[]")
    }

    fun acknowledgeInboxEvent(groupId: String, eventSequence: Long) = synchronized(lock) {
        state.assertActive()
        require(eventSequence > 0)
        val key = inboxRecord(groupId)
        val current = JSONArray(state.read(key) ?: "[]")
        val retained = JSONArray()
        for (index in 0 until current.length()) {
            val entry = current.getJSONObject(index)
            if (entry.optLong("sequence") != eventSequence) retained.put(entry)
        }
        if (retained.length() == 0) state.delete(key) else state.write(key, retained.toString())
    }

    /**
     * Reads a content key received through an authenticated Olm direct message. The key
     * remains inside the AES-GCM/Keystore-protected E2EE state vault and is released only
     * when the token, recipient identity, fingerprint and content AAD hash all match.
     */
    fun privateContentKey(
        groupId: String,
        keyToken: String,
        ownerDeviceId: String,
        context: ByteArray,
        recipientDeviceId: String,
        recipientKeyFingerprint: String
    ): ByteArray? = synchronized(lock) {
        if (!groupId.matches(Regex("[a-f0-9]{64}")) ||
            !keyToken.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
            !ownerDeviceId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
            recipientDeviceId != identity.nodeId ||
            recipientKeyFingerprint != sha256Hex(identity.publicKey.toByteArray(Charsets.UTF_8))) return null
        val stored = runCatching { JSONObject(state.read(privateContentKeyRecord(groupId, keyToken)) ?: return null) }
            .getOrNull() ?: return null
        val expiresAt = stored.optLong("expiresAt", 0L)
        if (expiresAt <= System.currentTimeMillis()) {
            val indexKey = privateContentKeyIndexRecord(groupId)
            val current = JSONArray(state.read(indexKey) ?: "[]")
            val retained = JSONArray()
            for (index in 0 until current.length()) {
                val token = current.getString(index)
                if (token != keyToken) retained.put(token)
            }
            state.writeBatch(
                if (retained.length() == 0) emptyMap() else mapOf(indexKey to retained.toString()),
                setOf(privateContentKeyRecord(groupId, keyToken)) + if (retained.length() == 0) setOf(indexKey) else emptySet()
            )
            return null
        }
        if (stored.optString("ownerDeviceId") != ownerDeviceId ||
            stored.optString("recipientDeviceId") != recipientDeviceId ||
            stored.optString("recipientKeyFingerprint") != recipientKeyFingerprint ||
            stored.optString("contextHash") != sha256Hex(context)) return null
        val key = runCatching { decodeCanonical(stored.getString("contentKeyBase64Url")) }.getOrNull()
            ?: return null
        if (key.size != 32) {
            key.fill(0)
            return null
        }
        key
    }

    /** Create a new Megolm epoch and deliver its key individually to each active peer via Olm. */
    fun startGroupEpoch(client: MeshControlPlaneClient, groupId: String): JSONObject = synchronized(lock) {
        state.assertActive()
        // The server is authoritative for both the roster and readiness. Do not trust a caller-supplied list.
        val readiness = client.e2eeReadiness(groupId)
        require(readiness.optBoolean("allReady", false)) {
            "E2EE is blocked until every ACTIVE group device has published its authenticated identity and an unused one-time prekey"
        }
        val roster = readiness.getJSONArray("members")
        val activeRoster = activeRoster(roster)
        val activeMembers = activeRoster.map { it.deviceId }
        require(activeMembers.contains(identity.nodeId)) { "Local device is not an active group member" }
        val rosterFingerprint = rosterFingerprint(activeRoster)
        val members = activeMembers.filter { it != identity.nodeId }
        require(members.size in 1..1000) { "Megolm epoch must have 1..1000 remote recipients" }
        val created = MeshE2eeNative.call("megolm_create")
        val sessionId = created.getString("sessionId")
        // Persist the exact roster and a PENDING marker before any network I/O. If one peer has
        // not published a usable OTK yet, a later retry can safely resume this epoch without
        // accidentally sharing its key with a different/new roster.
        state.writeBatch(mapOf(
            megolmOutboundRecord(groupId) to created.getString("sessionPickle"),
            rosterRecord(groupId) to rosterFingerprint,
            epochReadyRecord(groupId) to MeshE2eeEpochGate.pending(sessionId, rosterFingerprint)
        ))
        val distribution = distributeGroupKey(client, groupId, members, sessionId, created.getString("sessionKey"))
        val recipients = distribution.getJSONArray("recipients")
        val failures = (0 until recipients.length()).map { recipients.getJSONObject(it) }
            .filterNot { it.optBoolean("sent") || it.optBoolean("queuedForRetry") }
        val allQueued = failures.isEmpty()
        distribution.put("allRecipientsQueued", allQueued)
        state.write(epochReadyRecord(groupId),
            if (allQueued) MeshE2eeEpochGate.ready(sessionId, rosterFingerprint) else MeshE2eeEpochGate.pending(sessionId, rosterFingerprint))
        distribution.put("rosterFingerprint", rosterFingerprint)
        distribution.put("messagingReady", allQueued)
        distribution
    }

    /**
     * Keep this sender's Megolm epoch bound to the authoritative ACTIVE roster.
     * A roster change forces a new epoch; no old session key is sent to newly joined devices.
     */
    fun ensureGroupEpochCurrent(client: MeshControlPlaneClient, groupId: String): JSONObject? = synchronized(lock) {
        state.assertActive()
        val members = client.listMembers(groupId).getJSONArray("members")
        val activeRoster = activeRoster(members)
        val active = activeRoster.map { it.deviceId }
        require(identity.nodeId in active && active.size >= 2) { "Local device is not in a multi-device ACTIVE E2EE group" }
        val fingerprint = rosterFingerprint(activeRoster)
        val current = state.read(rosterRecord(groupId))
        val outbound = state.read(megolmOutboundRecord(groupId))
        val epochStatus = state.read(epochReadyRecord(groupId))
        if (current == fingerprint && outbound != null && MeshE2eeEpochGate.canSend(epochStatus, fingerprint)) return null
        if (current == fingerprint && outbound != null) return resumeGroupEpochKeyDistribution(client, groupId)
        startGroupEpoch(client, groupId)
    }

    /** Retry key distribution only to the exact roster for which this epoch was created. */
    fun resumeGroupEpochKeyDistribution(client: MeshControlPlaneClient, groupId: String): JSONObject = synchronized(lock) {
        state.assertActive()
        val readiness = client.e2eeReadiness(groupId)
        require(readiness.optBoolean("allReady", false)) {
            "E2EE epoch recovery is waiting for every ACTIVE member to publish authenticated identity and one-time prekeys"
        }
        val pickle = requireNotNull(state.read(megolmOutboundRecord(groupId))) { "Group encryption epoch has not been initialized" }
        val roster = client.listMembers(groupId).getJSONArray("members")
        val activeRoster = activeRoster(roster)
        val active = activeRoster.map { it.deviceId }
        val expectedFingerprint = rosterFingerprint(activeRoster)
        require(state.read(rosterRecord(groupId)) == expectedFingerprint) {
            "Group membership changed since this Megolm epoch; create a fresh epoch instead of sharing the old key with new members"
        }
        val epochStatus = state.read(epochReadyRecord(groupId))
        require(MeshE2eeEpochGate.canResume(epochStatus, expectedFingerprint)) {
            "Saved Megolm epoch is not resumable for the current active roster"
        }
        val exported = MeshE2eeNative.call("megolm_export_session_key", JSONObject().put("sessionPickle", pickle))
        val members = active.filter { it != identity.nodeId }
        require(members.size in 1..1000) { "Megolm epoch must have 1..1000 remote recipients" }
        val distribution = distributeGroupKey(client, groupId, members, exported.getString("sessionId"), exported.getString("sessionKey"))
        val recipients = distribution.getJSONArray("recipients")
        val allQueued = (0 until recipients.length()).all { index ->
            val recipient = recipients.getJSONObject(index)
            recipient.optBoolean("sent") || recipient.optBoolean("queuedForRetry")
        }
        val sessionId = exported.getString("sessionId")
        state.write(epochReadyRecord(groupId),
            if (allQueued) MeshE2eeEpochGate.ready(sessionId, expectedFingerprint) else MeshE2eeEpochGate.pending(sessionId, expectedFingerprint))
        distribution.put("allRecipientsQueued", allQueued).put("messagingReady", allQueued)
        distribution
    }

    private fun distributeGroupKey(
        client: MeshControlPlaneClient,
        groupId: String,
        members: List<String>,
        sessionId: String,
        sessionKey: String
    ): JSONObject {
        val receipts = JSONArray()
        val keyMessage = JSONObject()
            .put("kind", GROUP_KEY_KIND)
            .put("groupId", groupId)
            .put("sessionId", sessionId)
            .put("sessionKey", sessionKey)
            .put("senderDeviceId", identity.nodeId)
            .toString().toByteArray(Charsets.UTF_8)
        members.forEach { member ->
            val receipt = runCatching { sendToDevice(client, groupId, member, keyMessage) }
                .fold(
                    { result -> JSONObject().put("deviceId", member).put("sent", !result.optBoolean("queuedForRetry"))
                        .put("queuedForRetry", result.optBoolean("queuedForRetry")) },
                    { JSONObject().put("deviceId", member).put("sent", false).put("queuedForRetry", false).put("error", safeError(it)) }
                )
            receipts.put(receipt)
        }
        return JSONObject().put("groupId", groupId).put("sessionId", sessionId).put("recipients", receipts)
    }

    /** Encrypt and relay a group message with the current Megolm sending ratchet. */
    fun sendGroupMessage(
        client: MeshControlPlaneClient,
        groupId: String,
        plaintext: ByteArray,
        expiresAt: Long? = null
    ): JSONObject = synchronized(lock) {
        state.assertActive()
        require(plaintext.isNotEmpty() && plaintext.size <= MAX_PLAINTEXT_BYTES)
        val nowSeconds = System.currentTimeMillis() / 1000L
        require(expiresAt == null || expiresAt in (nowSeconds + 1L)..(nowSeconds + 30L * 24L * 60L * 60L)) {
            "Message expiry must be within the next 30 days"
        }
        val roster = client.listMembers(groupId).getJSONArray("members")
        val activeRoster = activeRoster(roster)
        val active = activeRoster.map { it.deviceId }
        require(identity.nodeId in active && active.size >= 2) { "Local device is not in a multi-device ACTIVE E2EE group" }
        val currentFingerprint = rosterFingerprint(activeRoster)
        if (MeshE2eeEpochGate.mustRotate(state.read(rosterRecord(groupId)), currentFingerprint)) {
            // Membership changed: all new active devices must have usable signed prekeys before rotation.
            startGroupEpoch(client, groupId)
        } else if (!MeshE2eeEpochGate.canSend(state.read(epochReadyRecord(groupId)), currentFingerprint)) {
            // Resume the same saved epoch; never send group ciphertext before every key delivery
            // is either accepted by the service or durably queued ahead of it in the FIFO outbox.
            resumeGroupEpochKeyDistribution(client, groupId)
        }
        check(MeshE2eeEpochGate.canSend(state.read(epochReadyRecord(groupId)), currentFingerprint)) {
            "Group encryption is waiting for every active member's Megolm key delivery"
        }
        val record = megolmOutboundRecord(groupId)
        val pickle = requireNotNull(state.read(record)) { "Group encryption epoch has not been initialized" }
        checkOutboxCapacity(plaintext.size)
        val encrypted = MeshE2eeNative.call(
            "megolm_encrypt",
            JSONObject().put("sessionPickle", pickle).put("plaintextBase64Url", encode(plaintext))
        )
        val sessionId = encrypted.getString("sessionId")
        val messageId = UUID.randomUUID().toString().replace('-', '_')
        val transport = encode(
            JSONObject().put("v", 1).put("algorithm", MEGOLM_TRANSPORT)
                .put("sessionId", sessionId).put("ciphertext", encrypted.getString("ciphertext"))
                .toString().toByteArray(Charsets.UTF_8)
        )
        val createdAt = System.currentTimeMillis()
        val messageIndex = appendOwnedMessageState(groupId, messageId, createdAt, expiresAt)
        enqueueOutbox(groupId, messageId, transport, mapOf(
            record to encrypted.getString("sessionPickle"),
            ownedMessagesRecord(groupId) to messageIndex
        ), expiresAt)
        flushOutbox(client)
        JSONObject().put("messageId", messageId).put("sessionId", sessionId)
            .put("messageIndex", encrypted.getLong("messageIndex")).put("createdAt", createdAt)
            .put("expiresAt", expiresAt ?: JSONObject.NULL).put("queuedForRetry", isPending(messageId))
    }

    /** Retry all encrypted pending sends using their original IDs and ciphertexts (idempotent). */
    fun flushOutbox(client: MeshControlPlaneClient): Int = synchronized(lock) {
        state.assertActive()
        val raw = state.read(OUTBOX_RECORD) ?: return 0
        val queue = JSONArray(raw)
        val retained = JSONArray()
        var sent = 0
        var blockedByEarlierFailure = false
        for (index in 0 until queue.length()) {
            val item = queue.getJSONObject(index)
            if (blockedByEarlierFailure) {
                // Strict FIFO matters: a Megolm epoch key must reach members before messages
                // encrypted with that epoch, and Olm ratchet steps must not be reordered.
                retained.put(item)
                continue
            }
            val result = runCatching {
                client.sendCiphertext(
                    item.getString("groupId"), item.getString("messageId"), item.getString("ciphertext"),
                    item.optLong("expiresAt", 0L).takeIf { it > 0L }
                )
            }
            if (result.isSuccess) sent++ else {
                retained.put(item)
                blockedByEarlierFailure = true
            }
        }
        if (retained.length() == 0) state.delete(OUTBOX_RECORD) else state.write(OUTBOX_RECORD, retained.toString())
        sent
    }

    /** Recent locally-authored E2EE messages retained in the encrypted state vault for mutation UI. */
    fun ownedGroupMessages(groupId: String): JSONArray = synchronized(lock) {
        JSONArray(state.read(ownedMessagesRecord(groupId)) ?: "[]")
    }

    /**
     * Applies an author-signed edit or delete to a server-relayed E2EE message. The server remains
     * the revision authority; the local policy and detached signature provide an additional
     * device-bound check. A pending/offline message cannot be mutated until its CREATE event is
     * accepted by the control plane.
     */
    fun mutateGroupMessage(
        client: MeshControlPlaneClient,
        groupId: String,
        messageId: String,
        kind: com.meshnet.app.roadmap.MessageMutationKind,
        replacementPlaintext: ByteArray? = null
    ): JSONObject = synchronized(lock) {
        state.assertActive()
        require(groupId.matches(Regex("[A-Za-z0-9_-]{8,96}")) &&
            messageId.matches(Regex("[A-Za-z0-9_-]{8,96}")))
        if (kind == com.meshnet.app.roadmap.MessageMutationKind.EDIT) {
            require(replacementPlaintext != null && replacementPlaintext.isNotEmpty() && replacementPlaintext.size <= MAX_PLAINTEXT_BYTES)
        } else {
            require(replacementPlaintext == null)
        }
        flushOutbox(client)
        check(!isPending(messageId)) { "Message is still queued offline; reconnect and retry before editing or deleting" }
        val recordKey = ownedMessagesRecord(groupId)
        val records = JSONArray(state.read(recordKey) ?: "[]")
        val localIndex = (0 until records.length()).firstOrNull {
            records.optJSONObject(it)?.optString("messageId") == messageId
        } ?: throw SecurityException("Only messages authored by this device and listed in its encrypted local history can be changed")
        val local = records.getJSONObject(localIndex)
        check(!local.optBoolean("deleted", false)) { "Message is already deleted" }

        val remote = client.messageStatus(groupId, messageId)
        check(remote.optString("authorDeviceId") == identity.nodeId) { "Only the original message author may edit or delete this message" }
        check(remote.isNull("deletedAt") || remote.optLong("deletedAt", 0L) == 0L) { "Message is already deleted" }
        val currentRevision = remote.optLong("revision", 0L)
        check(currentRevision > 0L && currentRevision < Long.MAX_VALUE) { "Server message revision is invalid" }
        val now = System.currentTimeMillis()
        val expirySeconds = if (remote.isNull("expiresAt")) 0L else remote.optLong("expiresAt", 0L)
        val expiryAtMs = if (expirySeconds <= 0L) Long.MAX_VALUE else
            runCatching { Math.multiplyExact(expirySeconds, 1000L) }.getOrDefault(Long.MAX_VALUE)
        val mutation = com.meshnet.app.roadmap.MessageMutation.create(
            identity, groupId, messageId, currentRevision + 1L, kind, now
        )
        val nextRevision = com.meshnet.app.roadmap.MessageEditDeleteExpiry().applyVerified(
            currentRevision = currentRevision,
            authorId = identity.nodeId,
            groupId = groupId,
            mutation = mutation,
            now = now,
            expiryAt = expiryAtMs,
            verifier = com.meshnet.app.roadmap.MessageMutationSignatureVerifier { _, _, _, payload, signature ->
                MeshDeviceIdentity.verifyDetachedBytes(
                    identity.publicKey, identity.nodeId,
                    com.meshnet.app.roadmap.MessageMutation.DOMAIN, payload, signature
                )
            }
        ) ?: throw SecurityException("Message mutation failed signature, expiry or revision policy")

        val replacementTransport = if (kind == com.meshnet.app.roadmap.MessageMutationKind.EDIT) {
            val outboundRecord = megolmOutboundRecord(groupId)
            val pickle = requireNotNull(state.read(outboundRecord)) { "Group encryption epoch is unavailable" }
            val encrypted = MeshE2eeNative.call(
                "megolm_encrypt",
                JSONObject().put("sessionPickle", pickle)
                    .put("plaintextBase64Url", encode(requireNotNull(replacementPlaintext)))
            )
            // Persist the advanced Megolm ratchet before network I/O; a failed request consumes
            // this index but can never cause the same ratchet state to be reused.
            state.write(outboundRecord, encrypted.getString("sessionPickle"))
            encode(
                JSONObject().put("v", 1).put("algorithm", MEGOLM_TRANSPORT)
                    .put("sessionId", encrypted.getString("sessionId"))
                    .put("ciphertext", encrypted.getString("ciphertext"))
                    .toString().toByteArray(Charsets.UTF_8)
            )
        } else null

        val response = client.mutateCiphertext(
            groupId, messageId, kind.name, currentRevision, replacementTransport, mutation
        )
        check(response.optLong("revision", -1L) == nextRevision) { "Control-plane returned an unexpected message revision" }
        local.put("revision", nextRevision)
            .put("updatedAt", now)
            .put("deleted", kind == com.meshnet.app.roadmap.MessageMutationKind.DELETE)
        state.write(recordKey, records.toString())
        response.put("messageId", messageId).put("kind", kind.name)
    }

    private fun appendOwnedMessageState(groupId: String, messageId: String, createdAt: Long, expiresAt: Long?): String {
        val rows = JSONArray(state.read(ownedMessagesRecord(groupId)) ?: "[]")
        val retained = JSONArray()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            if (row.optString("messageId") != messageId) retained.put(row)
        }
        val record = JSONObject().put("messageId", messageId).put("revision", 1)
            .put("createdAt", createdAt).put("updatedAt", createdAt).put("deleted", false)
        if (expiresAt != null) record.put("expiresAt", expiresAt)
        retained.put(record)
        val bounded = JSONArray()
        val start = (retained.length() - MAX_OWNED_MESSAGE_HISTORY).coerceAtLeast(0)
        for (index in start until retained.length()) bounded.put(retained.getJSONObject(index))
        return bounded.toString()
    }

    private data class OlmDecryptResult(val plaintext: ByteArray, val stateUpdates: Map<String, String>)

    private fun decryptOlm(client: MeshControlPlaneClient, groupId: String, senderDeviceId: String, ciphertext: String): OlmDecryptResult {
        val record = olmRecord(senderDeviceId)
        val session = state.read(record)
        val result = if (session == null) {
            val identityBundle = client.fetchDeviceIdentityBundle(groupId, senderDeviceId)
            val signed = identityBundle.getJSONObject("signedPreKey")
            verifySignedIdentity(senderDeviceId, signed)
            val account = requireNotNull(state.read(ACCOUNT_RECORD)) { "Local Olm account is not initialized" }
            val received = MeshE2eeNative.call(
                "olm_receive_prekey",
                JSONObject().put("accountPickle", account)
                    .put("peerIdentityKey", signed.getString("publicKey"))
                    .put("ciphertext", ciphertext)
            )
            OlmDecryptResult(
                decodeCanonical(received.getString("plaintextBase64Url")),
                mapOf(
                    ACCOUNT_RECORD to received.getString("accountPickle"),
                    record to received.getString("sessionPickle")
                )
            )
        } else {
            val decrypted = MeshE2eeNative.call(
                "olm_decrypt", JSONObject().put("sessionPickle", session).put("ciphertext", ciphertext)
            )
            OlmDecryptResult(
                decodeCanonical(decrypted.getString("plaintextBase64Url")),
                mapOf(record to decrypted.getString("sessionPickle"))
            )
        }
        return result
    }

    private fun verifySignedIdentity(deviceId: String, signed: JSONObject) {
        require(signed.getInt("keyId") > 0)
        val curve = decodeCanonical(signed.getString("publicKey"))
        val ed = decodeCanonical(signed.getString("ed25519PublicKey"))
        require(curve.size == 32 && ed.size == 32) { "Peer E2EE identity key size is invalid" }
        val devicePublic = signed.getString("devicePublicKey")
        require(MeshDeviceIdentity.verifyPublicKeyBinding(devicePublic, deviceId)) { "Peer P-256 device ID binding is invalid" }
        val payload = MeshPreKeyProtocol.signingPayload(deviceId, signed.getInt("keyId"), curve, ed)
        require(
            MeshDeviceIdentity.verifyDetached(
                devicePublic, deviceId, MeshPreKeyProtocol.SIGNATURE_DOMAIN, payload, signed.getString("signature")
            )
        ) { "Peer Curve25519/Ed25519 keys are not authenticated by its enrolled P-256 device key" }
    }


    private fun verifySignedOneTimePreKey(deviceId: String, signedIdentity: JSONObject, oneTime: JSONObject) {
        val keyId = oneTime.getInt("keyId")
        require(keyId > 0) { "Peer one-time prekey ID is invalid" }
        val publicKey = decodeCanonical(oneTime.getString("publicKey"))
        require(publicKey.size == 32) { "Peer one-time prekey must be 32 bytes" }
        val devicePublic = signedIdentity.getString("devicePublicKey")
        val payload = MeshPreKeyProtocol.oneTimePreKeyPayload(deviceId, keyId, publicKey)
        require(
            MeshDeviceIdentity.verifyDetached(
                devicePublic, deviceId, MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN,
                payload, oneTime.getString("signature")
            )
        ) { "Peer one-time prekey is not authenticated by its enrolled P-256 device identity" }
    }

    private fun isPending(messageId: String): Boolean = runCatching {
        val queue = JSONArray(state.read(OUTBOX_RECORD) ?: "[]")
        (0 until queue.length()).any { queue.getJSONObject(it).optString("messageId") == messageId }
    }.getOrDefault(true)

    private fun inboxWith(groupId: String, sequence: Long, item: JSONObject): String {
        val key = inboxRecord(groupId)
        val current = JSONArray(state.read(key) ?: "[]")
        val messageId = item.optString("messageId")
        val materializedMessageTypes = setOf(
            "GROUP_MESSAGE", "GROUP_MESSAGE_EDIT", "MESSAGE_DELETED", "MESSAGE_EXPIRED"
        )
        val replacesExistingMessage = item.optString("type") in materializedMessageTypes && messageId.isNotBlank()
        val queue = JSONArray()
        // Materialize the latest revision of an unacknowledged group message instead of
        // showing CREATE and EDIT as two different chat messages. The sequence moves forward
        // with the revision/tombstone, so acknowledgement always applies to the visible state.
        for (index in 0 until current.length()) {
            val old = current.optJSONObject(index) ?: continue
            val samePendingMessage = replacesExistingMessage && old.optString("messageId") == messageId &&
                old.optString("type") in materializedMessageTypes
            if (!samePendingMessage) queue.put(old)
        }
        require(queue.length() < MAX_PENDING_INBOX) {
            "Encrypted inbox is full; acknowledge displayed messages before syncing more messages"
        }
        item.put("sequence", sequence)
        queue.put(item)
        return queue.toString()
    }

    private fun checkOutboxCapacity(plaintextBytes: Int) {
        require(plaintextBytes in 1..MAX_PLAINTEXT_BYTES)
        val current = state.read(OUTBOX_RECORD)?.toByteArray(Charsets.UTF_8)?.size ?: 2
        val estimated = current + (plaintextBytes * 3) + 4096 // Megolm/Olm envelope plus outer base64 and JSON
        require(estimated <= MAX_OUTBOX_BYTES) {
            "Encrypted outbox byte limit reached; reconnect and flush queued sends before encrypting more data"
        }
        require(JSONArray(state.read(OUTBOX_RECORD) ?: "[]").length() < MAX_PENDING_OUTBOX) {
            "Encrypted outbox is full; reconnect and flush pending sends"
        }
    }

    private fun enqueueOutbox(
        groupId: String,
        messageId: String,
        ciphertext: String,
        stateUpdates: Map<String, String> = emptyMap(),
        expiresAt: Long? = null
    ) {
        val queue = JSONArray(state.read(OUTBOX_RECORD) ?: "[]")
        require(queue.length() < MAX_PENDING_OUTBOX) { "Encrypted outbox is full; reconnect and flush pending sends" }
        val queued = JSONObject().put("groupId", groupId).put("messageId", messageId).put("ciphertext", ciphertext)
        if (expiresAt != null) queued.put("expiresAt", expiresAt)
        queue.put(queued)
        require(queue.toString().toByteArray(Charsets.UTF_8).size <= MAX_OUTBOX_BYTES) {
            "Encrypted outbox byte limit reached; reconnect and flush queued sends before encrypting more data"
        }
        state.writeBatch(stateUpdates + (OUTBOX_RECORD to queue.toString()))
    }

    private fun decodeCanonical(value: String): ByteArray {
        require(value.isNotEmpty() && value.length <= 1024 * 1024)
        val decoded = Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val canonical = Base64.encodeToString(decoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(canonical == value) { "Non-canonical base64url" }
        return decoded
    }

    private fun encode(value: ByteArray): String =
        Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun cursorRecord(groupId: String) = "event-cursor:$groupId"
    private fun ownedMessagesRecord(groupId: String) = "owned-group-messages:$groupId:${identity.nodeId}"
    private fun rosterRecord(groupId: String) = "megolm-roster:$groupId:${identity.nodeId}"
    private fun epochReadyRecord(groupId: String) = "megolm-epoch-status:$groupId:${identity.nodeId}"
    private data class RosterIdentity(val deviceId: String, val joinedAfterSeq: Long)

    private fun activeRoster(members: JSONArray): List<RosterIdentity> =
        (0 until members.length()).map { index ->
            val row = members.getJSONObject(index)
            RosterIdentity(row.getString("deviceId"), row.getLong("joinedAfterSeq"))
        }.sortedWith(compareBy<RosterIdentity> { it.deviceId }.thenBy { it.joinedAfterSeq })

    private fun rosterFingerprint(members: List<RosterIdentity>): String =
        sha256Hex(members.joinToString("\n") { "${it.deviceId}:${it.joinedAfterSeq}" }.toByteArray(Charsets.UTF_8))
    private fun megolmKeyHashRecord(groupId: String, sessionId: String) =
        "megolm-keyhash:$groupId:${sha256Hex(sessionId.toByteArray()).take(24)}"
    private fun inboxRecord(groupId: String) = "message-inbox:$groupId"
    private fun privateContentKeyRecord(groupId: String, tokenId: String) =
        "private-content-key:$groupId:${sha256Hex(tokenId.toByteArray(Charsets.US_ASCII)).take(24)}"
    private fun privateContentKeyIndexRecord(groupId: String) = "private-content-key-index:$groupId"
    private fun olmRecord(peerDeviceId: String) = "olm-session:$peerDeviceId"
    private fun megolmOutboundRecord(groupId: String) = "megolm-out:$groupId:${identity.nodeId}"
    private fun megolmInboundRecord(groupId: String, sessionId: String) =
        "megolm-in:$groupId:${MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray()).take(12).joinToString("") { "%02x".format(it) }}"

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun safeError(error: Throwable): String =
        error.message?.take(120)?.replace(Regex("[\\r\\n]"), " ") ?: "E2EE delivery failed"

    private companion object {
        const val ACCOUNT_RECORD = "olm-account"
        const val OUTBOX_RECORD = "encrypted-outbox"
        const val SIGNED_PREKEY_ID = 1
        const val INITIAL_OTK_COUNT = 32
        const val OTK_REPLENISH_THRESHOLD = 16
        const val MAX_PLAINTEXT_BYTES = 256 * 1024
        const val MAX_PENDING_OUTBOX = 100
        const val MAX_PENDING_INBOX = 1000
        const val MAX_OWNED_MESSAGE_HISTORY = 100
        const val MAX_PRIVATE_CONTENT_KEYS = 2048
        const val MAX_OUTBOX_BYTES = 2 * 1024 * 1024
        const val OLM_TRANSPORT = "meshnet-olm-recipient-v1"
        const val MEGOLM_TRANSPORT = "meshnet-megolm-group-v1"
        const val GROUP_KEY_KIND = "MEGOLM_SESSION_KEY_V1"
    }
}
