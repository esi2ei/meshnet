package com.meshnet.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.security.KeyStore
import java.time.Instant
import java.time.ZoneId

/**
 * Offline signed payment-request/receipt envelope.
 *
 * This is deliberately NOT a money ledger: an offline device cannot establish global
 * balance or prevent the same value being signed for multiple recipients. Amounts are
 * local demonstration units and receipts remain provisional until an authoritative
 * settlement system exists.
 */
class MeshOfflineWalletStore(context: Context, walletId: String = "primary") {
    private val walletId = walletId.also { require(it.matches(Regex("[a-zA-Z0-9_-]{1,32}"))) { "Invalid local wallet ID" } }
    private val keyAlias = "meshnet-offline-wallet-signing-$walletId"
    data class Receipt(
        val id: String,
        val sender: String,
        val recipient: String,
        val amountMinor: Long,
        val asset: String,
        val createdAt: Long
    )

    private val preferences = context.applicationContext
        .getSharedPreferences("$PREFERENCES-$walletId", Context.MODE_PRIVATE)

    @Synchronized
    fun address(): String = addressFor(identity().public.encoded)

    @Synchronized
    fun createPayment(recipientAddress: String, amountMinor: Long): String {
        require(recipientAddress.matches(Regex("[0-9a-f]{64}"))) { "Recipient wallet address is invalid" }
        require(amountMinor in 1..MAX_AMOUNT_MINOR) { "Amount must be a positive supported integer" }
        val pair = identity()
        val senderAddress = addressFor(pair.public.encoded)
        require(recipientAddress != senderAddress) { "Cannot transfer to the same wallet" }
        val id = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        val unsigned = JSONObject()
            .put("version", VERSION)
            .put("id", id)
            .put("asset", ASSET_CODE)
            .put("amountMinor", amountMinor)
            .put("sender", senderAddress)
            .put("senderPublicKey", encode(pair.public.encoded))
            .put("recipient", recipientAddress)
            .put("createdAt", createdAt)
        val signature = Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(pair.private)
            update(canonical(unsigned))
            sign()
        }
        return JSONObject(unsigned.toString())
            .put("signature", encode(signature))
            .toString()
    }

    @Synchronized
    fun acceptPayment(payload: String): Receipt {
        val json = verifyPaymentPayload(payload)
        val id = json.getString("id")
        val amount = json.getLong("amountMinor")
        val sender = json.getString("sender")
        val recipient = json.getString("recipient")
        require(recipient == address()) { "This payment is addressed to a different wallet" }
        val createdAt = json.getLong("createdAt")

        val received = readIds()
        require(id !in received) { "This offline payment was already imported on this device" }
        // Fail closed rather than evict replay IDs: forgetting an old ID could make a
        // previously accepted offline voucher importable again after storage pressure.
        require(received.size < MAX_RECEIVED_PAYMENTS) {
            "Offline receipt protection is full; reconcile/export wallet history before accepting more vouchers"
        }
        received.add(id)
        val receipt = Receipt(id, sender, recipient, amount, ASSET_CODE, createdAt)
        val history = readHistory()
        history.put(
            JSONObject()
                .put("id", receipt.id)
                .put("sender", receipt.sender)
                .put("recipient", receipt.recipient)
                .put("amountMinor", receipt.amountMinor)
                .put("asset", receipt.asset)
                .put("createdAt", receipt.createdAt)
        )
        // Keep the display history bounded independently; replay IDs are never pruned.
        while (history.length() > MAX_HISTORY_ENTRIES) history.remove(0)
        check(preferences.edit()
            .putStringSet(KEY_RECEIVED_IDS, received)
            .putString(KEY_HISTORY, history.toString())
            .commit()) { "Could not persist offline payment receipt and replay protection" }
        return receipt
    }

    data class OutgoingTransfer(
        val id: String,
        val recipient: String,
        val amountMinor: Long,
        val createdAt: Long,
        val status: String
    )

    data class PendingVoucher(val id: String, val payload: String)

    data class BudgetStatus(
        val enabled: Boolean,
        val dailyCap: Long,
        val spentToday: Long,
        val remaining: Long,
        val alertPercent: Int,
        val alertDue: Boolean,
        val day: String,
        val clockRollbackDetected: Boolean
    )

    /** Persist the user's local daily cap. A cap is a device-local guard, not a global balance. */
    @Synchronized
    fun configureDailyBudget(enabled: Boolean, dailyCap: Long, alertPercent: Int): BudgetStatus =
        synchronized(BUDGET_LOCK) {
            require(dailyCap in 0..MAX_AMOUNT_MINOR) { "Daily cap is outside the supported local-unit range" }
            require(alertPercent in 1..100) { "Budget alert must be between 1 and 100 percent" }
            require(!enabled || dailyCap > 0) { "Set a positive daily cap before enabling the budget guard" }
            check(preferences.edit()
                .putBoolean(KEY_BUDGET_ENABLED, enabled)
                .putLong(KEY_DAILY_CAP, dailyCap)
                .putInt(KEY_ALERT_PERCENT, alertPercent)
                .commit()) { "Could not persist offline wallet budget settings" }
            budgetStatus()
        }

    @Synchronized
    fun budgetStatus(now: Long = System.currentTimeMillis()): BudgetStatus = synchronized(BUDGET_LOCK) {
        require(now > 0L) { "Invalid budget clock" }
        val today = localDay(now)
        val storedDay = preferences.getString(KEY_SPEND_DAY, null)
        var effectiveDay = storedDay ?: today
        var spent = preferences.getLong(KEY_SPENT_TODAY, 0L).coerceAtLeast(0L)
        var rollback = false
        if (storedDay == null) {
            check(preferences.edit().putString(KEY_SPEND_DAY, today).putLong(KEY_SPENT_TODAY, 0L).commit()) {
                "Could not initialize offline wallet daily budget journal"
            }
            effectiveDay = today
            spent = 0L
        } else if (today > storedDay) {
            check(preferences.edit().putString(KEY_SPEND_DAY, today).putLong(KEY_SPENT_TODAY, 0L).commit()) {
                "Could not roll over offline wallet daily budget journal"
            }
            effectiveDay = today
            spent = 0L
        } else if (today < storedDay) {
            // A device clock rollback must not reset or bypass the persisted local spending cap.
            rollback = true
        }
        val enabled = preferences.getBoolean(KEY_BUDGET_ENABLED, false)
        val cap = preferences.getLong(KEY_DAILY_CAP, 0L).coerceAtLeast(0L)
        val alertPercent = preferences.getInt(KEY_ALERT_PERCENT, 80).coerceIn(1, 100)
        val budget = com.meshnet.app.roadmap.WalletBudget(walletId, cap, spent, alertPercent)
        BudgetStatus(
            enabled = enabled, dailyCap = cap, spentToday = spent,
            remaining = if (enabled && cap >= spent) cap - spent else 0L,
            alertPercent = alertPercent,
            alertDue = enabled && com.meshnet.app.roadmap.BudgetCapsAlertsAndRecovery.shouldAlert(budget),
            day = effectiveDay, clockRollbackDetected = rollback
        )
    }

    private fun localDay(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    /** Persist the signed voucher before any radio send is attempted. */
    @Synchronized
    fun recordOutgoing(payload: String) = synchronized(BUDGET_LOCK) {
        val json = verifyPaymentPayload(payload)
        require(json.getString("sender") == address()) { "Outgoing voucher belongs to another wallet" }
        val id = json.getString("id")
        val recipient = json.getString("recipient")
        val amount = json.getLong("amountMinor")
        val createdAt = json.getLong("createdAt")
        val budget = budgetStatus(createdAt)
        require(!budget.clockRollbackDetected) { "Device clock moved backwards; offline wallet spending is locked until the local day catches up" }
        if (budget.enabled) {
            val policyBudget = com.meshnet.app.roadmap.WalletBudget(walletId, budget.dailyCap, budget.spentToday, budget.alertPercent)
            require(com.meshnet.app.roadmap.BudgetCapsAlertsAndRecovery.maySpend(policyBudget, amount)) {
                "Daily offline wallet cap exceeded (${budget.spentToday}/${budget.dailyCap} local units)"
            }
        }
        val nextSpent = Math.addExact(budget.spentToday, amount)
        val entries = readOutgoing()
        require((0 until entries.length()).none { entries.optJSONObject(it)?.optString("id") == id }) {
            "Outgoing voucher is already recorded"
        }
        require(entries.length() < MAX_OUTGOING_ENTRIES) {
            "Offline outgoing history is full; export or reconcile it before creating more vouchers"
        }
        // Re-verify the complete local voucher journal before extending it. This is a
        // device-local consistency check only; it cannot detect spends on disconnected peers.
        reconcileOutgoingSpendClaims(entries, payload, System.currentTimeMillis())
        entries.put(JSONObject()
            .put("id", id)
            .put("recipient", recipient)
            .put("amountMinor", amount)
            .put("createdAt", createdAt)
            .put("payload", payload)
            .put("status", "QUEUED"))
        check(preferences.edit()
            .putString(KEY_OUTGOING, entries.toString())
            .putString(KEY_SPEND_DAY, budget.day)
            .putLong(KEY_SPENT_TODAY, nextSpent)
            .commit()) {
            "Could not atomically persist outgoing transfer and daily budget usage"
        }
    }

    /**
     * Runs the roadmap spend reconciliation over the exact signed vouchers held in this
     * device's outgoing journal. It rejects tampered persisted metadata, duplicate nonces,
     * conflicting destinations/assets and invalid sender signatures before another voucher
     * is committed. This does not establish global/offline double-spend prevention.
     */
    private fun reconcileOutgoingSpendClaims(entries: JSONArray, candidatePayload: String, now: Long) {
        val claims = ArrayList<com.meshnet.app.roadmap.SpendClaim>(entries.length() + 1)
        val publicKeysByWallet = linkedMapOf<String, ByteArray>()

        fun appendClaim(
            signedPayload: String,
            expectedId: String? = null,
            expectedRecipient: String? = null,
            expectedAmount: Long? = null,
            expectedCreatedAt: Long? = null
        ) {
            val json = verifyPaymentPayload(signedPayload)
            val id = json.getString("id")
            val sender = json.getString("sender")
            val recipient = json.getString("recipient")
            val amount = json.getLong("amountMinor")
            val createdAt = json.getLong("createdAt")
            require(sender == address()) { "Outgoing voucher journal contains a different wallet identity" }
            require((expectedId == null || expectedId == id) &&
                (expectedRecipient == null || expectedRecipient == recipient) &&
                (expectedAmount == null || expectedAmount == amount) &&
                (expectedCreatedAt == null || expectedCreatedAt == createdAt)) {
                "Outgoing voucher metadata does not match its sender-signed payload"
            }

            val senderPublicKey = decodeCanonicalBase64(json.getString("senderPublicKey"))
            val priorKey = publicKeysByWallet.putIfAbsent(sender, senderPublicKey)
            require(priorKey == null || priorKey.contentEquals(senderPublicKey)) {
                "Outgoing voucher journal contains conflicting public keys for one wallet"
            }
            val signature = decodeCanonicalBase64(json.getString("signature"))
            val unsigned = JSONObject(json.toString()).apply { remove("signature") }
            claims += com.meshnet.app.roadmap.SpendClaim(
                nonce = id,
                walletId = sender,
                amount = amount,
                createdAt = createdAt,
                signatureVerified = false,
                signature = signature,
                recipientId = recipient,
                asset = json.getString("asset"),
                signedPayload = canonical(unsigned)
            )
        }

        for (index in 0 until entries.length()) {
            val row = entries.optJSONObject(index)
                ?: throw IllegalArgumentException("Outgoing voucher journal contains an invalid row")
            val state = row.optString("status")
            require(state == "QUEUED" || state == "RECEIVED") {
                "Outgoing voucher journal contains an unsupported state"
            }
            appendClaim(
                signedPayload = row.getString("payload"),
                expectedId = row.getString("id"),
                expectedRecipient = row.getString("recipient"),
                expectedAmount = row.getLong("amountMinor"),
                expectedCreatedAt = row.getLong("createdAt")
            )
        }
        appendClaim(candidatePayload)

        val resolutions = com.meshnet.app.roadmap.DoubleSpendReconciliation().resolveVerified(
            claims = claims,
            now = now,
            // Local history does not expire with the wall clock; signature and future-clock
            // checks still apply. A global ledger would need its own explicit expiry policy.
            maxClaimAgeMs = Long.MAX_VALUE,
            verifier = com.meshnet.app.roadmap.SpendClaimSignatureVerifier { walletAddress, transcript, signature ->
                val keyBytes = publicKeysByWallet[walletAddress]
                if (keyBytes == null || addressFor(keyBytes) != walletAddress) {
                    false
                } else {
                    runCatching {
                        val publicKey = KeyFactory.getInstance(KEY_ALGORITHM)
                            .generatePublic(X509EncodedKeySpec(keyBytes))
                        Signature.getInstance(SIGNATURE_ALGORITHM).run {
                            initVerify(publicKey)
                            update(transcript)
                            verify(signature)
                        }
                    }.getOrDefault(false)
                }
            }
        )
        require(resolutions.size == claims.size &&
            resolutions.all { it.status == com.meshnet.app.roadmap.SpendClaimStatus.UNIQUE_LOCAL_CLAIM }) {
            "Outgoing voucher journal contains a duplicate, conflicting or unverifiable local spend claim"
        }
    }

    /** The recipient signs an application-level acknowledgement after its receipt is durable. */
    @Synchronized
    fun createAcknowledgement(receipt: Receipt): String {
        require(receipt.recipient == address()) { "Receipt belongs to another recipient wallet" }
        val pair = identity()
        val unsigned = JSONObject()
            .put("version", VERSION)
            .put("voucherId", receipt.id)
            .put("sender", receipt.sender)
            .put("recipient", receipt.recipient)
            .put("amountMinor", receipt.amountMinor)
            .put("recipientPublicKey", encode(pair.public.encoded))
            .put("acknowledgedAt", System.currentTimeMillis())
        val signature = Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(pair.private)
            update(canonicalAcknowledgement(unsigned))
            sign()
        }
        return JSONObject(unsigned.toString()).put("signature", encode(signature)).toString()
    }

    /** Verify that the actual recipient wallet acknowledged the exact queued voucher. */
    @Synchronized
    fun acceptAcknowledgement(payload: String): OutgoingTransfer {
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) { "Acknowledgement is too large" }
        val json = JSONObject(payload)
        require(json.optInt("version", -1) == VERSION) { "Unsupported acknowledgement version" }
        val id = json.getString("voucherId")
        val sender = json.getString("sender")
        val recipient = json.getString("recipient")
        val amount = json.getLong("amountMinor")
        val acknowledgedAt = json.getLong("acknowledgedAt")
        require(sender == address()) { "Acknowledgement is addressed to another sender wallet" }
        require(amount in 1..MAX_AMOUNT_MINOR && acknowledgedAt > 0L)
        val recipientKey = Base64.decode(json.getString("recipientPublicKey"), Base64.URL_SAFE or Base64.NO_WRAP)
        require(addressFor(recipientKey) == recipient) { "Recipient wallet address does not match its public key" }
        val publicKey = KeyFactory.getInstance(KEY_ALGORITHM).generatePublic(X509EncodedKeySpec(recipientKey))
        val signatureBytes = Base64.decode(json.getString("signature"), Base64.URL_SAFE or Base64.NO_WRAP)
        val unsigned = JSONObject(json.toString()).apply { remove("signature") }
        val valid = Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initVerify(publicKey)
            update(canonicalAcknowledgement(unsigned))
            verify(signatureBytes)
        }
        require(valid) { "Recipient acknowledgement signature is invalid" }

        val entries = readOutgoing()
        val index = (0 until entries.length()).firstOrNull { entries.optJSONObject(it)?.optString("id") == id }
            ?: throw IllegalArgumentException("Acknowledgement does not match a queued outgoing voucher")
        val item = entries.getJSONObject(index)
        require(item.getString("recipient") == recipient && item.getLong("amountMinor") == amount) {
            "Acknowledgement does not match the queued recipient and amount"
        }
        item.put("status", "RECEIVED").put("acknowledgedAt", acknowledgedAt)
        check(preferences.edit().putString(KEY_OUTGOING, entries.toString()).commit()) {
            "Could not persist recipient acknowledgement"
        }
        return OutgoingTransfer(id, recipient, amount, item.getLong("createdAt"), "RECEIVED")
    }

    /** Return exact signed vouchers that still need a recipient acknowledgement. */
    @Synchronized
    fun pendingOutgoingVouchers(): List<PendingVoucher> {
        val array = readOutgoing()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                if (item.getString("status") == "RECEIVED") return@runCatching null
                PendingVoucher(item.getString("id"), item.getString("payload"))
            }.getOrNull()
        }
    }

    @Synchronized
    fun outgoingHistory(): List<OutgoingTransfer> {
        val array = readOutgoing()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                OutgoingTransfer(
                    item.getString("id"), item.getString("recipient"), item.getLong("amountMinor"),
                    item.getLong("createdAt"), item.getString("status")
                )
            }.getOrNull()
        }
    }

    private fun readOutgoing(): JSONArray =
        runCatching { JSONArray(preferences.getString(KEY_OUTGOING, "[]")) }.getOrDefault(JSONArray())

    private fun canonicalAcknowledgement(json: JSONObject): ByteArray {
        val fields = listOf("version", "voucherId", "sender", "recipient", "amountMinor", "recipientPublicKey", "acknowledgedAt")
        return fields.joinToString("\n") { key -> "$key=${json.get(key)}" }.toByteArray(Charsets.UTF_8)
    }

    @Synchronized
    fun receiptById(id: String): Receipt? = history().firstOrNull { it.id == id }

    @Synchronized
    fun history(): List<Receipt> {
        val array = readHistory()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                Receipt(
                    item.getString("id"), item.getString("sender"), item.getString("recipient"),
                    item.getLong("amountMinor"), item.getString("asset"), item.getLong("createdAt")
                )
            }.getOrNull()
        }
    }

    @Synchronized
    fun clear() {
        check(preferences.edit().clear().commit()) { "Could not clear offline wallet data" }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(keyAlias)) keyStore.deleteEntry(keyAlias)
    }

    private fun identity(): KeyPair {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val privateKey = keyStore.getKey(keyAlias, null) as? java.security.PrivateKey
        val certificate = keyStore.getCertificate(keyAlias)
        if (privateKey != null && certificate != null) {
            val pair = KeyPair(certificate.publicKey, privateKey)
            val fingerprint = signingKeyFingerprint(certificate.publicKey.encoded)
            val recordedFingerprint = preferences.getString(KEY_IDENTITY_FINGERPRINT, null)
            if (recordedFingerprint != null && recordedFingerprint != fingerprint) {
                throw IllegalStateException(
                    "Offline wallet signing key does not match its recorded identity; recovery is required"
                )
            }
            if (recordedFingerprint == null) {
                check(preferences.edit().putString(KEY_IDENTITY_FINGERPRINT, fingerprint).commit()) {
                    "Unable to persist offline wallet signing identity"
                }
            }
            return pair
        }

        // Signed receipts/vouchers and the explicit fingerprint marker are bound to this
        // wallet's Keystore public key. Never create a new key over retained identity state.
        val hasPersistedWalletRecords =
            preferences.contains(KEY_IDENTITY_FINGERPRINT) ||
                preferences.contains(KEY_RECEIVED_IDS) ||
                preferences.contains(KEY_HISTORY) ||
                preferences.contains(KEY_OUTGOING)
        if (keyStore.containsAlias(keyAlias) || hasPersistedWalletRecords) {
            throw IllegalStateException(
                "Offline wallet signing identity is missing or unusable while wallet records remain; " +
                    "refusing to generate a replacement key. Preserve the journal and use explicit recovery."
            )
        }

        val generator = KeyPairGenerator.getInstance(KEY_ALGORITHM, ANDROID_KEYSTORE)
        generator.initialize(
            android.security.keystore.KeyGenParameterSpec.Builder(
                keyAlias,
                android.security.keystore.KeyProperties.PURPOSE_SIGN or
                    android.security.keystore.KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                .build()
        )
        val pair = generator.generateKeyPair()
        val fingerprint = signingKeyFingerprint(pair.public.encoded)
        if (!preferences.edit().putString(KEY_IDENTITY_FINGERPRINT, fingerprint).commit()) {
            keyStore.deleteEntry(keyAlias)
            throw IllegalStateException("Unable to persist offline wallet signing identity")
        }
        return pair
    }

    private fun signingKeyFingerprint(publicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKey)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * Verify the exact signed voucher before either accepting it or placing it in the
     * outgoing retry journal. A caller cannot persist an unsigned or forged "pending" payment.
     */
    private fun verifyPaymentPayload(payload: String): JSONObject {
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) { "Payment payload is too large" }
        val json = JSONObject(payload)
        require(json.optInt("version", -1) == VERSION) { "Unsupported offline payment version" }
        require(json.optString("asset") == ASSET_CODE) { "Unsupported offline asset" }
        require(json.getString("id").matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid payment identifier" }
        require(json.getLong("amountMinor") in 1..MAX_AMOUNT_MINOR) { "Invalid payment amount" }
        require(json.getString("sender").matches(Regex("[0-9a-f]{64}"))) { "Invalid sender wallet address" }
        require(json.getString("recipient").matches(Regex("[0-9a-f]{64}"))) { "Invalid recipient wallet address" }
        require(json.getLong("createdAt") > 0L) { "Invalid payment timestamp" }
        val senderPublicKey = decodeCanonicalBase64(json.getString("senderPublicKey"))
        require(addressFor(senderPublicKey) == json.getString("sender")) {
            "Sender wallet address does not match its public key"
        }
        val publicKey = KeyFactory.getInstance(KEY_ALGORITHM)
            .generatePublic(X509EncodedKeySpec(senderPublicKey))
        val signatureBytes = decodeCanonicalBase64(json.getString("signature"))
        require(signatureBytes.size in 64..80) { "Invalid offline payment signature length" }
        val unsigned = JSONObject(json.toString()).apply { remove("signature") }
        val valid = Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initVerify(publicKey)
            update(canonical(unsigned))
            verify(signatureBytes)
        }
        require(valid) { "Offline payment signature is invalid" }
        return json
    }

    private fun decodeCanonicalBase64(value: String): ByteArray {
        val decoded = Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val canonical = Base64.encodeToString(decoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(canonical == value) { "Non-canonical offline wallet encoding" }
        return decoded
    }

    private fun readIds(): MutableSet<String> =
        preferences.getStringSet(KEY_RECEIVED_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()

    private fun readHistory(): JSONArray =
        runCatching { JSONArray(preferences.getString(KEY_HISTORY, "[]")) }.getOrDefault(JSONArray())

    private fun addressFor(publicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKey).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun canonical(json: JSONObject): ByteArray {
        val fields = listOf("version", "id", "asset", "amountMinor", "sender", "senderPublicKey", "recipient", "createdAt")
        return fields.joinToString("\n") { key -> "$key=${json.get(key)}" }.toByteArray(Charsets.UTF_8)
    }

    private fun encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    companion object {
        // MainActivity and MeshForegroundService hold separate store instances over the same
        // SharedPreferences file; one process-wide lock prevents lost updates between them.
        private val BUDGET_LOCK = Any()
        const val ASSET_CODE = "MESH-LOCAL-UNIT"
        private const val PREFERENCES = "meshnet-offline-wallet-v1"
        private const val KEY_RECEIVED_IDS = "received_payment_ids"
        private const val KEY_HISTORY = "received_payment_history"
        private const val KEY_OUTGOING = "outgoing_payment_history"
        private const val KEY_BUDGET_ENABLED = "daily_budget_enabled"
        private const val KEY_DAILY_CAP = "daily_budget_cap_minor"
        private const val KEY_ALERT_PERCENT = "daily_budget_alert_percent"
        private const val KEY_SPEND_DAY = "daily_budget_spend_day"
        private const val KEY_SPENT_TODAY = "daily_budget_spent_minor"
        private const val KEY_IDENTITY_FINGERPRINT = "signing_identity_fingerprint"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALGORITHM = "EC"
        private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        private const val VERSION = 1
        private const val MAX_AMOUNT_MINOR = 9_000_000_000_000L
        private const val MAX_PAYLOAD_BYTES = 16 * 1024
        private const val MAX_RECEIVED_PAYMENTS = 4096
        private const val MAX_HISTORY_ENTRIES = 1000
        private const val MAX_OUTGOING_ENTRIES = 4096
    }
}
