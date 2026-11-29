package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class RevocationAfterReconnectTest {
    @Test fun newerRevocationSupersedesOlderVersion() {
        val rows = linkedMapOf<String, Long>()
        val fake = object : RevocationPersistence {
            override fun insertIfNewer(record: FileRevocation): Boolean { val old=rows[record.fileId] ?: 0; if(record.version<=old)return false; rows[record.fileId]=record.version; return true }
            override fun pending(limit: Int)=emptyList<FileRevocation>()
            override fun pendingForRecipient(peerId: String, limit: Int)=emptyList<FileRevocation>()
            override fun markAcknowledged(fileId: String, version: Long, peerId: String)=true
        }
        val queue = DurableRevocationQueue(fake, FileRevocationVerifier { true })
        val recipients = setOf("peer")
        assertTrue(queue.enqueue(FileRevocation("file", "owner", "a".repeat(64), 2, 1, recipients, byteArrayOf(1))))
        assertFalse(queue.enqueue(FileRevocation("file", "owner", "a".repeat(64), 1, 2, recipients, byteArrayOf(1))))
    }
}
