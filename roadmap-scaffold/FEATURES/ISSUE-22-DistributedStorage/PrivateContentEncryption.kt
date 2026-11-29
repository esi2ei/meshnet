package com.meshnet.app.roadmap

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.DataInputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A verified, stable identity for one recipient of a private content object. */
data class PrivateContentRecipient(val recipientId: String, val keyFingerprint: String)

/**
 * One recipient-specific encrypted representation of a file.
 *
 * The ciphertext is authenticated with AES-256-GCM. The content key is separately
 * protected for this recipient by [RecipientContentKeyProtector] (normally an Olm
 * one-to-one session or an equivalent authenticated key-wrapping channel).
 */
data class PrivateContentEnvelope(
    val version: Int,
    val groupId: String,
    val fileId: String,
    val ownerId: String,
    val recipientId: String,
    val recipientKeyFingerprint: String,
    val nonce: ByteArray,
    val wrappedContentKey: ByteArray,
    val ciphertext: ByteArray
)

/**
 * Adapter boundary for the existing per-device E2EE layer.
 * Implementations must authenticate recipientId + fingerprint + context and must not
 * expose the plaintext content key to transport peers or persistent logs.
 */
interface RecipientContentKeyProtector {
    fun wrapContentKey(
        ownerId: String,
        recipientId: String,
        keyFingerprint: String,
        context: ByteArray,
        contentKey: ByteArray
    ): ByteArray?

    fun unwrapContentKey(
        ownerId: String,
        recipientId: String,
        keyFingerprint: String,
        context: ByteArray,
        wrappedContentKey: ByteArray
    ): ByteArray?
}

/**
 * Produces a separate AEAD ciphertext and wrapped content key for every authorized
 * recipient. There is deliberately no group-wide shared content key.
 */
class PrivateContentEncryption(
    private val keyProtector: RecipientContentKeyProtector,
    private val random: SecureRandom = SecureRandom()
) {
    fun encryptForAuthorizedRecipients(
        content: ByteArray,
        groupId: String,
        fileId: String,
        ownerId: String,
        recipients: Collection<PrivateContentRecipient>
    ): List<PrivateContentEnvelope>? {
        if (content.size > MAX_CONTENT_BYTES ||
            !RoadmapPrimitives.isSha256(groupId) ||
            !RoadmapPrimitives.isSha256(fileId) ||
            !RoadmapPrimitives.isIdentifier(ownerId, 64) ||
            recipients.isEmpty() || recipients.size > MAX_RECIPIENTS
        ) return null

        val normalized = recipients.sortedBy { it.recipientId }
        if (normalized.map { it.recipientId }.distinct().size != normalized.size ||
            normalized.any {
                !RoadmapPrimitives.isIdentifier(it.recipientId, 64) ||
                    !RoadmapPrimitives.isSha256(it.keyFingerprint)
            }
        ) return null

        val result = ArrayList<PrivateContentEnvelope>(normalized.size)
        for (recipient in normalized) {
            val contentKey = ByteArray(CONTENT_KEY_BYTES)
            try {
                random.nextBytes(contentKey)
                val context = associatedData(
                    groupId, fileId, ownerId, recipient.recipientId, recipient.keyFingerprint
                )
                val keyForProtector = contentKey.copyOf()
                val wrapped = try {
                    runCatching {
                        keyProtector.wrapContentKey(
                            ownerId, recipient.recipientId, recipient.keyFingerprint, context.copyOf(), keyForProtector
                        )
                    }.getOrNull() ?: return null
                } finally {
                    keyForProtector.fill(0)
                }
                if (wrapped.size !in MIN_WRAPPED_KEY_BYTES..MAX_WRAPPED_KEY_BYTES) return null

                val nonce = ByteArray(GCM_NONCE_BYTES).also(random::nextBytes)
                val ciphertext = encryptAesGcm(content, contentKey, nonce, context) ?: return null
                result += PrivateContentEnvelope(
                    version = VERSION,
                    groupId = groupId,
                    fileId = fileId,
                    ownerId = ownerId,
                    recipientId = recipient.recipientId,
                    recipientKeyFingerprint = recipient.keyFingerprint,
                    nonce = nonce.copyOf(),
                    wrappedContentKey = wrapped.copyOf(),
                    ciphertext = ciphertext
                )
                wrapped.fill(0)
            } finally {
                contentKey.fill(0)
            }
        }
        return result
    }

    fun decryptForRecipient(
        envelope: PrivateContentEnvelope,
        localRecipientId: String,
        localKeyFingerprint: String
    ): ByteArray? {
        if (envelope.version != VERSION ||
            !RoadmapPrimitives.isSha256(envelope.groupId) ||
            !RoadmapPrimitives.isSha256(envelope.fileId) ||
            !RoadmapPrimitives.isIdentifier(envelope.ownerId, 64) ||
            !RoadmapPrimitives.isIdentifier(localRecipientId, 64) ||
            !RoadmapPrimitives.isSha256(localKeyFingerprint) ||
            envelope.recipientId != localRecipientId ||
            envelope.recipientKeyFingerprint != localKeyFingerprint ||
            envelope.nonce.size != GCM_NONCE_BYTES ||
            envelope.wrappedContentKey.size !in MIN_WRAPPED_KEY_BYTES..MAX_WRAPPED_KEY_BYTES ||
            envelope.ciphertext.size < GCM_TAG_BYTES ||
            envelope.ciphertext.size > MAX_CONTENT_BYTES + GCM_TAG_BYTES
        ) return null

        val context = associatedData(
            envelope.groupId, envelope.fileId, envelope.ownerId,
            envelope.recipientId, envelope.recipientKeyFingerprint
        )
        val contentKey = runCatching {
            keyProtector.unwrapContentKey(
                envelope.ownerId,
                envelope.recipientId,
                envelope.recipientKeyFingerprint,
                context.copyOf(),
                envelope.wrappedContentKey.copyOf()
            )
        }.getOrNull() ?: return null
        return try {
            if (contentKey.size != CONTENT_KEY_BYTES) return null
            decryptAesGcm(envelope.ciphertext, contentKey, envelope.nonce, context)
        } finally {
            contentKey.fill(0)
        }
    }

    private fun encryptAesGcm(
        content: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        context: ByteArray
    ): ByteArray? = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            updateAAD(context)
            doFinal(content)
        }
    }.getOrNull()

    private fun decryptAesGcm(
        ciphertext: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        context: ByteArray
    ): ByteArray? = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            updateAAD(context)
            doFinal(ciphertext)
        }
    }.getOrNull()

    private fun associatedData(
        groupId: String,
        fileId: String,
        ownerId: String,
        recipientId: String,
        keyFingerprint: String
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(VERSION)
            listOf(
                "meshnet-private-content-aes-256-gcm-v2",
                groupId, fileId, ownerId, recipientId, keyFingerprint
            ).forEach { value ->
                val encoded = value.toByteArray(Charsets.UTF_8)
                output.writeInt(encoded.size)
                output.write(encoded)
            }
        }
        return bytes.toByteArray()
    }

    companion object {
        const val VERSION = 2
        private const val CONTENT_KEY_BYTES = 32
        private const val GCM_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private const val MAX_CONTENT_BYTES = 10 * 1024 * 1024
        private const val MAX_RECIPIENTS = 256
        private const val MIN_WRAPPED_KEY_BYTES = 16
        private const val MAX_WRAPPED_KEY_BYTES = 4096
    }
}

/** Bounded, versioned binary format for persisting or transporting a recipient envelope. */
object PrivateContentEnvelopeCodec {
    private const val MAGIC = 0x4D4E5043 // MNPC
    private const val MAX_ENVELOPE_BYTES = 10 * 1024 * 1024 + 16 + 4096 + 2048

    fun encode(envelope: PrivateContentEnvelope): ByteArray? = runCatching {
        require(envelope.version == PrivateContentEncryption.VERSION)
        require(RoadmapPrimitives.isSha256(envelope.groupId))
        require(RoadmapPrimitives.isSha256(envelope.fileId))
        require(RoadmapPrimitives.isIdentifier(envelope.ownerId, 64))
        require(RoadmapPrimitives.isIdentifier(envelope.recipientId, 64))
        require(RoadmapPrimitives.isSha256(envelope.recipientKeyFingerprint))
        require(envelope.nonce.size == 12)
        require(envelope.wrappedContentKey.size in 16..4096)
        require(envelope.ciphertext.size in 16..(10 * 1024 * 1024 + 16))
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(envelope.version)
            writeText(output, envelope.groupId, 64)
            writeText(output, envelope.fileId, 64)
            writeText(output, envelope.ownerId, 64)
            writeText(output, envelope.recipientId, 64)
            writeText(output, envelope.recipientKeyFingerprint, 64)
            output.writeInt(envelope.nonce.size)
            output.write(envelope.nonce)
            output.writeInt(envelope.wrappedContentKey.size)
            output.write(envelope.wrappedContentKey)
            output.writeInt(envelope.ciphertext.size)
            output.write(envelope.ciphertext)
        }
        bytes.toByteArray().also { require(it.size <= MAX_ENVELOPE_BYTES) }
    }.getOrNull()

    fun decode(encoded: ByteArray): PrivateContentEnvelope? {
        if (encoded.size !in 64..MAX_ENVELOPE_BYTES) return null
        return runCatching {
            DataInputStream(java.io.ByteArrayInputStream(encoded)).use { input ->
                require(input.readInt() == MAGIC)
                val version = input.readInt()
                require(version == PrivateContentEncryption.VERSION)
                val group = readText(input, 64)
                val file = readText(input, 64)
                val owner = readText(input, 64)
                val recipient = readText(input, 64)
                val fingerprint = readText(input, 64)
                val nonce = readBytes(input, 12, 12)
                val wrapped = readBytes(input, 16, 4096)
                val ciphertext = readBytes(input, 16, 10 * 1024 * 1024 + 16)
                require(input.available() == 0)
                require(RoadmapPrimitives.isSha256(group) &&
                    RoadmapPrimitives.isSha256(file) &&
                    RoadmapPrimitives.isIdentifier(owner, 64) &&
                    RoadmapPrimitives.isIdentifier(recipient, 64) &&
                    RoadmapPrimitives.isSha256(fingerprint))
                PrivateContentEnvelope(version, group, file, owner, recipient, fingerprint, nonce, wrapped, ciphertext)
            }
        }.getOrNull()
    }

    private fun writeText(output: DataOutputStream, value: String, maxBytes: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..maxBytes)
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    private fun readText(input: DataInputStream, maxBytes: Int): String {
        val bytes = readBytes(input, 1, maxBytes)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }

    private fun readBytes(input: DataInputStream, min: Int, max: Int): ByteArray {
        val size = input.readInt()
        require(size in min..max && size <= input.available())
        return ByteArray(size).also { input.readFully(it) }
    }
}
