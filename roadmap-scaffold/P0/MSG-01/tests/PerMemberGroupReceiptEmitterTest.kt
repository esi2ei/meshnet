package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class PerMemberGroupReceiptEmitterTest {
    @Test fun receiptDestinationAndKeyComeFromAuthenticatedSnapshotIdentity() {
        val memberKey="M".repeat(90); val senderKey="S".repeat(90); val now=1_000_000L
        val projection=MembershipProjection("a".repeat(64),1,true,false,now,listOf(MembershipMember("sender",senderKey,now),MembershipMember("member",memberKey,now)))
        val snapshot=GroupSnapshotProvider(GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },{now}).create("message_3","sender",projection)!!
        val frame=ProtocolV7Frame("message_3",snapshot.groupId,"sender",senderKey,snapshot.digest,"b".repeat(64),now,now+60_000,ByteArray(12),ByteArray(32),7,listOf("sender","member"),ByteArray(70))
        var destination=""
        val outbox=object : ReceiptDispatchOutbox {
            var record:ReceiptDispatchRecord?=null
            override fun enqueueIfAbsent(record:ReceiptDispatchRecord):ReceiptDispatchRecord? { this.record=record; return record }
            override fun pending(limit:Int)=listOfNotNull(record)
            override fun markSent(receiptId:String,sentAt:Long)=true
        }
        val transport=PerMemberReceiptTransport(ReceiptSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },outbox,ReceiptSender { to,bytes -> destination=to; bytes.isNotEmpty() })
        val emitter=PerMemberGroupReceiptEmitter(LocalReceiptIdentityProvider { LocalReceiptIdentity("member",memberKey) },transport,{now})
        assertTrue(emitter.persistAndSend(frame,snapshot,"member"))
        assertEquals("sender",destination)
        assertFalse(PerMemberGroupReceiptEmitter(LocalReceiptIdentityProvider { LocalReceiptIdentity("member","X".repeat(90)) },transport,{now}).persistAndSend(frame,snapshot,"member"))
    }
}
