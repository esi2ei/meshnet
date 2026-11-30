package com.meshnet.app

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

class MeshOfflineLibraryTest {
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var root:File
    private lateinit var storageRoot:File
    private lateinit var source:File
    private lateinit var library:MeshOfflineLibrary
    private val groupId = "1".repeat(64)

    @Before fun setUp(){
        storageRoot=File(context.filesDir,"meshnet-library").apply { deleteRecursively() }
        root=groupRoot(groupId)
        source=File(context.cacheDir,"mesh-library-test.txt").apply{writeText("offline mesh content")}
        library=MeshOfflineLibrary(context, groupId)
    }
    @After fun tearDown(){storageRoot.deleteRecursively();source.delete()}

    private fun groupRoot(id:String):File {
        val digest=MessageDigest.getInstance("SHA-256")
            .digest("meshnet-offline-library:$id".toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(storageRoot,"groups/$digest")
    }

    @Test fun publishingIsExplicitAndProducesStableContentAddress(){
        assertTrue(library.items().isEmpty())
        val item=library.publish(Uri.fromFile(source))
        val expected=MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString(""){"%02x".format(it)}
        assertEquals(expected,item.id);assertTrue(item.local)
        assertArrayEquals(source.readBytes(),library.localFile(item.id)!!.readBytes())
    }
    @Test fun remoteAdvertisementIsBoundedAndExpires(){
        val id="a".repeat(64)
        val now = System.currentTimeMillis()
        assertTrue(library.observeRemote("node_remote",id,100,"manual.pdf",now))
        assertEquals("node_remote",library.remoteItem(id)!!.origin)
        assertFalse(runCatching{library.observeRemote("invalid node","b".repeat(64),100,"bad.pdf")}.isSuccess)
        assertTrue(library.items(now + 8L*24L*60L*60L*1000L).isEmpty())
    }
    @Test fun remoteAdvertisementCanOnlyBeRevokedByItsAuthenticatedOrigin(){
        val id = "f".repeat(64)
        assertTrue(library.observeRemote("node_owner", id, 64, "shared.txt"))

        assertFalse(library.removeRemote("node_other", id))
        assertNotNull(library.remoteItem(id))

        assertTrue(library.removeRemote("node_owner", id))
        assertNull(library.remoteItem(id))
        assertFalse(library.removeRemote("node_owner", id))
    }

    @Test fun removingLocalContentDeletesOnlyTheLocalPublishedCopy(){
        val item = library.publish(Uri.fromFile(source))
        assertTrue(library.removeLocal(item.id))
        assertNull(library.localFile(item.id))
        assertTrue(library.items().none { it.id == item.id })
        assertFalse(library.removeLocal(item.id))
    }

    @Test fun localRevocationSurvivesRestartAndIsAvailableForReplay() {
        val owner = "node_owner"
        val item = library.publish(Uri.fromFile(source), owner)

        assertTrue(library.removeLocal(item.id, owner))
        assertNull(library.localFile(item.id))

        val restarted = MeshOfflineLibrary(context, groupId)
        val tombstone = restarted.localRevocations(owner).single()
        assertEquals(item.id, tombstone.id)
        assertEquals(item.revision, tombstone.revision)
        assertTrue(tombstone.revokedAt > 0L)
    }

    @Test fun republishingLocalContentCreatesNewRevisionAndClearsItsOldTombstone() {
        val owner = "node_owner"
        val first = library.publish(Uri.fromFile(source), owner)
        assertTrue(library.removeLocal(first.id, owner))
        assertEquals(1, library.localRevocations(owner).size)

        val republished = library.publish(Uri.fromFile(source), owner)
        assertEquals(first.id, republished.id)
        assertFalse(first.revision == republished.revision)
        assertTrue(library.localRevocations(owner).none { it.id == first.id })
    }

    @Test fun republishingAnExistingPrivateItemDoesNotDowngradeItsVisibility() {
        val owner = "node_private_owner"
        val publicItem = library.publish(Uri.fromFile(source), owner)
        val privateItem = library.markPrivate(publicItem.id, owner)

        val republished = library.publish(Uri.fromFile(source), owner)

        assertTrue(privateItem.isPrivate)
        assertTrue(republished.isPrivate)
        assertEquals(owner, republished.ownerId)
        assertEquals(privateItem.revision, republished.revision)
    }

    @Test fun versionedRevocationCannotDeleteARepublishedGeneration() {
        val owner = "node_owner"
        val id = "b".repeat(64)
        val firstRevision = "a".repeat(32)
        val secondRevision = "c".repeat(32)
        val revokedAt = System.currentTimeMillis()

        assertTrue(library.observeRemoteVersioned(owner, id, 64, "shared.txt", firstRevision))
        assertTrue(library.recordRemoteRevocation(owner, id, firstRevision, revokedAt))
        assertNull(library.remoteItem(id))

        assertTrue(library.observeRemoteVersioned(owner, id, 64, "shared.txt", secondRevision))
        assertFalse(library.recordRemoteRevocation(owner, id, firstRevision, revokedAt + 1L))
        assertEquals(secondRevision, library.remoteItem(id)!!.revision)
    }

    @Test fun legacyAdvertisementsCannotResurrectARevokedGenerationButNewRevisionCan() {
        val owner = "node_owner"
        val id = "d".repeat(64)
        assertTrue(library.observeRemote(owner, id, 64, "shared.txt"))
        assertTrue(library.removeRemote(owner, id))
        assertFalse(library.observeRemote(owner, id, 64, "shared.txt"))
        assertTrue(library.observeRemoteVersioned(owner, id, 64, "shared.txt", "e".repeat(32)))
    }

    @Test fun remoteVersionedRevocationSurvivesRestartAndSuppressesStaleAdvertisement() {
        val owner = "node_owner"
        val id = "f".repeat(64)
        val revision = "1".repeat(32)
        assertTrue(library.observeRemoteVersioned(owner, id, 64, "shared.txt", revision))
        assertTrue(library.recordRemoteRevocation(owner, id, revision, System.currentTimeMillis()))

        val restarted = MeshOfflineLibrary(context, groupId)
        assertNull(restarted.remoteItem(id))
        assertFalse(restarted.observeRemoteVersioned(owner, id, 64, "shared.txt", revision))
    }


    @Test fun staleVersionedAdvertisementIsIgnoredWithoutThrowing() {
        val id = "9".repeat(64)
        val stale = System.currentTimeMillis() - 8L * 24L * 60L * 60L * 1000L
        assertFalse(library.observeRemoteVersioned("node_stale", id, 64, "stale.txt", "a".repeat(32), stale))
        assertNull(library.remoteItem(id))
    }

    @Test fun groupNamespacesDoNotShareCataloguesOrBlobs() {
        val otherGroupId = "2".repeat(64)
        val item = library.publish(Uri.fromFile(source), "node_owner")
        val otherGroup = MeshOfflineLibrary(context, otherGroupId)

        assertNull(otherGroup.localFile(item.id))
        assertTrue(otherGroup.items().isEmpty())
        assertTrue(otherGroup.observeRemote("node_owner", item.id, item.size, item.name))
        assertNotNull(otherGroup.remoteItem(item.id))
        assertNull(library.remoteItem(item.id))
    }

    @Test fun forgettingCredentialsClearsAllGroupNamespaces() {
        val otherGroup = MeshOfflineLibrary(context, "2".repeat(64))
        library.publish(Uri.fromFile(source), "node_owner")
        otherGroup.observeRemote("node_remote", "a".repeat(64), 64, "remote.txt")

        MeshOfflineLibrary.clearAllNamespaces(context)
        val clean = MeshOfflineLibrary(context, groupId)
        assertTrue(clean.items().isEmpty())
        assertFalse(groupRoot("2".repeat(64)).exists())
    }


    @Test fun startupIndexRepairFailureKeepsVerifiedRecoveredEntriesAvailable() {
        val id = "7".repeat(64)
        assertTrue(library.observeRemote("node_recovered", id, 64, "recovered.txt"))

        val recovered = MeshOfflineLibrary(context, groupId, beforePersist = {
            throw IOException("injected startup index repair failure")
        })

        assertEquals("node_recovered", recovered.remoteItem(id)?.origin)
        assertTrue(recovered.items().any { it.id == id })
    }

    @Test fun failedCatalogueCommitRollsBackMemoryAndRemovesUnindexedPublishedBlob() {
        val failCommit = AtomicBoolean(false)
        val failingLibrary = MeshOfflineLibrary(context, groupId, beforePersist = {
            if (failCommit.get()) throw IOException("injected catalogue write failure")
        })
        failCommit.set(true)
        val expectedId = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
            .joinToString("") { "%02x".format(it) }

        assertThrows(IOException::class.java) {
            failingLibrary.publish(Uri.fromFile(source), "node_owner")
        }

        assertTrue(failingLibrary.items().isEmpty())
        assertNull(failingLibrary.localFile(expectedId))
        assertFalse(File(root, "$expectedId.blob").exists())
    }

    @Test fun failedPendingStateCommitRestoresThePreviousCatalogueState() {
        val id = "8".repeat(64)
        assertTrue(library.observeRemote("node_remote", id, 64, "remote.txt"))
        val failCommit = AtomicBoolean(false)
        val failingLibrary = MeshOfflineLibrary(context, groupId, beforePersist = {
            if (failCommit.get()) throw IOException("injected catalogue write failure")
        })
        assertNotNull(failingLibrary.remoteItem(id))
        failCommit.set(true)

        assertThrows(IOException::class.java) { failingLibrary.markPending(id) }

        val restored = failingLibrary.items().single { it.id == id }
        assertFalse(restored.pending)
    }


    @Test fun failedDownloadPromotionRestoresRemotePendingStateAndRemovesBlob() {
        val id = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
            .joinToString("") { "%02x".format(it) }
        assertTrue(library.observeRemote("node_provider", id, source.length(), "download.txt"))
        assertTrue(library.markPending(id))

        val failCommit = AtomicBoolean(false)
        val failingLibrary = MeshOfflineLibrary(context, groupId, beforePersist = {
            if (failCommit.get()) throw IOException("injected catalogue write failure")
        })
        failCommit.set(true)
        assertThrows(IOException::class.java) { failingLibrary.completeDownload(id, source) }

        val restored = failingLibrary.items().single { it.id == id }
        assertFalse(restored.local)
        assertTrue(restored.pending)
        assertEquals("node_provider", restored.origin)
        assertNull(failingLibrary.localFile(id))
        assertFalse(File(root, "$id.blob").exists())
    }

    @Test fun downloadedContentIsOnlyPromotedAfterRequestedDigestMatches(){
        val item=library.publish(Uri.fromFile(source))
        root.deleteRecursively();library=MeshOfflineLibrary(context, groupId)
        assertTrue(library.observeRemote("node_remote",item.id,item.size,item.name))
        assertTrue(library.markPending(item.id))
        val bad=File(context.cacheDir,"mesh-library-bad.txt").apply{writeText("tampered")}
        assertFalse(library.completeDownload(item.id,bad));bad.delete()
        assertTrue(library.markPending(item.id));assertTrue(library.completeDownload(item.id,source))
        assertTrue(library.localFile(item.id)!!.isFile);assertNull(library.remoteItem(item.id))
    }
    @Test fun catalogueAndPendingDownloadsSurviveRecreation(){
        val item=library.publish(Uri.fromFile(source));val remote="c".repeat(64)
        assertTrue(library.observeRemote("node_remote",remote,120,"guide.txt"));assertTrue(library.markPending(remote))
        val restarted=MeshOfflineLibrary(context, groupId)
        assertNotNull(restarted.localFile(item.id));assertEquals("node_remote",restarted.remoteItem(remote)!!.origin)
        assertTrue(restarted.toJson().getJSONObject(1).getBoolean("pending"))
    }
    @Test fun publishReplacesCorruptBlobAtTheExpectedContentAddress() {
        val expected = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
            .joinToString("") { "%02x".format(it) }
        File(root, "$expected.blob").writeText("corrupted prior file")

        val item = library.publish(Uri.fromFile(source))

        assertEquals(expected, item.id)
        assertArrayEquals(source.readBytes(), library.localFile(item.id)!!.readBytes())
    }

    @Test fun malformedRemoteCatalogueEntryDoesNotHideLaterValidEntries() {
        val validId = "d".repeat(64)
        val now = System.currentTimeMillis()
        val catalogue = org.json.JSONObject()
            .put("local", org.json.JSONArray())
            .put("remote", org.json.JSONArray()
                .put(org.json.JSONObject()
                    .put("id", "invalid")
                    .put("origin", "bad origin")
                    .put("size", 0)
                    .put("createdAt", now))
                .put(org.json.JSONObject()
                    .put("id", validId)
                    .put("origin", "node_valid")
                    .put("size", 64)
                    .put("name", "valid.txt")
                    .put("createdAt", now)))
            .put("pending", org.json.JSONArray())
        File(root, "catalog.json").writeText(catalogue.toString())

        val recovered = MeshOfflineLibrary(context, groupId)

        assertEquals("node_valid", recovered.remoteItem(validId)!!.origin)
        assertEquals(1, recovered.items().size)
    }

    @Test fun staleAndFarFutureRemoteAdvertisementsAreRejected() {
        val id = "e".repeat(64)
        val now = System.currentTimeMillis()
        assertFalse(library.observeRemote("node_stale", id, 64, "stale.txt", now - 8L * 24L * 60L * 60L * 1000L))
        assertFalse(library.items().any { it.id == id })
        assertThrows(IllegalArgumentException::class.java) {
            library.observeRemote("node_future", id, 64, "future.txt", now + 60L * 60L * 1000L)
        }
        assertFalse(library.items().any { it.id == id })
    }

    @Test fun corruptedExistingBlobIsRemovedAndSameContentCanBePublishedAgain() {
        val first = library.publish(Uri.fromFile(source))
        library.localFile(first.id)!!.writeText("tampered bytes")

        assertNull(library.localFile(first.id))
        val repaired = library.publish(Uri.fromFile(source))

        assertEquals(first.id, repaired.id)
        assertArrayEquals(source.readBytes(), library.localFile(repaired.id)!!.readBytes())
    }

    @Test fun recoveryEnforcesLocalItemCountAndDeletesUnindexedBlobs() {
        val entries = org.json.JSONArray()
        var overflowId: String? = null
        val now = System.currentTimeMillis()
        repeat(MeshOfflineLibrary.MAX_LOCAL_ITEMS + 1) { index ->
            val bytes = byteArrayOf(index.toByte())
            val id = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            File(root, "$id.blob").writeBytes(bytes)
            entries.put(org.json.JSONObject()
                .put("id", id)
                .put("name", "item-$index.bin")
                .put("size", bytes.size)
                .put("createdAt", now))
            if (index == MeshOfflineLibrary.MAX_LOCAL_ITEMS) overflowId = id
        }
        File(root, "catalog.json").writeText(org.json.JSONObject()
            .put("local", entries)
            .put("remote", org.json.JSONArray())
            .put("pending", org.json.JSONArray())
            .toString())

        val recovered = MeshOfflineLibrary(context, groupId)

        assertEquals(MeshOfflineLibrary.MAX_LOCAL_ITEMS, recovered.items().count { it.local })
        assertFalse(File(root, "$overflowId.blob").exists())
    }

    @Test fun localLibraryEnforcesPerItemSizeLimit(){
        val oversized=File(context.cacheDir,"mesh-library-oversized.bin")
        oversized.writeBytes(ByteArray(MeshOfflineLibrary.MAX_FILE_BYTES+1))
        try{assertThrows(IllegalArgumentException::class.java){library.publish(Uri.fromFile(oversized))}}
        finally{oversized.delete()}
    }
}
