package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Persisted idempotent receipt queue; sent IDs are retained for 30 days to prevent duplicate receipts. */
class FileReceiptDispatchOutbox(private val blobs: AtomicBlobPersistence, private val now: () -> Long = System::currentTimeMillis) : ReceiptDispatchOutbox {
    private val lock = Any()

    override fun enqueueIfAbsent(record: ReceiptDispatchRecord): ReceiptDispatchRecord? = synchronized(lock) {
        if (!valid(record)) return null
        val rows=decode() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return null
        val current=now()
        rows.entries.removeIf { it.value.sentAt?.let { sent -> sent < current - RETENTION_MS } == true }
        val old=rows[record.receiptId]
        if (old != null) return if (sameIdentity(old,record)) old else null
        if (rows.size>=MAX_ROWS) return null
        rows[record.receiptId]=record
        if (blobs.writeAtomically(STORE_KEY,encode(rows))) record else null
    }

    override fun pending(limit: Int): List<ReceiptDispatchRecord> = synchronized(lock) {
        if (limit !in 1..MAX_ROWS) return emptyList()
        val rows=decode() ?: return emptyList()
        rows.values.filter { it.sentAt == null }.sortedWith(compareBy<ReceiptDispatchRecord>({it.createdAt},{it.receiptId})).take(limit)
    }

    override fun markSent(receiptId: String, sentAt: Long): Boolean = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(receiptId,96) || sentAt <= 0) return false
        val rows=decode() ?: return false
        val old=rows[receiptId] ?: return false
        if (old.sentAt != null) return true
        if (sentAt < old.createdAt) return false
        rows[receiptId]=old.copy(sentAt=sentAt)
        blobs.writeAtomically(STORE_KEY,encode(rows))
    }

    private fun sameIdentity(a:ReceiptDispatchRecord,b:ReceiptDispatchRecord)=a.receiptId==b.receiptId&&a.groupId==b.groupId&&a.messageId==b.messageId&&a.snapshotDigest==b.snapshotDigest&&a.memberId==b.memberId&&a.destination==b.destination&&a.receiptType==b.receiptType
    private fun valid(r:ReceiptDispatchRecord):Boolean {
        if (!RoadmapPrimitives.isIdentifier(r.receiptId,96) || !RoadmapPrimitives.isSha256(r.groupId) || !RoadmapPrimitives.isSha256(r.snapshotDigest) ||
            !RoadmapPrimitives.isIdentifier(r.messageId,64) || !RoadmapPrimitives.isIdentifier(r.memberId,64) || !RoadmapPrimitives.isIdentifier(r.destination,64) ||
            r.receiptType !in setOf("DELIVERED","READ") || !RoadmapPrimitives.isSha256(r.canonicalDigest) || r.encoded.size !in 1..MAX_ENCODED || r.createdAt<=0 ||
            (r.sentAt!=null && r.sentAt<r.createdAt)) return false
        val expected=RoadmapPrimitives.sha256("meshnet-receipt-id-v7|${r.groupId}|${r.messageId}|${r.memberId}|${r.receiptType}|${r.snapshotDigest}".toByteArray()).take(48)
        return r.receiptId==expected
    }

    private fun decode():LinkedHashMap<String,ReceiptDispatchRecord>? {
        val raw=blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC&&i.readInt()==VERSION)
            val n=i.readInt(); require(n in 0..MAX_ROWS); val rows=linkedMapOf<String,ReceiptDispatchRecord>()
            repeat(n) {
                val receipt=readText(i,96); val group=readText(i,64); val message=readText(i,64); val snapshot=readText(i,64); val member=readText(i,64); val dest=readText(i,64); val type=readText(i,16); val digest=readText(i,64); val created=i.readLong()
                val sent=if(i.readBoolean()) i.readLong() else null
                val encoded=readBlob(i,MAX_ENCODED); val r=ReceiptDispatchRecord(receipt,group,message,snapshot,member,dest,type,digest,encoded,created,sent)
                require(valid(r)&&rows.put(receipt,r)==null)
            }; require(i.available()==0); rows
        }.getOrNull()
    }
    private fun encode(rows:Map<String,ReceiptDispatchRecord>):ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC);d.writeInt(VERSION);d.writeInt(rows.size)
            rows.toSortedMap().values.forEach { r ->
                listOf(r.receiptId,r.groupId,r.messageId,r.snapshotDigest,r.memberId,r.destination,r.receiptType,r.canonicalDigest).forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),96) }
                d.writeLong(r.createdAt);d.writeBoolean(r.sentAt!=null);if(r.sentAt!=null)d.writeLong(r.sentAt)
                RoadmapPrimitives.writeLengthPrefixed(d,r.encoded,MAX_ENCODED)
            }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt();require(n in 1..max&&n<=i.available());return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    private fun readBlob(i:DataInputStream,max:Int):ByteArray { val n=i.readInt();require(n in 1..max&&n<=i.available());return ByteArray(n).also(i::readFully) }
    companion object { private const val STORE_KEY="signed-receipt-dispatch";private const val MAGIC=0x4D4E5244;private const val VERSION=1;private const val MAX_ROWS=24;private const val MAX_ENCODED=66*1024;private const val RETENTION_MS=30L*24*60*60*1000 }
}
