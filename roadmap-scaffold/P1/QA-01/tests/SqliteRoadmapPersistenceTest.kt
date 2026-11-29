package com.meshnet.app.roadmap

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.meshnet.app.MeshQueueStore
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SqliteRoadmapPersistenceTest {
    private lateinit var context: Context
    private lateinit var queue: MeshQueueStore
    private lateinit var cipher: AuthenticatedBlobCipher
    private val groupA = RoadmapPrimitives.sha256("group-a".toByteArray())
    private val groupB = RoadmapPrimitives.sha256("group-b".toByteArray())

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("meshnet-outbox.db")
        queue = MeshQueueStore(context)
        cipher = AesGcmAuthenticatedBlobCipher(SecretKeySpec(ByteArray(32) { (it + 3).toByte() }, "AES"))
    }

    @After fun tearDown() {
        queue.close()
        context.deleteDatabase("meshnet-outbox.db")
    }

    @Test fun blobRoundTripsAcrossStoreReopenAndIsEncryptedInSqlite() {
        val first = SqliteRoadmapBlobPersistence(queue, groupA, cipher)
        val plaintext = "signed-receipt-outbox-secret-state".toByteArray()
        assertTrue(first.writeAtomically("receipt-outbox", plaintext))
        assertTrue(first.exists("receipt-outbox"))
        val namespace = RoadmapPrimitives.sha256("meshnet-roadmap-namespace-v1\u0000$groupA".toByteArray())
        val raw = queue.readRoadmapBlob(namespace, "receipt-outbox")
        assertNotNull(raw)
        assertFalse(raw!!.contentEquals(plaintext))

        queue.close()
        queue = MeshQueueStore(context)
        val reopened = SqliteRoadmapBlobPersistence(queue, groupA, cipher)
        assertArrayEquals(plaintext, reopened.read("receipt-outbox"))
    }

    @Test fun blobsAreNamespacedByGroupAndClearOnlyTheRequestedNamespace() {
        val a = SqliteRoadmapBlobPersistence(queue, groupA, cipher)
        val b = SqliteRoadmapBlobPersistence(queue, groupB, cipher)
        assertTrue(a.writeAtomically("state", byteArrayOf(1, 2, 3)))
        assertTrue(b.writeAtomically("state", byteArrayOf(4, 5, 6)))
        assertArrayEquals(byteArrayOf(1, 2, 3), a.read("state"))
        assertArrayEquals(byteArrayOf(4, 5, 6), b.read("state"))
        assertTrue(a.clearNamespace())
        assertFalse(a.exists("state"))
        assertTrue(b.exists("state"))
    }

    @Test fun corruptedCiphertextIsPresentButCannotBeReadAsFirstRunState() {
        val blobs = SqliteRoadmapBlobPersistence(queue, groupA, cipher)
        assertTrue(blobs.writeAtomically("replay-state", byteArrayOf(9, 8, 7)))
        val namespace = RoadmapPrimitives.sha256("meshnet-roadmap-namespace-v1\u0000$groupA".toByteArray())
        queue.writableDatabase.update("roadmap_blobs", ContentValues().apply {
            put("value", byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0))
        }, "namespace = ? AND blob_key = ?", arrayOf(namespace, "replay-state"))
        assertTrue(blobs.exists("replay-state"))
        assertNull(blobs.read("replay-state"))
    }

    @Test fun credentialForgetClearsRoadmapAndV7OutboxTables() {
        val blobs = SqliteRoadmapBlobPersistence(queue, groupA, cipher)
        assertTrue(blobs.writeAtomically("state", byteArrayOf(1)))
        queue.clearAll()
        assertFalse(blobs.exists("state"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_outbox"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_recipients"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM v7_group_receipt_events"))
    }

    private fun scalar(sql: String): Int = queue.readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else -1 }
}
