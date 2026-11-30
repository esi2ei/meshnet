package com.meshnet.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MeshWalletAuthorizationStoreTest {
    private lateinit var context: Context
    private lateinit var store: MeshWalletAuthorizationStore

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = MeshWalletAuthorizationStore(context)
        store.clear()
    }

    @After fun tearDown() {
        store.clear()
    }

    @Test fun encryptedAuthorizationSurvivesStoreRecreation() {
        val token = "test-auth-token-do-not-store-in-plaintext"
        val address = "11111111111111111111111111111111"

        store.save(token, address)

        val reloaded = MeshWalletAuthorizationStore(context).load()
        assertNotNull(reloaded)
        assertEquals(token, reloaded!!.authToken)
        assertEquals(address, reloaded.address)
    }

    @Test fun persistedPreferencesDoNotContainRawAuthorizationToken() {
        val token = "test-auth-token-never-write-plaintext"
        val address = "11111111111111111111111111111111"
        store.save(token, address)

        val preferences = context.getSharedPreferences("meshnet-wallet-auth", Context.MODE_PRIVATE)
        val storedValues = preferences.all.values.map { it.toString() }
        assertFalse(storedValues.any { it.contains(token) })
        assertFalse(storedValues.any { it.contains(address) })
    }

    @Test fun saveDoesNotReplaceAuthorizationAfterKeystoreKeyLoss() {
        val originalToken = "original-auth-token-do-not-overwrite"
        val originalAddress = "11111111111111111111111111111111"
        store.save(originalToken, originalAddress)
        val preferences = context.getSharedPreferences("meshnet-wallet-auth", Context.MODE_PRIVATE)
        val originalCiphertext = preferences.getString("ciphertext", null)
        val originalIv = preferences.getString("iv", null)
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .deleteEntry("meshnet-wallet-auth-v1")

        val failure = runCatching {
            store.save("replacement-auth-token", "22222222222222222222222222222222")
        }.exceptionOrNull()

        assertTrue("Saving must fail closed when encrypted authorization outlives its key", failure is IllegalStateException)
        assertEquals(originalCiphertext, preferences.getString("ciphertext", null))
        assertEquals(originalIv, preferences.getString("iv", null))
        assertFalse(
            "A replacement key must not be generated over unrecoverable wallet authorization",
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .containsAlias("meshnet-wallet-auth-v1")
        )
    }

    @Test fun clearRemovesAuthorization() {
        store.save("test-auth-token", "11111111111111111111111111111111")
        store.clear()
        assertNull(store.load())
    }
}
