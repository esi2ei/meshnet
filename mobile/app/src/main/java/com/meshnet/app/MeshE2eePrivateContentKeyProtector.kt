package com.meshnet.app

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import com.meshnet.app.roadmap.RoadmapPrimitives

/**
 * Bridges the private-content AEAD module to the existing per-device Olm transport.
 * The envelope carries only a random key token; the 256-bit content key itself is sent
 * in a direct Olm message and stored only in the recipient's encrypted E2EE vault.
 */
internal class MeshE2eePrivateContentKeyProtector(
    private val groupId: String,
    private val localNodeId: String,
    private val localKeyFingerprint: String,
    private val coordinator: MeshE2eeCoordinator,
    private val client: MeshControlPlaneClient,
    private val random: SecureRandom = SecureRandom()
) : com.meshnet.app.roadmap.RecipientContentKeyProtector {

    override fun wrapContentKey(
        ownerId: String,
        recipientId: String,
        keyFingerprint: String,
        context: ByteArray,
        contentKey: ByteArray
    ): ByteArray? {
        if (ownerId != localNodeId || !RoadmapPrimitives.isIdentifier(recipientId, 64) || recipientId == localNodeId ||
            !RoadmapPrimitives.isSha256(keyFingerprint) || contentKey.size != CONTENT_KEY_BYTES ||
            context.isEmpty() || context.size > MAX_CONTEXT_BYTES
        ) return null

        val tokenId = Base64.encodeToString(
            ByteArray(TOKEN_RANDOM_BYTES).also(random::nextBytes),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val message = JSONObject()
            .put("kind", MESH_E2EE_PRIVATE_CONTENT_KEY_KIND)
            .put("groupId", groupId)
            .put("senderDeviceId", localNodeId)
            .put("ownerDeviceId", ownerId)
            .put("recipientDeviceId", recipientId)
            .put("recipientKeyFingerprint", keyFingerprint)
            .put("keyToken", tokenId)
            .put("contextHash", RoadmapPrimitives.sha256(context))
            .put("expiresAt", System.currentTimeMillis() + MESH_E2EE_PRIVATE_CONTENT_KEY_TTL_MS)
            .put("contentKeyBase64Url", Base64.encodeToString(
                contentKey, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            ))
        val result = runCatching {
            coordinator.sendToDevice(client, groupId, recipientId, message.toString().toByteArray(Charsets.UTF_8))
        }.getOrNull() ?: return null
        if (result.optString("recipientDeviceId") != recipientId || result.optString("messageId").isBlank()) return null
        // The coordinator reports success only after the encrypted envelope is sent or saved
        // to its protected retry outbox. The file envelope stores this opaque lookup token.
        return tokenId.toByteArray(Charsets.US_ASCII)
    }

    override fun unwrapContentKey(
        ownerId: String,
        recipientId: String,
        keyFingerprint: String,
        context: ByteArray,
        wrappedContentKey: ByteArray
    ): ByteArray? {
        if (recipientId != localNodeId || keyFingerprint != localKeyFingerprint ||
            context.isEmpty() || context.size > MAX_CONTEXT_BYTES
        ) return null
        val tokenId = wrappedContentKey.toString(Charsets.US_ASCII)
        if (!tokenId.matches(Regex("[A-Za-z0-9_-]{16,64}"))) return null
        return coordinator.privateContentKey(
            groupId, tokenId, ownerId, context, recipientId, keyFingerprint
        )
    }

    companion object {
        private const val CONTENT_KEY_BYTES = 32
        private const val TOKEN_RANDOM_BYTES = 24
        private const val MAX_CONTEXT_BYTES = 1024
    }
}
