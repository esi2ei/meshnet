package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class FileGrantVersioningTest {
    @Test fun allocatesAcrossAllRecipientsNotOnlyTheTargetRecipient() {
        assertEquals(8L, FileGrantVersioning.nextVersion(2L, listOf(1L, 7L)))
        assertEquals(9L, FileGrantVersioning.nextVersion(8L, listOf(3L, 7L)))
    }

    @Test fun firstGrantStartsAtOneAndRejectsInvalidOrOverflowedHistory() {
        assertEquals(1L, FileGrantVersioning.nextVersion(null, emptyList()))
        assertNull(FileGrantVersioning.nextVersion(-1L, emptyList()))
        assertNull(FileGrantVersioning.nextVersion(null, listOf(1L, -2L)))
        assertNull(FileGrantVersioning.nextVersion(Long.MAX_VALUE, emptyList()))
    }
}
