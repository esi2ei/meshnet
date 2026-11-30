package com.meshnet.app

import android.content.Context

/**
 * Test-only adapter shim for the standalone JVM identity/signature protocol check.
 * Production database evidence inspection is implemented by the Android MeshQueueStore.
 */
internal class MeshQueueStore {
    companion object {
        @JvmStatic
        fun hasPersistedIdentityEvidence(context: Context): Boolean = false
    }
}
