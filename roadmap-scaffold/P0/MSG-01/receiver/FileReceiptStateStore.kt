package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Receipt replay IDs and per-member progress are persisted in one atomic file transaction. */
class FileReceiptStateStore(private val blobs: AtomicBlobPersistence) : AtomicMemberReceiptStore {
    private val lock = Any()
    private data class State(val ids: LinkedHashMap<String,String>, val progress: LinkedHashMap<String,Int>)

    override fun recordAndAdvance(receiptId: String, digest: String, groupId: String, messageId: String, memberId: String, receiptType: String): ReceiptStateCommit = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(receiptId,96) || !RoadmapPrimitives.isSha256(digest) || !RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId,64) ||
            !RoadmapPrimitives.isIdentifier(memberId,64)) return ReceiptStateCommit.PERSISTENCE_FAILED
        val rank = mapOf("ACCEPTED" to 1, "DELIVERED" to 2, "READ" to 3)[receiptType] ?: return ReceiptStateCommit.PERSISTENCE_FAILED
        val state = decode() ?: if (!blobs.exists(STORE_KEY)) State(linkedMapOf(), linkedMapOf()) else return ReceiptStateCommit.PERSISTENCE_FAILED
        val oldDigest = state.ids[receiptId]
        if (oldDigest != null) return if (oldDigest == digest) ReceiptStateCommit.DUPLICATE else ReceiptStateCommit.EQUIVOCATION
        val progressKey = "$groupId/$messageId/$memberId"
        if (rank < (state.progress[progressKey] ?: 0)) return ReceiptStateCommit.REGRESSION
        state.ids[receiptId] = digest
        state.progress[progressKey] = rank
        if (!blobs.writeAtomically(STORE_KEY, encode(state))) return ReceiptStateCommit.PERSISTENCE_FAILED
        ReceiptStateCommit.ACCEPTED
    }

    fun progress(groupId: String, messageId: String, memberId: String): String? = synchronized(lock) {
        val rank = decode()?.progress?.get("$groupId/$messageId/$memberId") ?: return null
        when(rank) { 1 -> "ACCEPTED"; 2 -> "DELIVERED"; 3 -> "READ"; else -> null }
    }

    private fun decode(): State? {
        val raw = blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC && i.readInt()==VERSION)
            val idsCount=i.readInt(); require(idsCount in 0..MAX_IDS)
            val ids=linkedMapOf<String,String>()
            repeat(idsCount) { val id=readText(i,96); val digest=readText(i,64); require(RoadmapPrimitives.isSha256(digest) && ids.put(id,digest)==null) }
            val progressCount=i.readInt(); require(progressCount in 0..MAX_IDS)
            val progress=linkedMapOf<String,Int>()
            repeat(progressCount) { val key=readText(i,224); val rank=i.readInt(); require(rank in 1..3 && progress.put(key,rank)==null) }
            require(i.available()==0)
            State(ids,progress)
        }.getOrNull()
    }
    private fun encode(state: State): ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeInt(VERSION); d.writeInt(state.ids.size)
            state.ids.toSortedMap().forEach { (id,digest) -> RoadmapPrimitives.writeLengthPrefixed(d,id.toByteArray(),96); RoadmapPrimitives.writeLengthPrefixed(d,digest.toByteArray(),64) }
            d.writeInt(state.progress.size)
            state.progress.toSortedMap().forEach { (key,rank) -> RoadmapPrimitives.writeLengthPrefixed(d,key.toByteArray(),160); d.writeInt(rank) }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt(); require(n in 1..max && n<=i.available()); return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    companion object { private const val STORE_KEY="member-receipt-state"; private const val MAGIC=0x4D4E5253; private const val VERSION=1; private const val MAX_IDS=10_000 }
}
