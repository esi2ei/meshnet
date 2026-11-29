package com.meshnet.app.roadmap

/** Allocates one monotonic generation for the entire immutable file ID across all recipients. */
object FileGrantVersioning {
    fun nextVersion(previousRecipientVersion: Long?, allFileVersions: Collection<Long>): Long? {
        if (previousRecipientVersion != null && previousRecipientVersion < 0L) return null
        if (allFileVersions.any { it < 0L }) return null
        val highest = maxOf(previousRecipientVersion ?: 0L, allFileVersions.maxOrNull() ?: 0L)
        if (highest == Long.MAX_VALUE) return null
        return highest + 1L
    }
}
