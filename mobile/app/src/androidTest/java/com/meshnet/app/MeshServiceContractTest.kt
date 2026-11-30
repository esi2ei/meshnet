package com.meshnet.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest

class MeshServiceContractTest {
    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(256)
    }.generateKeyPair()

    private fun address(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun unsignedContract(provider: KeyPair, consumer: KeyPair) =
        MeshServiceContract.create(
            id = "contract-id-000001",
            service = "DATA_RELAY",
            provider = address(provider.public.encoded),
            consumer = address(consumer.public.encoded),
            unitPriceMinorPerMiB = 250,
            maxBillableBytes = 8L * 1024 * 1024,
            maxCostMinor = 2000,
            validFrom = 1_800_000_000_000,
            validUntil = 1_800_003_600_000,
            cancellation = "MUTUAL_ONLY",
            relayShares = listOf(MeshServiceContract.RelayShare("relay_1", 2500)),
            providerPublicKey = provider.public.encoded,
            consumerPublicKey = consumer.public.encoded
        )

    @Test
    fun requiresBothPartiesToSignAndRoundTripsEnvelope() {
        val provider = keyPair()
        val consumer = keyPair()
        val providerSigned = unsignedContract(provider, consumer).signAsProvider(provider.private)
        assertFalse(providerSigned.verify())
        val fullySigned = providerSigned.signAsConsumer(consumer.private)
        assertTrue(fullySigned.verify())
        assertTrue(MeshServiceContract.decode(fullySigned.encode()).verify())
    }

    @Test
    fun rejectsTermsChangedAfterSigning() {
        val provider = keyPair()
        val consumer = keyPair()
        val signed = unsignedContract(provider, consumer)
            .signAsProvider(provider.private)
            .signAsConsumer(consumer.private)
        assertFalse(signed.copy(maxCostMinor = signed.maxCostMinor - 1).verify())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRelaySharesAboveOneHundredPercent() {
        val provider = keyPair()
        val consumer = keyPair()
        MeshServiceContract.create(
            "contract-id-000001", "DATA_RELAY",
            address(provider.public.encoded), address(consumer.public.encoded),
            1, 1024, 1, 1, 2, "MUTUAL_ONLY",
            listOf(
                MeshServiceContract.RelayShare("relay_a", 6000),
                MeshServiceContract.RelayShare("relay_b", 5000)
            ),
            provider.public.encoded, consumer.public.encoded
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateRelayEntries() {
        val provider = keyPair()
        val consumer = keyPair()
        MeshServiceContract.create(
            "contract-id-000001", "DATA_RELAY",
            address(provider.public.encoded), address(consumer.public.encoded),
            1, 1024, 1, 1, 2, "MUTUAL_ONLY",
            listOf(
                MeshServiceContract.RelayShare("relay_a", 1000),
                MeshServiceContract.RelayShare("relay_a", 1000)
            ),
            provider.public.encoded, consumer.public.encoded
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedContractEnvelope() {
        MeshServiceContract.decode(" ".repeat(16 * 1024 + 1))
    }
    @Test
    fun proratesPayloadPriceAndRoundsPartialMebibytesUpWithinCap() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = unsignedContract(provider, consumer)
        assertEquals(0L, contract.maximumChargeFor(0))
        assertEquals(1L, contract.maximumChargeFor(1))
        assertEquals(250L, contract.maximumChargeFor(1024L * 1024L))
        assertEquals(251L, contract.maximumChargeFor(1024L * 1024L + 1))
        assertEquals(2000L, contract.maximumChargeFor(contract.maxBillableBytes))
    }

    @Test
    fun evaluatesContractValidityUsingCallerSuppliedClock() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = unsignedContract(provider, consumer)
        assertFalse(contract.isActiveAt(contract.validFrom - 1))
        assertTrue(contract.isActiveAt(contract.validFrom))
        assertTrue(contract.isActiveAt(contract.validUntil - 1))
        assertFalse(contract.isActiveAt(contract.validUntil))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPayloadVolumeAboveContractLimit() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = unsignedContract(provider, consumer)
        contract.maximumChargeFor(contract.maxBillableBytes + 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesSignatureFromPrivateKeyThatDoesNotMatchPartyIdentity() {
        val provider = keyPair()
        val consumer = keyPair()
        val impostor = keyPair()
        unsignedContract(provider, consumer).signAsProvider(impostor.private)
    }

    private fun digest(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun signedContract(provider: KeyPair, consumer: KeyPair): MeshServiceContract =
        unsignedContract(provider, consumer)
            .signAsProvider(provider.private)
            .signAsConsumer(consumer.private)

    @Test
    fun validatesMutuallySignedMonotonicReceiptChain() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = signedContract(provider, consumer)
        val firstUnsigned = MeshTransferReceipt.create(
            contract, 1, 1024, 1024, contract.maximumChargeFor(1024),
            digest("first payload"), MeshTransferReceipt.GENESIS_RECEIPT_HASH, contract.validFrom
        )
        val first = firstUnsigned.signAsProvider(contract, provider.private)
            .signAsConsumer(contract, consumer.private)
        assertTrue(first.verifyNext(contract, null))
        assertTrue(MeshTransferReceipt.decode(first.encode()).verifyNext(contract, null))

        val secondUnsigned = MeshTransferReceipt.create(
            contract, 2, 2048, 3072, contract.maximumChargeFor(3072),
            digest("second payload"), digest(first.encode()), contract.validFrom + 1
        )
        val second = secondUnsigned.signAsProvider(contract, provider.private)
            .signAsConsumer(contract, consumer.private)
        assertTrue(second.verifyNext(contract, first))
        assertEquals(
            second.cumulativeChargeMinor - first.cumulativeChargeMinor,
            second.incrementalChargeMinor(first)
        )
    }

    @Test
    fun rejectsReceiptWithAlteredByteCountOrBrokenChain() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = signedContract(provider, consumer)
        val unsigned = MeshTransferReceipt.create(
            contract, 1, 1024, 1024, contract.maximumChargeFor(1024),
            digest("payload"), MeshTransferReceipt.GENESIS_RECEIPT_HASH, contract.validFrom
        )
        val receipt = unsigned.signAsProvider(contract, provider.private)
            .signAsConsumer(contract, consumer.private)
        assertFalse(receipt.copy(payloadBytes = 2048, cumulativePayloadBytes = 2048).verifyNext(contract, null))
        assertFalse(receipt.copy(previousReceiptHash = "1".repeat(64)).verifyNext(contract, null))
    }

    @Test
    fun rejectsSkippedReceiptSequence() {
        val provider = keyPair()
        val consumer = keyPair()
        val contract = signedContract(provider, consumer)
        val receipt = MeshTransferReceipt.create(
            contract, 2, 1024, 1024, contract.maximumChargeFor(1024),
            digest("payload"), MeshTransferReceipt.GENESIS_RECEIPT_HASH, contract.validFrom
        ).signAsProvider(contract, provider.private).signAsConsumer(contract, consumer.private)
        assertFalse(receipt.verifyNext(contract, null))
    }


    @Test
    fun privateGroupMessageNotificationDoesNotExposeContentOrSender() {
        val senderId = "device-secret-id"
        val plaintext = "confidential group conversation"
        val event = "$senderId: $plaintext"

        val notificationText = MeshServiceNotificationText.forEvent(
            event,
            containsPrivateContent = true,
            privateGroupMessage = true
        )

        assertEquals(MeshServiceNotificationText.PRIVATE_GROUP_MESSAGE, notificationText)
        assertFalse(notificationText.contains(senderId))
        assertFalse(notificationText.contains(plaintext))
    }

    @Test
    fun privateGroupFileNotificationDoesNotExposeFilenameOrRecipient() {
        val recipientId = "device-recipient-secret"
        val filename = "confidential-merger-acquisition.pdf"
        val event = "Received owner-signed private-file grant for $filename from $recipientId"

        val notificationText = MeshServiceNotificationText.forEvent(
            event,
            containsPrivateContent = true
        )

        assertEquals(MeshServiceNotificationText.PRIVATE_GROUP_ACTIVITY, notificationText)
        assertFalse(notificationText.contains(recipientId))
        assertFalse(notificationText.contains(filename))
    }

    @Test
    fun privateCatalogueRevocationUsesGenericNotificationText() {
        val contentId = "a".repeat(64)
        val notificationText = MeshServiceNotificationText.forEvent(
            "Private offline content publication revoked by its provider",
            containsPrivateContent = true
        )

        assertEquals(MeshServiceNotificationText.PRIVATE_GROUP_ACTIVITY, notificationText)
        assertFalse(notificationText.contains(contentId))
    }

    @Test
    fun ordinaryServiceEventsRemainReadableInNotifications() {
        val event = "Offline IPv4 mesh active"

        assertEquals(event, MeshServiceNotificationText.forEvent(event))
    }

    @Test
    fun republishingAnExistingPrivateFileUsesGenericNotificationText() {
        val event = "Published offline content to the mesh: confidential-note.pdf (4096 bytes)"

        val notificationText = MeshServiceNotificationText.forEvent(
            event,
            containsPrivateContent = true
        )

        assertEquals(MeshServiceNotificationText.PRIVATE_GROUP_ACTIVITY, notificationText)
        assertFalse(notificationText.contains("confidential-note.pdf"))
    }

}
