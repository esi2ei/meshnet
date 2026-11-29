package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class DatabaseCorruptionAndRestoreTest {
    @Test fun unavailableKeystoreKeyFailsClosed() {
        val key = KeystoreBackedDatabaseKey(null)
        assertNull(key.requireKey("meshnet-membership-db"))
    }
}
