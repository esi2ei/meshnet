package com.meshnet.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec

/**
 * Stable per-install P-256 signing identity. The Android Keystore keeps the private key
 * non-exportable; the public key is carried in each frame and its fingerprint is the node ID.
 * This authenticates a device identity inside a shared-key group; it is not a ratchet or FS.
 */
internal class MeshDeviceIdentity private constructor(
    private val privateKey: PrivateKey,
    publicKeyBytes: ByteArray
) {
    val publicKey: String = Base64.encodeToString(
        publicKeyBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )
    val nodeId: String = nodeIdFor(publicKeyBytes)

    fun prepare(frame: MeshFrame, plaintext: String): MeshFrame =
        frame.copy(deviceKey = publicKey, payloadHash = sha256(plaintext.toByteArray(Charsets.UTF_8)), signature = null)

    fun sign(frame: MeshFrame): MeshFrame {
        require(frame.origin == nodeId && frame.deviceKey == publicKey && frame.payloadHash?.matches(Regex("[a-f0-9]{64}")) == true) {
            "Frame identity does not match this device"
        }
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(signingBytes(frame))
        val encoded = encode(signer.sign())
        return frame.copy(signature = encoded)
    }

    /** Signs a domain-separated, canonical application record without exporting the private key. */
    fun signDetached(domain: String, payload: ByteArray): String {
        require(domain.matches(Regex("[a-z0-9.-]{1,80}"))) { "Invalid signature domain" }
        require(payload.size in 1..MAX_DETACHED_PAYLOAD_BYTES) { "Invalid signed payload size" }
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(detachedSigningBytes(domain, payload))
        return encode(signer.sign())
    }

    /** Internal typed adapter for roadmap protocols; the Keystore private key remains non-exportable. */
    internal fun signDetachedBytes(domain: String, payload: ByteArray): ByteArray =
        decodeCanonicalBase64(signDetached(domain, payload))
            ?: throw IllegalStateException("Could not encode detached identity signature")

    companion object {
        private const val KEY_ALIAS = "meshnet-device-identity-p256-v1"
        private const val IDENTITY_STATE_PREFERENCES = "meshnet-device-identity-state"
        private const val IDENTITY_INITIALIZED_KEY = "identity_initialized"
        private const val IDENTITY_NODE_ID_KEY = "node_id"
        private const val MAX_DETACHED_PAYLOAD_BYTES = 128 * 1024

        /**
         * Reuses the installation's existing identity. A missing alias is only treated as
         * first-run when there is no durable evidence that this installation has used an
         * identity before. This prevents a lost Keystore key from silently forking the node ID.
         */
        fun loadOrCreate(context: Context): MeshDeviceIdentity {
            val appContext = context.applicationContext
            val state = appContext.getSharedPreferences(
                IDENTITY_STATE_PREFERENCES, Context.MODE_PRIVATE
            )
            val initialized = state.getBoolean(IDENTITY_INITIALIZED_KEY, false)
            val recordedNodeId = state.getString(IDENTITY_NODE_ID_KEY, null)
            if (initialized && recordedNodeId.isNullOrBlank()) {
                throw IllegalStateException(
                    "Saved MeshNet device identity metadata is incomplete; refusing to replace the identity"
                )
            }
            if (!initialized && recordedNodeId != null) {
                throw IllegalStateException(
                    "Saved MeshNet device identity metadata is inconsistent; refusing to replace the identity"
                )
            }

            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val aliasExists = store.containsAlias(KEY_ALIAS)
            val existing = store.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            if (existing != null) {
                val identity = MeshDeviceIdentity(
                    existing.privateKey, existing.certificate.publicKey.encoded
                )
                if (recordedNodeId != null && recordedNodeId != identity.nodeId) {
                    throw IllegalStateException(
                        "The saved MeshNet identity key no longer matches its recorded device fingerprint"
                    )
                }
                persistIdentityState(state, identity.nodeId)
                return identity
            }

            if (initialized || recordedNodeId != null || aliasExists || hasPersistedIdentityRecords(appContext)) {
                throw IllegalStateException(
                    "The saved MeshNet device identity key is missing or unusable. " +
                        "MeshNet stopped to avoid creating a different device identity; " +
                        "preserve local data and use an explicit recovery or re-enrollment process."
                )
            }

            val generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setKeySize(256)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            val pair = generator.generateKeyPair()
            val identity = MeshDeviceIdentity(pair.private, pair.public.encoded)
            persistIdentityState(state, identity.nodeId)
            return identity
        }

        private fun persistIdentityState(
            preferences: android.content.SharedPreferences,
            nodeId: String
        ) {
            val recordedNodeId = preferences.getString(IDENTITY_NODE_ID_KEY, null)
            if (recordedNodeId != null && recordedNodeId != nodeId) {
                throw IllegalStateException(
                    "The saved MeshNet device identity key does not match its recorded fingerprint"
                )
            }
            check(
                preferences.edit()
                    .putBoolean(IDENTITY_INITIALIZED_KEY, true)
                    .putString(IDENTITY_NODE_ID_KEY, nodeId)
                    .commit()
            ) { "Unable to persist MeshNet device identity metadata" }
        }

        /**
         * These stores are created only after the device identity has been loaded by the
         * mesh startup path. Their presence therefore identifies legacy installations that
         * predate the explicit identity marker but already have signed identity-bound data.
         */
        private fun hasPersistedIdentityRecords(context: Context): Boolean {
            if (listOf(
                    "meshnet-group-membership.db",
                    "meshnet-group-delivery.db"
                ).any { databaseName -> context.getDatabasePath(databaseName).exists() }) {
                return true
            }

            // MeshQueueStore may create its empty schema before identity loading. A
            // read-only inspection distinguishes that first-launch case from real records
            // while a no-op corruption handler prevents this check from deleting evidence.
            val outboxFile = context.getDatabasePath("meshnet-outbox.db")
            if (!outboxFile.exists() || outboxFile.length() == 0L) return false
            val database = try {
                android.database.sqlite.SQLiteDatabase.openDatabase(
                    outboxFile.absolutePath,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
                    android.database.DatabaseErrorHandler { /* Preserve corrupt evidence for recovery. */ }
                )
            } catch (_: Exception) {
                // An unreadable existing database is evidence, not permission to fork identity.
                return true
            }
            return try {
                val identityBoundTables = listOf(
                    "outbox",
                    "received_ids",
                    "directed_targets",
                    "outbox_quarantine",
                    "received_ids_quarantine",
                    "delivery_snapshots",
                    "delivery_recipients",
                    "delivery_receipt_events",
                    "v7_group_outbox",
                    "v7_group_recipients",
                    "v7_group_receipt_events",
                    "global_bridge_outbox",
                    "global_bridge_seen",
                    "roadmap_blobs"
                )
                identityBoundTables.any { table ->
                    val exists = database.rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
                        arrayOf(table)
                    ).use { it.moveToFirst() }
                    exists && database.rawQuery(
                        "SELECT 1 FROM $table LIMIT 1", null
                    ).use { it.moveToFirst() }
                }
            } catch (_: Exception) {
                true
            } finally {
                database.close()
            }
        }

        fun generateEphemeral(): MeshDeviceIdentity {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            val pair: KeyPair = generator.generateKeyPair()
            return MeshDeviceIdentity(pair.private, pair.public.encoded)
        }

        fun verify(frame: MeshFrame, plaintext: String): Boolean {
            return runCatching {
                val encodedKey = frame.deviceKey ?: return@runCatching false
                val encodedSignature = frame.signature ?: return@runCatching false
                val expectedHash = frame.payloadHash ?: return@runCatching false
                val publicBytes = decodeCanonicalBase64(encodedKey) ?: return@runCatching false
                val signatureBytes = decodeCanonicalBase64(encodedSignature) ?: return@runCatching false
                if (nodeIdFor(publicBytes) != frame.origin) return@runCatching false
                if (sha256(plaintext.toByteArray(Charsets.UTF_8)) != expectedHash) return@runCatching false
                val publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(X509EncodedKeySpec(publicBytes)) as? ECPublicKey
                    ?: return@runCatching false
                if (!isP256(publicKey)) return@runCatching false
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(publicKey)
                verifier.update(signingBytes(frame))
                verifier.verify(signatureBytes)
            }.getOrDefault(false)
        }

        /** Checks the node-ID/public-key binding without requiring a signed payload. */
        internal fun verifyPublicKeyBinding(publicKey: String, expectedNodeId: String): Boolean = runCatching {
            val publicBytes = decodeCanonicalBase64(publicKey) ?: return@runCatching false
            if (nodeIdFor(publicBytes) != expectedNodeId) return@runCatching false
            val decoded = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(publicBytes)) as? ECPublicKey
                ?: return@runCatching false
            isP256(decoded)
        }.getOrDefault(false)

        /** Verifies detached application records against the same P-256 device identity. */
        internal fun verifyDetachedBytes(
            publicKey: String,
            expectedNodeId: String,
            domain: String,
            payload: ByteArray,
            signature: ByteArray
        ): Boolean = runCatching { verifyDetached(publicKey, expectedNodeId, domain, payload, encode(signature)) }.getOrDefault(false)

        internal fun verifyDetached(
            publicKey: String,
            expectedNodeId: String,
            domain: String,
            payload: ByteArray,
            signature: String
        ): Boolean = runCatching {
            if (!domain.matches(Regex("[a-z0-9.-]{1,80}"))) return@runCatching false
            if (payload.size !in 1..MAX_DETACHED_PAYLOAD_BYTES) return@runCatching false
            val publicBytes = decodeCanonicalBase64(publicKey) ?: return@runCatching false
            val signatureBytes = decodeCanonicalBase64(signature) ?: return@runCatching false
            if (nodeIdFor(publicBytes) != expectedNodeId) return@runCatching false
            val decoded = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(publicBytes)) as? ECPublicKey
                ?: return@runCatching false
            if (!isP256(decoded)) return@runCatching false
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(decoded)
                update(detachedSigningBytes(domain, payload))
                verify(signatureBytes)
            }
        }.getOrDefault(false)

        private fun detachedSigningBytes(domain: String, payload: ByteArray): ByteArray =
            ("meshnet-detached-v1|$domain|".toByteArray(Charsets.UTF_8) + payload)

        private fun decodeCanonicalBase64(value: String): ByteArray? {
            val decoded = runCatching {
                Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrNull() ?: return null
            return decoded.takeIf { encode(it) == value }
        }

        private fun encode(bytes: ByteArray): String =
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        private fun isP256(publicKey: ECPublicKey): Boolean = runCatching {
            val expected = AlgorithmParameters.getInstance("EC").apply {
                init(ECGenParameterSpec("secp256r1"))
            }.getParameterSpec(ECParameterSpec::class.java)
            val actual = publicKey.params
            val actualField = actual.curve.field as? ECFieldFp ?: return@runCatching false
            val expectedField = expected.curve.field as? ECFieldFp ?: return@runCatching false
            actual.curve.field.fieldSize == 256 &&
                actualField.p == expectedField.p &&
                actual.curve.a == expected.curve.a &&
                actual.curve.b == expected.curve.b &&
                actual.generator.affineX == expected.generator.affineX &&
                actual.generator.affineY == expected.generator.affineY &&
                actual.order == expected.order &&
                actual.cofactor == expected.cofactor
        }.getOrDefault(false)

        private fun signingBytes(frame: MeshFrame): ByteArray =
            "meshnet-device-v1|${frame.kind}|${frame.id}|${frame.origin}|${frame.destination.orEmpty()}|${frame.createdAt}|${frame.ackFor.orEmpty()}|${frame.deviceKey.orEmpty()}|${frame.payloadHash.orEmpty()}"
                .toByteArray(Charsets.UTF_8)

        private fun nodeIdFor(publicKey: ByteArray): String =
            Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(publicKey).copyOfRange(0, 16),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
