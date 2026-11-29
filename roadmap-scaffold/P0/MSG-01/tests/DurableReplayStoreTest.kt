package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class DurableReplayStoreTest {
    @Test fun replayKeySurvivesReconstructionAndRejectsSecondCommit() {
        val dir=Files.createTempDirectory("meshnet-replay").toFile()
        try {
            val blobs=FileAtomicBlobPersistence(dir)
            val key=ReplayKey("a".repeat(64),"origin","message","b".repeat(64))
            assertTrue(FileDurableReplayStore(blobs) { 100L }.insertIfAbsent(key,"c".repeat(64),1000))
            assertFalse(FileDurableReplayStore(blobs) { 100L }.insertIfAbsent(key,"c".repeat(64),1000))
            assertFalse(FileDurableReplayStore(blobs) { 100L }.insertIfAbsent(key,"d".repeat(64),1000))
        } finally { dir.deleteRecursively() }
    }
}
