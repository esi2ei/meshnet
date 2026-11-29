package com.meshnet.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical signed-prekey wire format shared with the control-plane verifier.
 * The raw key bytes are supplied by the selected E2EE provider (for example,
 * vodozemac); this class never generates or stores ratchet private keys itself.
 */
internal object MeshPreKeyProtocol {
    const val SIGNATURE_DOMAIN = "meshnet.signed-prekey.v1"
    const val ONE_TIME_SIGNATURE_DOMAIN = "meshnet.one-time-prekey.v1"
    private const val MAX_ONE_TIME_PREKEYS = 100
    private const val PUBLIC_KEY_BYTES = 32

    fun signingPayload(
        deviceId: String,
        keyId: Int,
        curve25519IdentityKey: ByteArray,
        ed25519Fingerprint: ByteArray
    ): ByteArray {
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}")))
        require(keyId in 1..Int.MAX_VALUE)
        require(curve25519IdentityKey.size == PUBLIC_KEY_BYTES)
        require(ed25519Fingerprint.size == PUBLIC_KEY_BYTES)
        return "meshnet-prekey-v1\n$deviceId\n$keyId\n".toByteArray(Charsets.US_ASCII) +
            curve25519IdentityKey + byteArrayOf('\n'.code.toByte()) + ed25519Fingerprint
    }

    fun signedPreKey(
        identity: MeshDeviceIdentity,
        keyId: Int,
        curve25519IdentityKey: ByteArray,
        ed25519Fingerprint: ByteArray
    ): JSONObject {
        val payload = signingPayload(identity.nodeId, keyId, curve25519IdentityKey, ed25519Fingerprint)
        return JSONObject()
            .put("keyId", keyId)
            .put("publicKey", encode(curve25519IdentityKey))
            .put("ed25519PublicKey", encode(ed25519Fingerprint))
            .put("signature", identity.signDetached(SIGNATURE_DOMAIN, payload))
    }

    fun oneTimePreKeyPayload(deviceId: String, keyId: Int, publicKey: ByteArray): ByteArray {
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{16,64}")))
        require(keyId in 1..Int.MAX_VALUE)
        require(publicKey.size == PUBLIC_KEY_BYTES)
        return "meshnet-otk-v1\n$deviceId\n$keyId\n".toByteArray(Charsets.US_ASCII) + publicKey
    }

    /** Every OTK is independently signed by the enrolled P-256 device identity. */
    fun oneTimePreKeys(identity: MeshDeviceIdentity, keys: List<Pair<Int, ByteArray>>): JSONArray {
        require(keys.size <= MAX_ONE_TIME_PREKEYS)
        require(keys.map { it.first }.toSet().size == keys.size) { "One-time prekey IDs must be unique" }
        val result = JSONArray()
        keys.forEach { (id, publicKey) ->
            val payload = oneTimePreKeyPayload(identity.nodeId, id, publicKey)
            result.put(JSONObject().put("keyId", id).put("publicKey", encode(publicKey))
                .put("signature", identity.signDetached(ONE_TIME_SIGNATURE_DOMAIN, payload)))
        }
        return result
    }

    private fun encode(value: ByteArray): String =
        Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
