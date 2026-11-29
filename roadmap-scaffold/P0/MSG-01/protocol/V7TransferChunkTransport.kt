package com.meshnet.app.roadmap

import java.util.Base64

/** Small authenticated-envelopes carried by MeshRouter's 120-byte v6 ephemeral payload limit. */
enum class V7TransferKind(val code: String, val maxBytes: Int) {
    GROUP_PACKET("F", GroupDeliveryPacketCodec.MAX_PACKET_BYTES),
    RECEIPT("R", 8192),
    CAPABILITY("C", 8192),
    POLICY("P", 8192)
}

data class CompletedV7Transfer(val kind: V7TransferKind, val origin: String, val bytes: ByteArray)
sealed class V7ChunkResult {
    object NotChunk : V7ChunkResult()
    object Pending : V7ChunkResult()
    data class Complete(val transfer: CompletedV7Transfer) : V7ChunkResult()
    data class Rejected(val reason: String) : V7ChunkResult()
}

object V7TransferChunker {
    private const val PREFIX = "~V7C1"
    internal const val MAX_DATA_CHARS = 72
    private const val MAX_CHUNKS = 5000

    fun encode(kind: V7TransferKind, bytes: ByteArray): List<String>? {
        if (bytes.isEmpty() || bytes.size > kind.maxBytes) return null
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val pieces = encoded.chunked(MAX_DATA_CHARS)
        if (pieces.isEmpty() || pieces.size > MAX_CHUNKS) return null
        val id = RoadmapPrimitives.sha256(bytes).take(24)
        return pieces.mapIndexed { index, piece ->
            "$PREFIX|${kind.code}|$id|${index.toString(36)}|${pieces.size.toString(36)}|$piece"
        }.takeIf { chunks -> chunks.all { it.toByteArray(Charsets.UTF_8).size <= MAX_EPHEMERAL_TEXT_BYTES } }
    }

    internal const val MAX_EPHEMERAL_TEXT_BYTES = 120
}

/**
 * Bounded, per-authenticated-origin assembler. Incomplete chunks are memory-only; the sender's
 * durable outbox retries the whole packet until a signed per-member receipt arrives.
 */
class V7TransferAssembler(
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class Key(val origin: String, val kind: V7TransferKind, val id: String)
    private data class Assembly(
        val count: Int,
        val parts: Array<String?>,
        var receivedChars: Int,
        var updatedAt: Long
    )
    private val assemblies = linkedMapOf<Key, Assembly>()

    @Synchronized
    fun accept(origin: String, payload: String): V7ChunkResult {
        if (!payload.startsWith("~V7C1|")) return V7ChunkResult.NotChunk
        val current = now()
        prune(current)
        if (!RoadmapPrimitives.isIdentifier(origin, 64) || payload.toByteArray(Charsets.UTF_8).size > V7TransferChunker.MAX_EPHEMERAL_TEXT_BYTES) {
            return V7ChunkResult.Rejected("invalid outer origin or oversized chunk")
        }
        val fields = payload.split('|')
        if (fields.size != 6 || fields[0] != "~V7C1") return V7ChunkResult.Rejected("invalid chunk fields")
        val kind = V7TransferKind.entries.firstOrNull { it.code == fields[1] }
            ?: return V7ChunkResult.Rejected("unknown transfer kind")
        val id = fields[2]
        if (!id.matches(Regex("[a-f0-9]{24}"))) return V7ChunkResult.Rejected("invalid transfer ID")
        val index = fields[3].toIntOrNull(36) ?: return V7ChunkResult.Rejected("invalid chunk index")
        val count = fields[4].toIntOrNull(36) ?: return V7ChunkResult.Rejected("invalid chunk count")
        val part = fields[5]
        if (count !in 1..MAX_CHUNKS || index !in 0 until count || part.isEmpty() ||
            part.length > V7TransferChunker.MAX_DATA_CHARS || !part.matches(Regex("[A-Za-z0-9_-]+"))) return V7ChunkResult.Rejected("chunk bounds exceeded")
        val key = Key(origin, kind, id)
        var assembly = assemblies[key]
        if (assembly == null) {
            val perOrigin = assemblies.keys.count { it.origin == origin }
            if (assemblies.size >= MAX_ASSEMBLIES || perOrigin >= MAX_ASSEMBLIES_PER_ORIGIN) {
                return V7ChunkResult.Rejected("assembly capacity reached")
            }
            assembly = Assembly(count, arrayOfNulls(count), 0, current)
            assemblies[key] = assembly
        } else if (assembly.count != count) {
            assemblies.remove(key)
            return V7ChunkResult.Rejected("conflicting chunk count")
        }

        val previous = assembly.parts[index]
        if (previous != null) {
            if (previous != part) {
                assemblies.remove(key)
                return V7ChunkResult.Rejected("conflicting duplicate chunk")
            }
            assembly.updatedAt = current
            return V7ChunkResult.Pending
        }
        assembly.parts[index] = part
        assembly.receivedChars += part.length
        assembly.updatedAt = current
        if (assembly.receivedChars > MAX_BASE64_CHARS) {
            assemblies.remove(key)
            return V7ChunkResult.Rejected("assembled payload exceeds bound")
        }
        if (assembly.parts.any { it == null }) return V7ChunkResult.Pending

        assemblies.remove(key)
        val joined = assembly.parts.joinToString("") { it!! }
        val bytes = runCatching { Base64.getUrlDecoder().decode(joined) }.getOrNull()
            ?: return V7ChunkResult.Rejected("invalid base64 payload")
        if (bytes.isEmpty() || bytes.size > kind.maxBytes || !RoadmapPrimitives.sha256(bytes).startsWith(id)) {
            return V7ChunkResult.Rejected("assembled payload digest or length mismatch")
        }
        return V7ChunkResult.Complete(CompletedV7Transfer(kind, origin, bytes))
    }

    @Synchronized
    fun pendingAssemblyCount(): Int = assemblies.size

    private fun prune(current: Long) {
        assemblies.entries.removeIf { current - it.value.updatedAt > ASSEMBLY_TTL_MS || current < it.value.updatedAt - MAX_CLOCK_SKEW_MS }
    }

    companion object {
        private const val MAX_CHUNKS = 5000
        private const val MAX_ASSEMBLIES = 8
        private const val MAX_ASSEMBLIES_PER_ORIGIN = 2
        private const val MAX_BASE64_CHARS = ((GroupDeliveryPacketCodec.MAX_PACKET_BYTES + 2) / 3) * 4 + 8
        private const val ASSEMBLY_TTL_MS = 10L * 60 * 1000
        private const val MAX_CLOCK_SKEW_MS = 5_000L
    }
}
