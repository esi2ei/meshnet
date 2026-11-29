package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class V7TransferChunkTransportTest {
    @Test fun outOfOrderChunksReassembleAndAuthenticateTheWholePayload() {
        val now = System.currentTimeMillis()
        val bytes = ByteArray(9_000) { (it * 31).toByte() }
        val chunks = requireNotNull(V7TransferChunker.encode(V7TransferKind.GROUP_PACKET, bytes))
        assertTrue(chunks.all { it.toByteArray().size <= 120 })
        val assembler = V7TransferAssembler { now }
        var completed: CompletedV7Transfer? = null
        chunks.reversed().forEach { chunk ->
            val result = assembler.accept("origin_01", chunk)
            if (result is V7ChunkResult.Complete) completed = result.transfer
        }
        assertNotNull(completed)
        assertEquals(V7TransferKind.GROUP_PACKET, completed?.kind)
        assertArrayEquals(bytes, completed?.bytes)
        assertEquals(0, assembler.pendingAssemblyCount())
    }

    @Test fun identicalDuplicateIsIdempotentButConflictingDuplicatePoisonsAssembly() {
        val bytes = ByteArray(256) { it.toByte() }
        val chunks = requireNotNull(V7TransferChunker.encode(V7TransferKind.RECEIPT, bytes))
        assertTrue(chunks.size > 1)
        val assembler = V7TransferAssembler()
        assertTrue(assembler.accept("origin_01", chunks[0]) is V7ChunkResult.Pending)
        assertTrue(assembler.accept("origin_01", chunks[0]) is V7ChunkResult.Pending)
        val fields = chunks[0].split('|').toMutableList()
        fields[5] = if (fields[5][0] == 'A') "B" + fields[5].drop(1) else "A" + fields[5].drop(1)
        assertTrue(assembler.accept("origin_01", fields.joinToString("|")) is V7ChunkResult.Rejected)
        assertEquals(0, assembler.pendingAssemblyCount())
    }

    @Test fun sameTransferIdFromDifferentOriginsCannotMixChunks() {
        val bytes = ByteArray(512) { (it * 7).toByte() }
        val chunks = requireNotNull(V7TransferChunker.encode(V7TransferKind.RECEIPT, bytes))
        val assembler = V7TransferAssembler()
        assertTrue(assembler.accept("origin_01", chunks[0]) is V7ChunkResult.Pending)
        var last: V7ChunkResult = V7ChunkResult.Pending
        chunks.drop(1).forEach { last = assembler.accept("origin_02", it) }
        assertFalse(last is V7ChunkResult.Complete)
        assertEquals(2, assembler.pendingAssemblyCount())
    }

    @Test fun malformedChunksAndAssemblyExpiryAreBounded() {
        var now = System.currentTimeMillis()
        val bytes = ByteArray(512) { 3 }
        val chunks = requireNotNull(V7TransferChunker.encode(V7TransferKind.RECEIPT, bytes))
        val assembler = V7TransferAssembler { now }
        assertTrue(assembler.accept("origin_01", "~V7C1|R|bad|0|1|AAAA") is V7ChunkResult.Rejected)
        assertTrue(assembler.accept("origin_01", chunks[0]) is V7ChunkResult.Pending)
        now += 121_000
        assertTrue(assembler.accept("origin_01", "~V7C1|R|bad|0|1|AAAA") is V7ChunkResult.Rejected)
        assertEquals(1, assembler.pendingAssemblyCount()) // v7 assemblies use a 10-minute idle TTL.
        now += 10L * 60L * 1000L + 1L
        assertTrue(assembler.accept("origin_01", "~V7C1|R|bad|0|1|AAAA") is V7ChunkResult.Rejected)
        assertEquals(0, assembler.pendingAssemblyCount())
    }
}
