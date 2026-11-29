package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileRevocationPersistenceTest {
    @Test fun queuedRevocationAndPeerAcknowledgementsSurviveStoreRecreation() {
        val dir=Files.createTempDirectory("meshnet-file-revocation").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val first=FileRevocationPersistence(blobs)
            val record=FileRevocation("file_1","owner","a".repeat(64),3,100,setOf("peer-a","peer-b"),byteArrayOf(1,2,3))
            assertTrue(first.insertIfNewer(record))
            assertTrue(FileRevocationPersistence(blobs).pending(10).isNotEmpty())
            assertEquals(1, FileRevocationPersistence(blobs).pendingForRecipient("peer-a", 10).size)
            assertEquals(1, FileRevocationPersistence(blobs).pendingForRecipient("peer-b", 10).size)
            assertTrue(FileRevocationPersistence(blobs).markAcknowledged("file_1",3,"peer-a"))
            assertEquals(1,FileRevocationPersistence(blobs).pending(10).size)
            assertTrue(FileRevocationPersistence(blobs).pendingForRecipient("peer-a", 10).isEmpty())
            assertEquals(1, FileRevocationPersistence(blobs).pendingForRecipient("peer-b", 10).size)
            assertTrue(FileRevocationPersistence(blobs).markAcknowledged("file_1",3,"peer-b"))
            assertTrue(FileRevocationPersistence(blobs).pending(10).isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun refusesNewRowsAfterConfiguredCapacityWithoutCorruptingExistingQueue() {
        val dir=Files.createTempDirectory("meshnet-file-revocation-cap").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val store=FileRevocationPersistence(blobs, maxRows=1)
            val first=FileRevocation("file_1","owner","a".repeat(64),1,100,setOf("peer-a"),byteArrayOf(1))
            val second=FileRevocation("file_2","owner","b".repeat(64),1,101,setOf("peer-b"),byteArrayOf(2))
            assertTrue(store.insertIfNewer(first))
            assertFalse(store.insertIfNewer(second))
            assertEquals(1, store.pending(1).size)
            assertTrue(store.markAcknowledged("file_1",1,"peer-a"))
            assertTrue(store.pending(1).isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun exactGenerationRetryPreservesAcknowledgementsAndRejectsEquivocation() {
        val dir=Files.createTempDirectory("meshnet-file-revocation-retry").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val store=FileRevocationPersistence(blobs)
            val record=FileRevocation("file_retry","owner","c".repeat(64),4,200,setOf("peer-a","peer-b"),byteArrayOf(9,8,7))
            assertTrue(store.insertIfNewer(record))
            assertTrue(store.markAcknowledged("file_retry",4,"peer-a"))
            assertEquals(record.signature.toList(), store.find("file_retry")?.signature?.toList())
            assertTrue(FileRevocationPersistence(blobs).insertIfNewer(record.copy(signature = record.signature.copyOf())))
            assertTrue(FileRevocationPersistence(blobs).pendingForRecipient("peer-a",10).isEmpty())
            assertEquals(1,FileRevocationPersistence(blobs).pendingForRecipient("peer-b",10).size)
            assertFalse(FileRevocationPersistence(blobs).insertIfNewer(record.copy(signature = byteArrayOf(1,1,1))))
            assertFalse(FileRevocationPersistence(blobs).insertIfNewer(record.copy(requiredRecipients = setOf("peer-a"))))
        } finally { dir.deleteRecursively() }
    }
    @Test fun multipleGenerationsForOneFileKeepIndependentRecipientRetries() {
        val dir=Files.createTempDirectory("meshnet-file-revocation-generations").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val store=FileRevocationPersistence(blobs)
            val first=FileRevocation("file_multi","owner","d".repeat(64),1,100,setOf("peer-a","peer-b"),byteArrayOf(1))
            val second=FileRevocation("file_multi","owner","d".repeat(64),2,200,setOf("peer-b","peer-c"),byteArrayOf(2))
            assertTrue(store.insertIfNewer(first))
            assertTrue(store.markAcknowledged("file_multi",1,"peer-b"))
            assertTrue(store.insertIfNewer(second))
            assertEquals(2L, store.find("file_multi")?.version)
            assertEquals(listOf(1L), store.pendingForRecipient("peer-a",10).map { it.version })
            assertEquals(listOf(2L), store.pendingForRecipient("peer-b",10).map { it.version })
            assertEquals(listOf(2L), store.pendingForRecipient("peer-c",10).map { it.version })
            assertTrue(store.markSuperseded("file_multi",1,"peer-a"))
            assertTrue(store.pendingForRecipient("peer-a",10).isEmpty())
            assertFalse(store.markAcknowledged("file_multi",1,"peer-a"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun newerGenerationCompactsOnlyCompletedOldRowsAndRetainsHighWaterMark() {
        val dir=Files.createTempDirectory("meshnet-file-revocation-compaction").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val store=FileRevocationPersistence(blobs)
            val one=FileRevocation("file_compact","owner","e".repeat(64),1,100,setOf("peer-a"),byteArrayOf(1))
            val two=FileRevocation("file_compact","owner","e".repeat(64),2,200,setOf("peer-a"),byteArrayOf(2))
            val three=FileRevocation("file_compact","owner","e".repeat(64),3,300,setOf("peer-a"),byteArrayOf(3))
            assertTrue(store.insertIfNewer(one))
            assertTrue(store.markAcknowledged("file_compact",1,"peer-a"))
            assertTrue(store.insertIfNewer(two))
            assertTrue(store.markAcknowledged("file_compact",2,"peer-a"))
            assertTrue(store.insertIfNewer(three))
            assertEquals(3L, store.find("file_compact")?.version)
            assertTrue(store.pending(10).single().version == 3L)
            assertFalse(store.insertIfNewer(two))
            val restored=FileRevocationPersistence(blobs)
            assertEquals(3L, restored.find("file_compact")?.version)
        } finally { dir.deleteRecursively() }
    }

}
