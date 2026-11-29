package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class ReceiptPersistenceOrderingTest {
    @Test fun receiptIsPersistedBeforeTransportSend() {
        val order = mutableListOf<String>()
        val pending = linkedMapOf<String,ReceiptDispatchRecord>()
        val outbox = object : ReceiptDispatchOutbox {
            override fun enqueueIfAbsent(record: ReceiptDispatchRecord): ReceiptDispatchRecord? { order += "persist"; return pending.getOrPut(record.receiptId){record} }
            override fun pending(limit: Int) = pending.values.filter { it.sentAt==null }.take(limit)
            override fun markSent(receiptId: String, sentAt: Long): Boolean { order += "mark-sent"; val r=pending[receiptId] ?: return false; pending[receiptId]=r.copy(sentAt=sentAt); return true }
        }
        val transport = PerMemberReceiptTransport(
            ReceiptSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },
            outbox,
            ReceiptSender { _, encoded -> order += "send"; encoded.isNotEmpty() }
        )
        assertTrue(transport.createAndSend("sender", "a".repeat(64), "message", "b".repeat(64), "member", "P".repeat(90), "DELIVERED", 10))
        assertEquals(listOf("persist", "send", "mark-sent"), order)
    }

    @Test fun failedSendRemainsQueuedForReconnectRetry() {
        val dir=java.nio.file.Files.createTempDirectory("meshnet-receipt-outbox").toFile()
        try {
            val outbox=FileReceiptDispatchOutbox(FileAtomicBlobPersistence(dir))
            var attempt=0
            val transport=PerMemberReceiptTransport(
                ReceiptSigner { _, payload -> RoadmapPrimitives.sha256(payload).toByteArray() },
                outbox,
                ReceiptSender { _, bytes -> attempt++; attempt > 1 && bytes.isNotEmpty() }
            )
            assertFalse(transport.createAndSend("sender","a".repeat(64),"message","b".repeat(64),"member","P".repeat(90),"DELIVERED",10))
            assertEquals(1,outbox.pending(10).size)
            assertEquals(1,transport.retryPending(10))
            assertTrue(outbox.pending(10).isEmpty())
            assertTrue(transport.createAndSend("sender","a".repeat(64),"message","b".repeat(64),"member","P".repeat(90),"DELIVERED",20))
            assertTrue(outbox.pending(10).isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
