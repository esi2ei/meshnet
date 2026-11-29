package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class FileAddressLeasePersistence(private val blobs: AtomicBlobPersistence) : AddressLeasePersistence {
    private val lock = Any()
    override fun allActive(now: Long): List<AddressLease> = synchronized(lock) {
        readValidated().filter { it.expiresAt > now }
    }
    override fun allIncludingExpired(): List<AddressLease> = synchronized(lock) { readValidated() }
    private fun readValidated(): List<AddressLease> =
        readAll() ?: if (!blobs.exists(STORE_KEY)) emptyList() else throw IllegalStateException("Address lease state is corrupt; refusing to reassign addresses")
    override fun replaceAtomically(leases: List<AddressLease>): Boolean = synchronized(lock) {
        if (leases.size > MAX_LEASES || leases.map { it.peerId }.distinct().size != leases.size || leases.map { it.ipv4 }.distinct().size != leases.size) return false
        if (leases.any { !RoadmapPrimitives.isIdentifier(it.peerId,64) || it.ipv4 !in AddressLeaseStore.CGNAT_MIN..AddressLeaseStore.CGNAT_MAX || it.generation <= 0 || it.expiresAt <= 0 }) return false
        blobs.writeAtomically(STORE_KEY, encode(leases))
    }
    private fun readAll(): List<AddressLease>? {
        val raw=blobs.read(STORE_KEY) ?: return emptyList()
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC && i.readInt()==1)
            val n=i.readInt(); require(n in 0..MAX_LEASES)
            val rows=List(n) { val ip=i.readLong(); val peer=readText(i,64); val gen=i.readLong(); val exp=i.readLong(); AddressLease(ip,peer,gen,exp) }
            require(i.available()==0 && rows.map { it.peerId }.distinct().size==rows.size && rows.map { it.ipv4 }.distinct().size==rows.size)
            require(rows.all {
                RoadmapPrimitives.isIdentifier(it.peerId, 64) &&
                    it.ipv4 in AddressLeaseStore.CGNAT_MIN..AddressLeaseStore.CGNAT_MAX &&
                    it.generation > 0 && it.expiresAt > 0
            })
            rows
        }.getOrNull()
    }
    private fun encode(rows: List<AddressLease>): ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d -> d.writeInt(MAGIC); d.writeInt(1); d.writeInt(rows.size); rows.sortedBy { it.peerId }.forEach { d.writeLong(it.ipv4); RoadmapPrimitives.writeLengthPrefixed(d,it.peerId.toByteArray(),64); d.writeLong(it.generation); d.writeLong(it.expiresAt) } }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt(); require(n in 1..max && n<=i.available()); return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    companion object { private const val STORE_KEY="ipv4-address-leases"; private const val MAGIC=0x4D4E414C; private const val MAX_LEASES=1024 }
}
