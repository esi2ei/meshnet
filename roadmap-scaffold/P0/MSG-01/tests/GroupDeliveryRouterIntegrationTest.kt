package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import javax.crypto.KeyGenerator

class GroupDeliveryRouterIntegrationTest {
    @Test fun signedSnapshotMemberIsPersistedBeforeReceiptAndDuplicateDoesNotReemit() {
        val dir=Files.createTempDirectory("meshnet-router-commit").toFile()
        try {
            val now=System.currentTimeMillis(); val group="a".repeat(64); val senderKey="S".repeat(90); val memberKey="M".repeat(90)
            val body="authenticated inbound message".toByteArray()
            val projection=MembershipProjection(group,1,true,false,now,listOf(MembershipMember("sender",senderKey,now),MembershipMember("member",memberKey,now)))
            val snapshot=GroupSnapshotProvider(GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },{now}).create("message_2","sender",projection)!!
            val frame=ProtocolV7Frame("message_2",group,"sender",senderKey,snapshot.digest,RoadmapPrimitives.sha256(body),now,now+60_000,
                ByteArray(12){it.toByte()},ByteArray(32){7},7,listOf("sender","member"),ByteArray(70){9})
            val keyGen=KeyGenerator.getInstance("AES"); keyGen.init(256)
            val store=FileGroupInboundStore(FileAtomicBlobPersistence(dir),AesGcmAuthenticatedBlobCipher(keyGen.generateKey()))
            var receiptCalls=0
            var failFirstReceipt=true
            val router=GroupDeliveryRouterIntegration(
                V7OriginVerifier { true },
                V7PayloadDecryptor { body },
                GroupSnapshotSignatureVerifier { _,_,_,payload,signature -> RoadmapPrimitives.constantTimeEquals(RoadmapPrimitives.sha256(payload).toByteArray(),signature) },
                store,
                GroupReceiptEmitter { _,_,_ ->
                    receiptCalls++
                    val persisted=store.readBody(group,"message_2")?.contentEquals(body)==true
                    if (failFirstReceipt) { failFirstReceipt=false; false } else persisted
                }
            )
            assertEquals(GroupDeliveryRouterIntegration.Result.REJECTED,router.receive(frame,snapshot,group,"outsider","X".repeat(90)))
            assertNull(store.readBody(group,"message_2"))
            assertEquals(GroupDeliveryRouterIntegration.Result.RECEIPT_FAILED,router.receive(frame,snapshot,group,"member",memberKey))
            assertArrayEquals(body,store.readBody(group,"message_2"))
            // Re-delivery is a duplicate, but it retries the receipt lost after the durable message commit.
            assertEquals(GroupDeliveryRouterIntegration.Result.DUPLICATE,router.receive(frame,snapshot,group,"member",memberKey))
            assertEquals(2,receiptCalls)
        } finally { dir.deleteRecursively() }
    }
}
