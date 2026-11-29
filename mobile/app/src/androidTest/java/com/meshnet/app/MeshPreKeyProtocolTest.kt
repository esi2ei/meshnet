package com.meshnet.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

class MeshPreKeyProtocolTest {
    @Test
    fun payloadBindsBothOlmIdentityKeysAndMatchesControlPlaneWireFormat() {
        val curveKey = ByteArray(32) { it.toByte() }
        val edKey = ByteArray(32) { (it + 1).toByte() }
        val payload = MeshPreKeyProtocol.signingPayload("0123456789abcdefghij", 7, curveKey, edKey)
        val prefix = "meshnet-prekey-v1\n0123456789abcdefghij\n7\n".toByteArray(Charsets.US_ASCII)
        assertArrayEquals(prefix + curveKey + byteArrayOf('\n'.code.toByte()) + edKey, payload)
        assertEquals("meshnet.signed-prekey.v1", MeshPreKeyProtocol.SIGNATURE_DOMAIN)
        // Changing either public key changes the exact bytes authenticated by the device key.
        assertThrows(AssertionError::class.java) {
            assertArrayEquals(payload, MeshPreKeyProtocol.signingPayload("0123456789abcdefghij", 7, curveKey, ByteArray(32)))
        }
    }

    @Test
    fun signingPayloadRejectsWrongKeyLengthsAndMalformedDeviceId() {
        val key = ByteArray(32)
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.signingPayload("bad-id", 1, key, key)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.signingPayload("0123456789abcdefghij", 1, ByteArray(31), key)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.signingPayload("0123456789abcdefghij", 1, key, ByteArray(31))
        }
    }

    @Test
    fun oneTimePrekeysAreDeviceSignedBoundedAndHaveUniqueIds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val identity = MeshDeviceIdentity.loadOrCreate(context)
        val first = ByteArray(32) { (it + 1).toByte() }
        val second = ByteArray(32) { (it + 2).toByte() }
        val encoded = MeshPreKeyProtocol.oneTimePreKeys(identity, listOf(1 to first, 2 to second))
        assertEquals(2, encoded.length())
        for (index in 0 until encoded.length()) {
            val item = encoded.getJSONObject(index)
            val payload = MeshPreKeyProtocol.oneTimePreKeyPayload(
                identity.nodeId, item.getInt("keyId"),
                android.util.Base64.decode(item.getString("publicKey"), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
            )
            assertEquals(true, MeshDeviceIdentity.verifyDetached(
                identity.publicKey, identity.nodeId, MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN,
                payload, item.getString("signature")
            ))
        }
        assertEquals("meshnet.one-time-prekey.v1", MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN)
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.oneTimePreKeys(identity, listOf(1 to first, 1 to second))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.oneTimePreKeys(identity, listOf(1 to ByteArray(31)))
        }
    }

    @Test
    fun oneTimePrekeyPayloadBindsDeviceKeyIdAndPublicKey() {
        val key = ByteArray(32) { it.toByte() }
        val payload = MeshPreKeyProtocol.oneTimePreKeyPayload("0123456789abcdefghij", 9, key)
        val prefix = "meshnet-otk-v1\n0123456789abcdefghij\n9\n".toByteArray(Charsets.US_ASCII)
        assertArrayEquals(prefix + key, payload)
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.oneTimePreKeyPayload("wrong", 9, key)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPreKeyProtocol.oneTimePreKeyPayload("0123456789abcdefghij", 9, ByteArray(31))
        }
    }
}
