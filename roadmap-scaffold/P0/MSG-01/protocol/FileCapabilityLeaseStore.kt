package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

interface CapabilityLeasePersistence {
    fun save(lease: PeerCapabilityLease, now: Long): Boolean
    fun find(groupId: String, peerId: String, fingerprint: String, now: Long): PeerCapabilityLease?
    /** Read a structurally valid lease including expired rows for diagnostics only. */
    fun inspect(groupId: String, peerId: String, fingerprint: String): PeerCapabilityLease? =
        find(groupId, peerId, fingerprint, System.currentTimeMillis())
}

class FileCapabilityLeaseStore(private val blobs: AtomicBlobPersistence) : CapabilityLeasePersistence {
    private val lock = Any()
    override fun save(lease: PeerCapabilityLease, now: Long): Boolean = synchronized(lock) {
        if (!valid(lease,now) || lease.issuedAt <= 0L ||
            lease.issuedAt !in (now - CLOCK_SKEW_MS)..(now + CLOCK_SKEW_MS) ||
            lease.expiresAt - lease.issuedAt > MAX_LEASE_MS) return false
        val rows=decode() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return false
        // Expired identities do not consume the bounded lease table forever.
        rows.entries.removeIf { it.value.expiresAt <= now }
        val key=Triple(lease.groupId,lease.peerId,lease.keyFingerprint)
        val previous = rows[key]
        // A replayed older announcement may not overwrite a newer capability lease.
        if (previous != null && lease.issuedAt <= previous.issuedAt) return false
        rows[key]=lease
        if(rows.size>MAX_ROWS)return false
        blobs.writeAtomically(STORE_KEY,encode(rows))
    }
    override fun find(groupId: String, peerId: String, fingerprint: String, now: Long): PeerCapabilityLease? = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(peerId,64) || !RoadmapPrimitives.isSha256(fingerprint)) return null
        val lease=(decode() ?: if (!blobs.exists(STORE_KEY)) return null else return null)[Triple(groupId,peerId,fingerprint)] ?: return null
        lease.takeIf { valid(it,now) }
    }
    override fun inspect(groupId: String, peerId: String, fingerprint: String): PeerCapabilityLease? = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(peerId, 64) ||
            !RoadmapPrimitives.isSha256(fingerprint)) return null
        val rows = decode() ?: return null
        rows[Triple(groupId, peerId, fingerprint)]?.takeIf { valid(it, 0L) }
    }
    private fun valid(l:PeerCapabilityLease,now:Long)=RoadmapPrimitives.isSha256(l.groupId)&&RoadmapPrimitives.isIdentifier(l.peerId,64)&&RoadmapPrimitives.isSha256(l.keyFingerprint)&&l.versions.size in 1..MAX_VERSIONS&&l.versions.all { it in 6..32 }&&l.features.size<=64&&l.features.all { it.matches(Regex("[a-z0-9._-]{1,48}")) }&&l.expiresAt>now&&l.issuedAt>=0L&&(l.issuedAt==0L||l.expiresAt>l.issuedAt)
    private fun decode():LinkedHashMap<Triple<String,String,String>,PeerCapabilityLease>? {
        val raw=blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC)
            val formatVersion=i.readInt(); require(formatVersion in 1..2)
            val count=i.readInt(); require(count in 0..MAX_ROWS); val rows=linkedMapOf<Triple<String,String,String>,PeerCapabilityLease>()
            repeat(count) {
                val group=readText(i,64); val peer=readText(i,64); val fp=readText(i,64); val expiry=i.readLong()
                val issuedAt=if(formatVersion>=2) i.readLong() else 0L
                val vc=i.readInt(); require(vc in 1..MAX_VERSIONS); val versions=List(vc){i.readInt()}.toSet(); require(versions.size==vc)
                val fc=i.readInt(); require(fc in 0..MAX_FEATURES); val features=List(fc){readText(i,48)}.toSet(); require(features.size==fc)
                val lease=PeerCapabilityLease(group,peer,fp,versions,features,expiry,issuedAt); require(valid(lease,0))
                require(rows.put(Triple(group,peer,fp),lease)==null)
            }
            require(i.available()==0); rows
        }.getOrNull()
    }
    private fun encode(rows:Map<Triple<String,String,String>,PeerCapabilityLease>):ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeInt(2); d.writeInt(rows.size)
            rows.toSortedMap(compareBy<Triple<String,String,String>>({it.first},{it.second},{it.third})).values.forEach { l ->
                listOf(l.groupId,l.peerId,l.keyFingerprint).forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),64) }
                d.writeLong(l.expiresAt); d.writeLong(l.issuedAt); d.writeInt(l.versions.size); l.versions.sorted().forEach(d::writeInt)
                d.writeInt(l.features.size); l.features.sorted().forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),48) }
            }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt(); require(n in 1..max&&n<=i.available()); return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    companion object {
        private const val STORE_KEY="v7-capability-leases"
        private const val MAGIC=0x4D4E434C
        private const val MAX_ROWS=4096
        private const val MAX_VERSIONS=8
        private const val MAX_FEATURES=64
        private const val CLOCK_SKEW_MS=5L*60L*1000L
        private const val MAX_LEASE_MS=10L*60L*1000L
    }
}
