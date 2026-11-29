package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Durable bounded replay registry. Corrupt state fails closed; it is never silently reset. */
class FileDurableReplayStore(private val persistence: AtomicBlobPersistence, private val now: () -> Long = System::currentTimeMillis) : DurableReplayStore {
    private val lock = Any()
    override fun insertIfAbsent(key: ReplayKey, canonicalDigest: String, expiresAt: Long): Boolean = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(key.groupId) || !RoadmapPrimitives.isIdentifier(key.origin,64) ||
            !RoadmapPrimitives.isIdentifier(key.messageId,64) || !RoadmapPrimitives.isSha256(key.snapshotDigest) ||
            !RoadmapPrimitives.isSha256(canonicalDigest) || expiresAt <= now()) return false
        val rows = readRows() ?: if (!persistence.exists(STORE_KEY)) linkedMapOf() else return false
        rows.entries.removeIf { it.value.second <= now() }
        if (key in rows || rows.size >= MAX_ROWS) return false
        rows[key] = canonicalDigest to expiresAt
        persistence.writeAtomically(STORE_KEY, encode(rows))
    }

    private fun readRows(): LinkedHashMap<ReplayKey, Pair<String,Long>>? {
        val raw = persistence.read(STORE_KEY) ?: return linkedMapOf()
        return runCatching {
            val input = DataInputStream(ByteArrayInputStream(raw))
            require(input.readInt() == MAGIC && input.readInt() == VERSION)
            val count = input.readInt(); require(count in 0..MAX_ROWS)
            val result = linkedMapOf<ReplayKey,Pair<String,Long>>()
            repeat(count) {
                val key = ReplayKey(readText(input,64), readText(input,64), readText(input,64), readText(input,64))
                val digest = readText(input,64); val expires = input.readLong()
                require(RoadmapPrimitives.isSha256(key.groupId) && RoadmapPrimitives.isSha256(key.snapshotDigest) && RoadmapPrimitives.isSha256(digest))
                require(key.origin.isNotBlank() && key.messageId.isNotBlank() && expires > 0 && result.put(key,digest to expires) == null)
            }
            require(input.available() == 0)
            result
        }.getOrNull()
    }
    private fun encode(rows: Map<ReplayKey,Pair<String,Long>>): ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeInt(VERSION); d.writeInt(rows.size)
            rows.toSortedMap(compareBy<ReplayKey>({it.groupId},{it.origin},{it.messageId},{it.snapshotDigest})).forEach { (k,v) ->
                listOf(k.groupId,k.origin,k.messageId,k.snapshotDigest,v.first).forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),64) }
                d.writeLong(v.second)
            }
        }; return out.toByteArray()
    }
    private fun readText(input: DataInputStream, max: Int): String { val n=input.readInt(); require(n in 1..max && n<=input.available()); return ByteArray(n).also(input::readFully).toString(Charsets.UTF_8) }
    companion object { private const val STORE_KEY="v7-replay-state"; private const val MAGIC=0x4D4E5250; private const val VERSION=1; private const val MAX_ROWS=4096 }
}
