package com.meshnet.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

class MeshOfflineWalletStoreTest {
    private lateinit var context: Context
    private lateinit var sender: MeshOfflineWalletStore
    private lateinit var senderId: String
    private lateinit var recipient: MeshOfflineWalletStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        senderId = "sender-$suffix"
        sender = MeshOfflineWalletStore(context, senderId)
        recipient = MeshOfflineWalletStore(context, "recipient-$suffix")
    }

    @After
    fun tearDown() {
        sender.clear()
        recipient.clear()
    }

    @Test
    fun signedOfflineTransferIsAcceptedByIntendedWallet() {
        val voucher = sender.createPayment(recipient.address(), 1250L)
        val receipt = recipient.acceptPayment(voucher)

        assertEquals(1250L, receipt.amountMinor)
        assertEquals(sender.address(), receipt.sender)
        assertEquals(recipient.address(), receipt.recipient)
        assertEquals(MeshOfflineWalletStore.ASSET_CODE, receipt.asset)
        assertEquals(1, recipient.history().size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateOfflineTransferIsRejected() {
        val voucher = sender.createPayment(recipient.address(), 10L)
        recipient.acceptPayment(voucher)
        recipient.acceptPayment(voucher)
    }

    @Test(expected = IllegalArgumentException::class)
    fun transferTamperingIsRejected() {
        val voucher = sender.createPayment(recipient.address(), 10L)
        val tampered = org.json.JSONObject(voucher).put("amountMinor", 999L).toString()
        recipient.acceptPayment(tampered)
    }

    @Test
    fun walletAddressIsStableAcrossStoreInstances() {
        val address = sender.address()
        assertTrue(address.matches(Regex("[0-9a-f]{64}")))
        assertEquals(address, MeshOfflineWalletStore(context, senderId).address())
    }

    @Test
    fun recipientAcknowledgementIsSignedAndPersistedBySender() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        sender.recordOutgoing(voucher)
        val receipt = recipient.acceptPayment(voucher)
        val acknowledgement = recipient.createAcknowledgement(receipt)

        val confirmed = sender.acceptAcknowledgement(acknowledgement)
        assertEquals(875L, confirmed.amountMinor)
        assertEquals(recipient.address(), confirmed.recipient)
        assertEquals("RECEIVED", confirmed.status)
        assertEquals("RECEIVED", sender.outgoingHistory().single().status)
        assertTrue(sender.pendingOutgoingVouchers().isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun acknowledgementTamperingIsRejected() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        sender.recordOutgoing(voucher)
        val receipt = recipient.acceptPayment(voucher)
        val acknowledgement = recipient.createAcknowledgement(receipt)
        val tampered = org.json.JSONObject(acknowledgement)
            .put("amountMinor", 1L)
            .toString()
        sender.acceptAcknowledgement(tampered)
    }

    @Test(expected = IllegalArgumentException::class)
    fun acknowledgementWithoutMatchingOutgoingVoucherIsRejected() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        val receipt = recipient.acceptPayment(voucher)
        sender.acceptAcknowledgement(recipient.createAcknowledgement(receipt))
    }

    @Test
    fun lostSigningKeyDoesNotRegenerateWalletIdentityWhileVoucherJournalExists() {
        val originalAddress = sender.address()
        val voucher = sender.createPayment(recipient.address(), 775L)
        sender.recordOutgoing(voucher)
        val preferences = context.getSharedPreferences(
            "meshnet-offline-wallet-v1-$senderId", Context.MODE_PRIVATE
        )
        val originalJournal = preferences.getString("outgoing_payment_history", null)
        val keyAlias = "meshnet-offline-wallet-signing-$senderId"
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry(keyAlias)

        val failure = runCatching { sender.address() }.exceptionOrNull()

        assertTrue(
            "The wallet must fail closed rather than create a new signing identity over old vouchers",
            failure is IllegalStateException
        )
        assertEquals(originalJournal, preferences.getString("outgoing_payment_history", null))
        assertFalse(
            "No replacement signing key may be generated while the voucher journal remains",
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .containsAlias(keyAlias)
        )
        assertTrue(originalAddress.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun lostSigningKeyDoesNotRegenerateWalletIdentityAfterAddressOnlyUse() {
        val originalAddress = sender.address()
        val preferences = context.getSharedPreferences(
            "meshnet-offline-wallet-v1-$senderId", Context.MODE_PRIVATE
        )
        val originalFingerprint = preferences.getString("signing_identity_fingerprint", null)
        assertTrue("Wallet creation must persist a signing-key fingerprint", !originalFingerprint.isNullOrBlank())

        val keyAlias = "meshnet-offline-wallet-signing-$senderId"
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .deleteEntry(keyAlias)

        val failure = runCatching { sender.address() }.exceptionOrNull()

        assertTrue(
            "A lost key must not change an address that was already issued",
            failure is IllegalStateException
        )
        assertEquals(originalFingerprint, preferences.getString("signing_identity_fingerprint", null))
        assertFalse(
            "A replacement key must not be generated over an existing wallet identity marker",
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .containsAlias(keyAlias)
        )
        assertTrue(originalAddress.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun outgoingTransferJournalSurvivesStoreRecreation() {
        val voucher = sender.createPayment(recipient.address(), 450L)
        sender.recordOutgoing(voucher)
        val reopened = MeshOfflineWalletStore(context, senderId)

        assertEquals("QUEUED", reopened.outgoingHistory().single().status)
        assertEquals(450L, reopened.outgoingHistory().single().amountMinor)
        assertEquals(voucher, reopened.pendingOutgoingVouchers().single().payload)
    }

    @Test
    fun pendingOutgoingVoucherCanBeRetriedUntilRecipientAcknowledges() {
        val voucher = sender.createPayment(recipient.address(), 120L)
        sender.recordOutgoing(voucher)
        val pending = sender.pendingOutgoingVouchers().single()
        assertEquals(org.json.JSONObject(voucher).getString("id"), pending.id)
        assertEquals(voucher, pending.payload)

        val receipt = recipient.acceptPayment(voucher)
        sender.acceptAcknowledgement(recipient.createAcknowledgement(receipt))
        assertTrue(sender.pendingOutgoingVouchers().isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun outgoingJournalRejectsVoucherWhoseSignatureWasTampered() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        val tampered = org.json.JSONObject(voucher).put("amountMinor", 1L).toString()
        sender.recordOutgoing(tampered)
    }

    @Test(expected = IllegalArgumentException::class)
    fun outgoingJournalRejectsVoucherSignedByAnotherWallet() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        val other = MeshOfflineWalletStore(context, "other-${UUID.randomUUID().toString().take(8)}")
        try {
            other.recordOutgoing(voucher)
        } finally {
            other.clear()
        }
    }

    @Test
    fun outgoingJournalRejectsPersistedMetadataThatDiffersFromSignedVoucher() {
        val voucher = sender.createPayment(recipient.address(), 875L)
        sender.recordOutgoing(voucher)

        // Simulate local preference corruption/tampering without changing the original
        // sender-signed voucher bytes. The next journal append must fail closed.
        val preferences = context.getSharedPreferences(
            "meshnet-offline-wallet-v1-$senderId", Context.MODE_PRIVATE
        )
        val rows = org.json.JSONArray(preferences.getString("outgoing_payment_history", "[]"))
        rows.getJSONObject(0).put("recipient", "f".repeat(64))
        assertTrue(preferences.edit().putString("outgoing_payment_history", rows.toString()).commit())

        val nextVoucher = sender.createPayment(recipient.address(), 25L)
        try {
            sender.recordOutgoing(nextVoucher)
            throw AssertionError("Expected corrupted signed-voucher metadata to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("metadata"))
        }
    }


}
