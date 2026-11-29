package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import javax.crypto.KeyGenerator

class FileGroupInboundStoreTest {
    @Test fun messageSnapshotAndReplayMarkerCommitAtomicallyAndSurviveRestart() {
        val dir=Files.createTempDirectory("meshnet-inbound").toFile()
        try {
            val now=System.currentTimeMillis()
            val group="a".repeat(64); val key="K".repeat(90); val body="persist before receipt".toByteArray()
            val projection=MembershipProjection(group,1,true,false,now,listOf(MembershipMember("sender",key,now),MembershipMember("member", "M".repeat(90),now)))
            val snapshot=GroupSnapshotProvider(GroupSnapshotSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },{now}).create("message_1","sender",projection)!!
            val frame=ProtocolV7Frame("message_1",group,"sender",key,snapshot.digest,RoadmapPrimitives.sha256(body),now,now+60_000,
                ByteArray(12){it.toByte()},ByteArray(32){7},7,listOf("sender","member"),ByteArray(70){9})
            val blobs=FileAtomicBlobPersistence(dir)
            val kg=KeyGenerator.getInstance("AES"); kg.init(256)
            val cipher=AesGcmAuthenticatedBlobCipher(kg.generateKey())
            val first=FileGroupInboundStore(blobs,cipher)
            assertEquals(InboundCommitOutcome.COMMITTED,first.commitMessageAndReplay(frame,snapshot,body))
            assertArrayEquals(body,first.readBody(group,"message_1"))
            val reopened=FileGroupInboundStore(blobs,cipher)
            assertEquals(InboundCommitOutcome.DUPLICATE,reopened.commitMessageAndReplay(frame,snapshot,body))
            assertArrayEquals(body,reopened.readBody(group,"message_1"))
            assertEquals(snapshot.digest,reopened.load(group,"message_1")?.digest)
            assertEquals(InboundCommitOutcome.FAILED,reopened.commitMessageAndReplay(frame.copy(signature=ByteArray(70){8}),snapshot,body))
        } finally { dir.deleteRecursively() }
    }
}
