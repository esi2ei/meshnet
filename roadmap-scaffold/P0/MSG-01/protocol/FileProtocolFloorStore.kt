package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class FileProtocolFloorStore(private val blobs: AtomicBlobPersistence) : ProtocolFloorStore {
    private val lock = Any()
    override fun floor(peerId: String, keyFingerprint: String): Int? = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(peerId,64) || !RoadmapPrimitives.isSha256(keyFingerprint)) return null
        val rows=decode() ?: if (!blobs.exists(STORE_KEY)) return 0 else return null
        rows[peerId to keyFingerprint] ?: 0
    }
    override fun raise(peerId: String, keyFingerprint: String, version: Int): Boolean = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(peerId,64) || !RoadmapPrimitives.isSha256(keyFingerprint) || version !in 6..32) return false
        val rows=decode() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return false
        val key=peerId to keyFingerprint; val old=rows[key] ?: 0
        if (version < old) return false
        rows[key]=version
        blobs.writeAtomically(STORE_KEY,encode(rows))
    }
    private fun decode(): LinkedHashMap<Pair<String,String>,Int>? {
        val raw=blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC && i.readInt()==1)
            val n=i.readInt(); require(n in 0..MAX_ROWS); val rows=linkedMapOf<Pair<String,String>,Int>()
            repeat(n) { val peer=readText(i,64); val fp=readText(i,64); val v=i.readInt(); require(v in 6..32 && rows.put(peer to fp,v)==null) }
            require(i.available()==0); rows
        }.getOrNull()
    }
    private fun encode(rows: Map<Pair<String,String>,Int>): ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeInt(1); d.writeInt(rows.size)
            rows.toSortedMap(compareBy<Pair<String,String>>({it.first},{it.second})).forEach { (k,v) ->
                RoadmapPrimitives.writeLengthPrefixed(d,k.first.toByteArray(),64); RoadmapPrimitives.writeLengthPrefixed(d,k.second.toByteArray(),64); d.writeInt(v)
            }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt(); require(n in 1..max && n<=i.available()); return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    companion object { private const val STORE_KEY="protocol-version-floors"; private const val MAGIC=0x4D4E5046; private const val MAX_ROWS=4096 }
}
