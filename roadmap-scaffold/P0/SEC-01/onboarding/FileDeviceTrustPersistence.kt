package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

fun interface DeviceRevocationSigner { fun sign(domain: String, canonicalPayload: ByteArray): ByteArray }
data class DeviceRevocationEvent(
    val deviceId: String, val keyFingerprint: String, val generation: Long,
    val createdAt: Long, val requiredRecipients: Set<String>, val signature: ByteArray,
    val acknowledgedRecipients: Set<String>
) {
    fun canonicalPayload(): ByteArray = buildString {
        append("meshnet-device-revocation-v1\n").append(deviceId).append('\n').append(keyFingerprint).append('\n')
            .append(generation).append('\n').append(createdAt).append('\n')
        requiredRecipients.sorted().forEach { append(it).append('\n') }
    }.toByteArray(Charsets.UTF_8)
}

/** Approval state and revocation outbox share one AtomicBlob write to prevent trust/outbox split-brain. */
class FileDeviceTrustPersistence(
    private val blobs: AtomicBlobPersistence,
    private val revocationSigner: DeviceRevocationSigner?
) : AtomicDeviceRevocationPersistence {
    private data class State(val approvals: LinkedHashMap<String,DeviceApproval>, val events: LinkedHashMap<String,DeviceRevocationEvent>)
    private val lock = Any()

    override fun get(deviceId: String): DeviceApproval? = synchronized(lock) { readState()?.approvals?.get(deviceId) }

    override fun delete(deviceId: String): Boolean = synchronized(lock) {
        if (!RoadmapPrimitives.isIdentifier(deviceId, 64)) return false
        val state = readState() ?: if (!blobs.exists(STORE_KEY)) State(linkedMapOf(), linkedMapOf()) else return false
        if (state.approvals.remove(deviceId) == null) return true
        blobs.writeAtomically(STORE_KEY, encode(state))
    }

    override fun putIfGenerationMatches(record: DeviceApproval, expectedGeneration: Long?): Boolean = synchronized(lock) {
        if (!valid(record)) return false
        val state = readState() ?: if (!blobs.exists(STORE_KEY)) State(linkedMapOf(),linkedMapOf()) else return false
        val current = state.approvals[record.deviceId]
        if (current?.generation != expectedGeneration) return false
        if (current == null && (expectedGeneration != null || record.generation != 1L)) return false
        if (current != null && record.generation != current.generation + 1) return false
        state.approvals[record.deviceId]=record
        blobs.writeAtomically(STORE_KEY,encode(state))
    }

    override fun revokeAndEnqueue(record: DeviceApproval, expectedGeneration: Long, requiredRecipients: Set<String>): Boolean = synchronized(lock) {
        val signer = revocationSigner ?: return false
        val state = readState() ?: return false
        val old = state.approvals[record.deviceId] ?: return false
        if (old.generation != expectedGeneration || old.state != DeviceTrustState.APPROVED || record.state != DeviceTrustState.REVOKED ||
            record.generation != expectedGeneration + 1 || record.keyFingerprint != old.keyFingerprint || requiredRecipients.isEmpty()) return false
        val unsigned = DeviceRevocationEvent(record.deviceId,old.keyFingerprint,record.generation,record.revokedAt ?: return false,requiredRecipients,byteArrayOf(),emptySet())
        val signature = runCatching { signer.sign("meshnet-device-revocation-v1",unsigned.canonicalPayload()) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false
        val event = unsigned.copy(signature=signature)
        state.approvals[record.deviceId]=record
        state.events["${record.deviceId}/${record.generation}"]=event
        blobs.writeAtomically(STORE_KEY,encode(state))
    }

    fun pendingRevocations(limit: Int): List<DeviceRevocationEvent> = synchronized(lock) {
        if (limit !in 1..MAX_EVENTS) return emptyList()
        (readState() ?: return emptyList()).events.values.filter { !it.acknowledgedRecipients.containsAll(it.requiredRecipients) }.take(limit)
    }

    fun acknowledgeRevocation(deviceId: String, generation: Long, peerId: String): Boolean = synchronized(lock) {
        val state=readState() ?: return false; val id="$deviceId/$generation"; val event=state.events[id] ?: return false
        if (peerId !in event.requiredRecipients) return false
        state.events[id]=event.copy(acknowledgedRecipients=event.acknowledgedRecipients+peerId)
        blobs.writeAtomically(STORE_KEY,encode(state))
    }

    private fun valid(r: DeviceApproval): Boolean = RoadmapPrimitives.isIdentifier(r.deviceId,64) && RoadmapPrimitives.isSha256(r.keyFingerprint) && r.generation > 0 &&
        when(r.state) { DeviceTrustState.PENDING -> r.approvedAt == null && r.revokedAt == null; DeviceTrustState.APPROVED -> r.approvedAt != null && r.revokedAt == null; DeviceTrustState.REVOKED -> r.approvedAt != null && r.revokedAt != null }

    private fun readState(): State? {
        val raw=blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC && i.readInt()==VERSION)
            val aCount=i.readInt(); require(aCount in 0..MAX_DEVICES); val approvals=linkedMapOf<String,DeviceApproval>()
            repeat(aCount) {
                val id=readText(i,64); val fp=readText(i,64); val state=DeviceTrustState.entries[i.readInt()]
                val approved=readNullableLong(i); val revoked=readNullableLong(i); val gen=i.readLong()
                val record=DeviceApproval(id,fp,state,approved,revoked,gen); require(valid(record) && approvals.put(id,record)==null)
            }
            val eCount=i.readInt(); require(eCount in 0..MAX_EVENTS); val events=linkedMapOf<String,DeviceRevocationEvent>()
            repeat(eCount) {
                val id=readText(i,64); val fp=readText(i,64); val gen=i.readLong(); val created=i.readLong()
                val rc=i.readInt(); require(rc in 1..MAX_RECIPIENTS); val recipients=List(rc){readText(i,64)}.toSet(); require(recipients.size==rc && recipients.all { RoadmapPrimitives.isIdentifier(it,64) })
                val sig=readBlob(i,MAX_SIGNATURE); val ac=i.readInt(); require(ac in 0..rc); val ack=List(ac){readText(i,64)}.toSet(); require(ack.size==ac && recipients.containsAll(ack))
                val event=DeviceRevocationEvent(id,fp,gen,created,recipients,sig,ack); require(RoadmapPrimitives.isIdentifier(id,64) && RoadmapPrimitives.isSha256(fp) && gen>0 && created>0 && sig.isNotEmpty())
                require(events.put("$id/$gen",event)==null)
            }
            require(i.available()==0); State(approvals,events)
        }.getOrNull()
    }

    private fun encode(s: State): ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeInt(VERSION); d.writeInt(s.approvals.size)
            s.approvals.toSortedMap().values.forEach { r ->
                RoadmapPrimitives.writeLengthPrefixed(d,r.deviceId.toByteArray(),64); RoadmapPrimitives.writeLengthPrefixed(d,r.keyFingerprint.toByteArray(),64)
                d.writeInt(r.state.ordinal); writeNullableLong(d,r.approvedAt); writeNullableLong(d,r.revokedAt); d.writeLong(r.generation)
            }
            d.writeInt(s.events.size); s.events.toSortedMap().values.forEach { e ->
                RoadmapPrimitives.writeLengthPrefixed(d,e.deviceId.toByteArray(),64); RoadmapPrimitives.writeLengthPrefixed(d,e.keyFingerprint.toByteArray(),64)
                d.writeLong(e.generation); d.writeLong(e.createdAt); d.writeInt(e.requiredRecipients.size)
                e.requiredRecipients.sorted().forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),64) }
                RoadmapPrimitives.writeLengthPrefixed(d,e.signature,MAX_SIGNATURE); d.writeInt(e.acknowledgedRecipients.size)
                e.acknowledgedRecipients.sorted().forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),64) }
            }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt(); require(n in 1..max && n<=i.available()); return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    private fun readBlob(i:DataInputStream,max:Int):ByteArray { val n=i.readInt(); require(n in 1..max && n<=i.available()); return ByteArray(n).also(i::readFully) }
    private fun writeNullableLong(d:DataOutputStream,v:Long?) { d.writeBoolean(v!=null); if(v!=null)d.writeLong(v) }
    private fun readNullableLong(i:DataInputStream):Long? = if(i.readBoolean()) i.readLong() else null
    companion object { private const val STORE_KEY="device-trust-state"; private const val MAGIC=0x4D4E4454; private const val VERSION=1; private const val MAX_DEVICES=2048; private const val MAX_EVENTS=4096; private const val MAX_RECIPIENTS=256; private const val MAX_SIGNATURE=128 }
}
