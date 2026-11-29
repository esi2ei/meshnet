package com.meshnet.app.roadmap


class EncryptedReceiptDatabase(private val keys: KeystoreBackedDatabaseKey, private val cipherFactory: (javax.crypto.SecretKey) -> AuthenticatedBlobCipher?, private val blobs: AtomicBlobPersistence) {
    fun write(receiptId: String, canonicalReceipt: ByteArray): Boolean {
        if (!RoadmapPrimitives.isIdentifier(receiptId, 96) || canonicalReceipt.isEmpty()) return false
        val key = keys.requireKey("meshnet-receipt-db") ?: return false
        val cipher = cipherFactory(key) ?: return false
        return cipher.encrypt(canonicalReceipt, receiptId.toByteArray())?.let { blobs.writeAtomically(receiptId, it) } ?: false
    }
    fun read(receiptId: String): ByteArray? {
        if (!RoadmapPrimitives.isIdentifier(receiptId, 96)) return null
        val key = keys.requireKey("meshnet-receipt-db") ?: return null
        val cipher = cipherFactory(key) ?: return null
        return blobs.read(receiptId)?.let { cipher.decrypt(it, receiptId.toByteArray()) }
    }
}
