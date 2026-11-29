package com.meshnet.app.roadmap

import java.security.SecureRandom

fun interface V7FrameSigner { fun sign(domain: String, canonicalPayload: ByteArray): ByteArray }
interface V7GroupPayloadCipher {
    fun encrypt(nonce: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray?
    fun decrypt(nonce: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray?
}

/** Builds a signed v7 frame without the AES-GCM AAD/ciphertext circular dependency. */
class V7GroupFrameFactory(
    private val signer: V7FrameSigner,
    private val cipher: V7GroupPayloadCipher,
    private val random: SecureRandom = SecureRandom(),
    private val now: () -> Long = System::currentTimeMillis
) {
    fun create(
        messageId: String,
        groupId: String,
        origin: String,
        deviceKey: String,
        snapshotDigest: String,
        plaintext: ByteArray,
        expiresAt: Long
    ): ProtocolV7Frame? {
        val createdAt = now()
        if (plaintext.isEmpty() || plaintext.size > MAX_PLAINTEXT_BYTES || expiresAt <= createdAt ||
            !RoadmapPrimitives.isIdentifier(messageId, 64) || !RoadmapPrimitives.isSha256(groupId) ||
            !RoadmapPrimitives.isIdentifier(origin, 64) || !RoadmapPrimitives.isSha256(snapshotDigest) ||
            !deviceKey.matches(Regex("[A-Za-z0-9_-]{80,160}"))) return null
        val nonce = ByteArray(ProtocolV7Frame.NONCE_BYTES).also(random::nextBytes)
        val placeholder = ProtocolV7Frame(
            messageId, groupId, origin, deviceKey, snapshotDigest,
            RoadmapPrimitives.sha256(plaintext), createdAt, expiresAt,
            nonce, ByteArray(16), ProtocolV7Frame.MAX_HOPS, listOf(origin), ByteArray(8)
        )
        val aad = placeholder.associatedData()
        val ciphertext = runCatching { cipher.encrypt(nonce, plaintext, aad) }.getOrNull()
            ?.takeIf { it.size in 17..ProtocolV7Frame.MAX_CIPHERTEXT_BYTES } ?: return null
        val unsigned = placeholder.copy(ciphertext = ciphertext)
        val signature = runCatching { signer.sign("meshnet-group-frame-v7", unsigned.signatureTranscript()) }
            .getOrNull()?.takeIf { it.size in 8..ProtocolV7Frame.MAX_SIGNATURE_BYTES } ?: return null
        return unsigned.copy(signature = signature).takeIf { it.validate(createdAt) }
    }

    companion object { private const val MAX_PLAINTEXT_BYTES = 48 * 1024 }
}

/** Decrypts using the same group key as v6; it is deliberately not labelled per-device E2EE. */
class V7GroupFrameDecryptor(private val cipher: V7GroupPayloadCipher) : V7PayloadDecryptor {
    override fun decrypt(frame: ProtocolV7Frame): ByteArray? = runCatching {
        require(frame.validate())
        cipher.decrypt(frame.nonce, frame.ciphertext, frame.associatedData())
            ?.also { require(RoadmapPrimitives.sha256(it) == frame.payloadHash) }
    }.getOrNull()
}

/** Relay helper: decrypts with previous-hop AAD, adds one route hop, then re-encrypts under new AAD. */
class V7GroupFrameRelayer(
    private val cipher: V7GroupPayloadCipher,
    private val frameVerifier: V7OriginVerifier,
    private val random: SecureRandom = SecureRandom(),
    private val now: () -> Long = System::currentTimeMillis
) {
    fun relay(frame: ProtocolV7Frame, localNodeId: String): ProtocolV7Frame? {
        val current = now()
        if (!frame.validate(current) || !frameVerifier.verify(frame) || frame.ttl <= 1 ||
            !RoadmapPrimitives.isIdentifier(localNodeId, 64) || localNodeId in frame.hops ||
            frame.hops.size >= ProtocolV7Frame.MAX_HOPS) return null
        val plaintext = runCatching { cipher.decrypt(frame.nonce, frame.ciphertext, frame.associatedData()) }
            .getOrNull()?.takeIf { RoadmapPrimitives.sha256(it) == frame.payloadHash } ?: return null
        val nonce = ByteArray(ProtocolV7Frame.NONCE_BYTES).also(random::nextBytes)
        val next = frame.copy(
            nonce = nonce,
            ciphertext = ByteArray(17),
            ttl = frame.ttl - 1,
            hops = frame.hops + localNodeId
        )
        val ciphertext = runCatching { cipher.encrypt(nonce, plaintext, next.associatedData()) }
            .getOrNull()?.takeIf { it.size in 17..ProtocolV7Frame.MAX_CIPHERTEXT_BYTES } ?: return null
        val relayed = next.copy(ciphertext = ciphertext)
        // Origin signature must remain valid because only relay-mutable route/AEAD fields changed.
        if (!relayed.signatureTranscript().contentEquals(frame.signatureTranscript()) ||
            !relayed.signature.contentEquals(frame.signature)) return null
        return relayed.takeIf { it.validate(current) }
    }
}
