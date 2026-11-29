package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileReceiptDispatchOutboxTest {
    @Test fun pendingSignedReceiptSurvivesProcessRestartAndSentIdIsIdempotent() {
        val dir=Files.createTempDirectory("meshnet-dispatch-outbox").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val group="a".repeat(64); val message="message_1"; val member="member"; val type="DELIVERED"; val snapshot="b".repeat(64)
            val id=RoadmapPrimitives.sha256("meshnet-receipt-id-v7|$group|$message|$member|$type|$snapshot".toByteArray()).take(48)
            val record=ReceiptDispatchRecord(id,group,message,snapshot,member,"sender",type,"c".repeat(64),byteArrayOf(1,2,3),100)
            val first=FileReceiptDispatchOutbox(blobs) { 200 }
            assertEquals(record,first.enqueueIfAbsent(record))
            val reopened=FileReceiptDispatchOutbox(blobs) { 200 }
            val loaded=reopened.pending(5).single()
            assertEquals(record.receiptId,loaded.receiptId)
            assertEquals(record.groupId,loaded.groupId)
            assertArrayEquals(record.encoded,loaded.encoded)
            assertTrue(reopened.markSent(id,101))
            assertTrue(FileReceiptDispatchOutbox(blobs) { 200 }.pending(5).isEmpty())
            val retry=reopened.enqueueIfAbsent(record.copy(createdAt=200,encoded=byteArrayOf(9)))
            assertEquals(101L,retry?.sentAt)
        } finally { dir.deleteRecursively() }
    }
}
