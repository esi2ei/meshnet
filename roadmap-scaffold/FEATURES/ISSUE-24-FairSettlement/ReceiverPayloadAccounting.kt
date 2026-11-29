package com.meshnet.app.roadmap


data class PayloadUsage(
    val transferId: String,
    val bytesAccepted: Long,
    val bytesDelivered: Long,
    val signedByReceiver: Boolean
)

data class SignedPayloadUsage(
    val transferId: String,
    val receiverId: String,
    val bytesAccepted: Long,
    val bytesDelivered: Long,
    val sessionId: String,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        "meshnet.receiver-usage.v1", transferId, receiverId,
        bytesAccepted.toString(), bytesDelivered.toString(), sessionId
    ).joinToString("|").toByteArray(Charsets.UTF_8)
}

fun interface ReceiverUsageVerifier {
    fun verify(receiverId: String, sessionId: String, canonicalPayload: ByteArray, signature: ByteArray): Boolean
}

object ReceiverPayloadAccounting {
    /** Boolean flags cannot authorize payable bytes. */
    @Deprecated("Use payableVerified with receiver signature and trusted relay-session verifier")
    fun payable(usage: PayloadUsage): Long? = null

    fun payableVerified(usage: SignedPayloadUsage, verifier: ReceiverUsageVerifier): Long? {
        if (!RoadmapPrimitives.isIdentifier(usage.transferId, 96) ||
            !RoadmapPrimitives.isIdentifier(usage.receiverId, 64) ||
            !RoadmapPrimitives.isIdentifier(usage.sessionId, 96) ||
            usage.bytesAccepted < 0L || usage.bytesDelivered < 0L ||
            usage.bytesDelivered > usage.bytesAccepted || usage.signature.size !in 8..128) return null
        val canonical = usage.canonicalPayload()
        return usage.bytesDelivered.takeIf {
            runCatching { verifier.verify(usage.receiverId, usage.sessionId, canonical, usage.signature) }.getOrDefault(false)
        }
    }
}
