package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Receiver message body, signed snapshot and replay marker share one atomic durable record. */
class FileGroupInboundStore(
    private val blobs: AtomicBlobPersistence,
    private val atRestCipher: AuthenticatedBlobCipher,
    private val maxMessages: Int = 24
) : GroupReceiveCommitter {
    private data class Row(
        val groupId: String, val origin: String, val messageId: String, val snapshotDigest: String,
        val frameDigest: String, val createdAt: Long, val expiresAt: Long, val encryptedBody: ByteArray,
        val snapshot: ImmutableGroupSnapshot
    )
    private val lock = Any()

    override fun commitMessageAndReplay(frame: ProtocolV7Frame, snapshot: ImmutableGroupSnapshot, plaintext: ByteArray): InboundCommitOutcome = synchronized(lock) {
        if (!frame.validate() || frame.groupId != snapshot.groupId || frame.messageId != snapshot.messageId ||
            frame.origin != snapshot.senderId || frame.deviceKey != snapshot.senderPublicKey || frame.snapshotDigest != snapshot.digest ||
            RoadmapPrimitives.sha256(plaintext) != frame.payloadHash ||
            frame.expiresAt <= System.currentTimeMillis() || plaintext.isEmpty()) return InboundCommitOutcome.FAILED
        val rows=decode() ?: if (!blobs.exists(STORE_KEY)) linkedMapOf() else return InboundCommitOutcome.FAILED
        val key=key(frame.groupId,frame.origin,frame.messageId)
        val frameDigest=RoadmapPrimitives.sha256(frame.signatureTranscript()+frame.signature)
        val old=rows[key]
        if (old!=null) return if (old.frameDigest==frameDigest && old.snapshotDigest==snapshot.digest) InboundCommitOutcome.DUPLICATE else InboundCommitOutcome.FAILED
        if (rows.size>=maxMessages.coerceIn(1,MAX_MESSAGES)) return InboundCommitOutcome.FAILED
        val aad=aad(frame.groupId,frame.origin,frame.messageId,snapshot.digest,frameDigest,frame.createdAt,frame.expiresAt)
        val encrypted=runCatching { atRestCipher.encrypt(plaintext,aad) }.getOrNull() ?: return InboundCommitOutcome.FAILED
        rows[key]=Row(frame.groupId,frame.origin,frame.messageId,snapshot.digest,frameDigest,frame.createdAt,frame.expiresAt,encrypted,snapshot)
        if (runCatching { blobs.writeAtomically(STORE_KEY,encode(rows)) }.getOrDefault(false)) InboundCommitOutcome.COMMITTED else InboundCommitOutcome.FAILED
    }

    fun load(groupId: String, messageId: String): ImmutableGroupSnapshot? = synchronized(lock) {
        if (!RoadmapPrimitives.isSha256(groupId) || !RoadmapPrimitives.isIdentifier(messageId,64)) return null
        val rows=decode() ?: return null
        rows.values.singleOrNull { it.groupId==groupId && it.messageId==messageId }?.snapshot
    }

    fun readBody(groupId: String, messageId: String): ByteArray? = synchronized(lock) {
        val row=(decode() ?: return null).values.singleOrNull { it.groupId==groupId && it.messageId==messageId } ?: return null
        runCatching { atRestCipher.decrypt(row.encryptedBody,aad(row.groupId,row.origin,row.messageId,row.snapshotDigest,row.frameDigest,row.createdAt,row.expiresAt)) }.getOrNull()
    }

    private fun decode(): LinkedHashMap<String,Row>? {
        val raw=blobs.read(STORE_KEY) ?: return null
        return runCatching {
            val i=DataInputStream(ByteArrayInputStream(raw)); require(i.readInt()==MAGIC && i.readInt()==VERSION)
            val count=i.readInt(); require(count in 0..MAX_MESSAGES); val rows=linkedMapOf<String,Row>()
            repeat(count) {
                val group=readText(i,64); val origin=readText(i,64); val message=readText(i,64); val snapshotDigest=readText(i,64); val frameDigest=readText(i,64)
                val created=i.readLong(); val expires=i.readLong(); val encrypted=readBlob(i,MAX_ENCRYPTED_BODY)
                val sender=readText(i,64); val senderKey=readText(i,512); val generation=i.readLong(); val snapshotCreated=i.readLong(); val signature=readBlob(i,128)
                val n=i.readInt(); require(n in 1..MAX_RECIPIENTS); val recipients=List(n) { MembershipMember(readText(i,64),readText(i,512),i.readLong()) }
                require(recipients.map { it.memberId }.distinct().size==recipients.size && sender !in recipients.map { it.memberId })
                val snapshot=ImmutableGroupSnapshot(message,group,sender,senderKey,generation,snapshotCreated,snapshotDigest,recipients,signature)
                val row=Row(group,origin,message,snapshotDigest,frameDigest,created,expires,encrypted,snapshot)
                require(RoadmapPrimitives.isSha256(group)&&RoadmapPrimitives.isIdentifier(origin,64)&&RoadmapPrimitives.isIdentifier(message,64)&&RoadmapPrimitives.isSha256(snapshotDigest)&&RoadmapPrimitives.isSha256(frameDigest)&&created>0&&expires>created&&encrypted.isNotEmpty())
                require(snapshot.groupId==group && snapshot.senderId==origin && snapshot.messageId==message && snapshot.digest==snapshotDigest)
                require(snapshot.verifyDigestOnly() && rows.put(key(group,origin,message),row)==null)
            }
            require(i.available()==0); rows
        }.getOrNull()
    }

    private fun encode(rows:Map<String,Row>):ByteArray {
        val out=ByteArrayOutputStream(); DataOutputStream(out).use { d ->
            d.writeInt(MAGIC);d.writeInt(VERSION);d.writeInt(rows.size)
            rows.toSortedMap().values.forEach { r ->
                listOf(r.groupId,r.origin,r.messageId,r.snapshotDigest,r.frameDigest).forEach { RoadmapPrimitives.writeLengthPrefixed(d,it.toByteArray(),64) }
                d.writeLong(r.createdAt);d.writeLong(r.expiresAt);RoadmapPrimitives.writeLengthPrefixed(d,r.encryptedBody,MAX_ENCRYPTED_BODY)
                val s=r.snapshot
                RoadmapPrimitives.writeLengthPrefixed(d,s.senderId.toByteArray(),64);RoadmapPrimitives.writeLengthPrefixed(d,s.senderPublicKey.toByteArray(),512)
                d.writeLong(s.generation);d.writeLong(s.createdAt);RoadmapPrimitives.writeLengthPrefixed(d,s.signature,128)
                d.writeInt(s.recipients.size);s.recipients.sortedBy { it.memberId }.forEach { member ->
                    RoadmapPrimitives.writeLengthPrefixed(d,member.memberId.toByteArray(),64);RoadmapPrimitives.writeLengthPrefixed(d,member.publicKey.toByteArray(),512);d.writeLong(member.joinedAt)
                }
            }
        }; return out.toByteArray()
    }
    private fun readText(i:DataInputStream,max:Int):String { val n=i.readInt();require(n in 1..max&&n<=i.available());return ByteArray(n).also(i::readFully).toString(Charsets.UTF_8) }
    private fun readBlob(i:DataInputStream,max:Int):ByteArray { val n=i.readInt();require(n in 1..max&&n<=i.available());return ByteArray(n).also(i::readFully) }
    private fun key(group:String,origin:String,message:String)="$group/$origin/$message"
    private fun aad(group:String,origin:String,message:String,snapshot:String,frameDigest:String,createdAt:Long,expiresAt:Long)="meshnet-inbox-v7\u0000$group\u0000$origin\u0000$message\u0000$snapshot\u0000$frameDigest\u0000$createdAt\u0000$expiresAt".toByteArray()
    private fun ImmutableGroupSnapshot.verifyDigestOnly() = RoadmapPrimitives.sha256(canonicalPayload()+signature)==digest
    companion object { private const val STORE_KEY="group-inbound-v7";private const val MAGIC=0x4D4E494E;private const val VERSION=1;private const val MAX_MESSAGES=24;private const val MAX_RECIPIENTS=512;private const val MAX_ENCRYPTED_BODY=48*1024+64 }
}
