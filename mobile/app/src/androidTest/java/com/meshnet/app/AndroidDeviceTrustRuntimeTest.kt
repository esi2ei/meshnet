package com.meshnet.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.meshnet.app.roadmap.FileAtomicBlobPersistence
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class AndroidDeviceTrustRuntimeTest {
    @Test
    fun ownerApprovalIsEncryptedLocallyAndCacheIsClearedAfterAuthoritativeRemoval() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val directory = File(context.cacheDir, "device-trust-${UUID.randomUUID()}")
        val owner = MeshDeviceIdentity.generateEphemeral()
        val member = MeshDeviceIdentity.generateEphemeral()
        val runtime = AndroidDeviceTrustRuntime(
            groupId = "a".repeat(64),
            ownerIdentity = owner,
            blobs = FileAtomicBlobPersistence(directory)
        )
        try {
            assertFalse(runtime.recordOwnerApprovedMember(member.nodeId, member.publicKey, false))
            assertTrue(runtime.recordOwnerApprovedMember(member.nodeId, member.publicKey, true))
            assertTrue(runtime.isApprovedMember(member.nodeId, member.publicKey))
            assertTrue(runtime.forgetAfterControlPlaneRemoval(member.nodeId, true))
            assertFalse(runtime.isApprovedMember(member.nodeId, member.publicKey))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun ownerApprovalDoesNotAcceptAKeyBoundToAnotherDeviceId() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val directory = File(context.cacheDir, "device-trust-${UUID.randomUUID()}")
        val owner = MeshDeviceIdentity.generateEphemeral()
        val member = MeshDeviceIdentity.generateEphemeral()
        val runtime = AndroidDeviceTrustRuntime(
            groupId = "b".repeat(64),
            ownerIdentity = owner,
            blobs = FileAtomicBlobPersistence(directory)
        )
        try {
            assertFalse(runtime.recordOwnerApprovedMember("not-${member.nodeId}", member.publicKey, true))
        } finally {
            directory.deleteRecursively()
        }
    }
}
