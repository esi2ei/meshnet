package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

class UnauthorizedPrivateFileAccessTest {
    private val now = 10_000L
    private val fileId = "a".repeat(64)
    private val groupId = "b".repeat(64)
    private val ownerId = "c".repeat(64)
    private val recipientId = "d".repeat(64)
    private val fingerprint = "e".repeat(64)

    private fun testSignature(payload: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(payload)

    private fun grant(
        version: Long = 1,
        revoked: Boolean = false,
        expiresAt: Long = now + 5_000,
        signature: ByteArray? = null,
        permissions: Set<FilePermission> = setOf(FilePermission.READ, FilePermission.DOWNLOAD)
    ): FileAccessGrant {
        val unsigned = FileAccessGrant(
            fileId, groupId, ownerId, recipientId, fingerprint, permissions,
            now - 100, expiresAt, version, revoked, byteArrayOf(0)
        )
        return unsigned.copy(signature = signature?.copyOf() ?: testSignature(unsigned.canonicalPayload()))
    }

    private fun policy(accept: Boolean = true) = PrivateFileAuthorization(
        FileAccessGrantVerifier { signer, payload, signature ->
            signer == ownerId && payload.isNotEmpty() && signature.contentEquals(testSignature(payload)) && accept
        }, RoadmapClock { now }
    )

    @Test fun exactOwnerGroupRecipientAndDeviceKeyAreRequired() {
        val policy = policy()
        val grant = grant()
        assertTrue(policy.authorize(grant, fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant, fileId, "f".repeat(64), ownerId, recipientId, fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant, fileId, groupId, "f".repeat(64), recipientId, fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant, fileId, groupId, ownerId, "f".repeat(64), fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant, fileId, groupId, ownerId, recipientId, "f".repeat(64), FilePermission.READ))
    }

    @Test fun expiryRevocationAndUnlistedPermissionAreDenied() {
        val policy = policy()
        assertFalse(policy.authorize(grant(expiresAt = now), fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant(revoked = true), fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.READ))
        assertFalse(policy.authorize(grant(), fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.FORWARD))
    }

    @Test fun malformedOrForgedGrantFailsClosed() {
        val policy = policy()
        val malformed = grant().copy(fileId = "../outside")
        assertFalse(policy.verifyGrant(malformed))
        assertFalse(policy.verifyGrant(grant(signature = ByteArray(0))))
        val valid = grant()
        assertFalse(policy.verifyGrant(valid.copy(groupId = "f".repeat(64))))
        assertFalse(policy(accept = false).verifyGrant(grant()))
    }

    @Test fun ownerSignedGrantIsPersistedAcrossRecreationAndRevocationSupersedesIt() {
        val directory = Files.createTempDirectory("meshnet-private-grants").toFile()
        try {
            val blobs = FileAtomicBlobPersistence(directory)
            val authorization = policy()
            val first = PrivateFileGrantRepository(
                FilePrivateFileGrantPersistence(blobs, groupId), authorization
            )
            val original = grant()
            assertTrue(first.install(original))
            // Caller mutation cannot rewrite the already-persisted signature or permissions.
            original.signature[0] = 99
            assertTrue(first.authorize(fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.READ))

            val restarted = PrivateFileGrantRepository(
                FilePrivateFileGrantPersistence(blobs, groupId), authorization
            )
            assertTrue(restarted.authorize(fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.DOWNLOAD))
            assertFalse(restarted.install(grant(version = 1, revoked = true)))
            assertTrue(restarted.install(grant(version = 2, revoked = true)))
            assertFalse(restarted.authorize(fileId, groupId, ownerId, recipientId, fingerprint, FilePermission.READ))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun staleGroupAndCorruptedGrantStoreCannotAuthorize() {
        val directory = Files.createTempDirectory("meshnet-private-grants-corrupt").toFile()
        try {
            val blobs = FileAtomicBlobPersistence(directory)
            val store = FilePrivateFileGrantPersistence(blobs, groupId)
            assertFalse(store.putIfNewer(grant().copy(groupId = "f".repeat(64))))
            assertTrue(blobs.writeAtomically("private-file-grants-$groupId", byteArrayOf(1, 2, 3)))
            assertNull(store.get(fileId, ownerId, recipientId))
            assertFalse(store.putIfNewer(grant()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun grantStoreEnforcesCapacityAndMonotonicVersions() {
        val directory = Files.createTempDirectory("meshnet-private-grants-cap").toFile()
        try {
            val store = FilePrivateFileGrantPersistence(FileAtomicBlobPersistence(directory), groupId, maxEntries = 1)
            val sharedBlobs = FileAtomicBlobPersistence(directory)
            val isolatedOtherGroup = "f".repeat(64)
            val otherStore = FilePrivateFileGrantPersistence(sharedBlobs, isolatedOtherGroup)
            assertTrue(store.putIfNewer(grant()))
            val otherUnsigned = grant().copy(groupId = isolatedOtherGroup)
            val otherGrant = otherUnsigned.copy(signature = testSignature(otherUnsigned.canonicalPayload()))
            assertTrue(otherStore.putIfNewer(otherGrant))
            assertNotNull(store.get(fileId, ownerId, recipientId))
            assertNotNull(otherStore.get(fileId, ownerId, recipientId))
            assertFalse(store.putIfNewer(grant(version = 1, revoked = true)))
            assertFalse(store.putIfNewer(grant().copy(fileId = "f".repeat(64))))
            assertTrue(store.putIfNewer(grant(version = 2, revoked = true)))
        } finally {
            directory.deleteRecursively()
        }
    }
}
