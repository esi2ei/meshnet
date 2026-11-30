package com.meshnet.app

import android.content.Context
import org.json.JSONObject

/**
 * Atomic encrypted state map. Olm account/session changes and their event cursor can be
 * committed in one AES-GCM/AtomicFile replacement, preventing replay/decryption loss if the
 * process dies between two independent writes. All coordinator instances share the process lock.
 */
internal class MeshE2eeStateStore(context: Context) {
    private val vault = MeshE2eeVault(context)
    private val lifecyclePreferences = context.applicationContext
        .getSharedPreferences(LIFECYCLE_PREFERENCES, Context.MODE_PRIVATE)
    // An instance can never become writable again after a later credential-forget operation,
    // even when a new explicit opt-in releases the fence for newly-created coordinators.
    private val lifecycleGeneration = lifecyclePreferences.getLong(KEY_GENERATION, 0L)

    fun read(recordId: String): String? = synchronized(PROCESS_LOCK) {
        if (lifecyclePreferences.getBoolean(KEY_FORGOTTEN, false) ||
            lifecyclePreferences.getLong(KEY_GENERATION, 0L) != lifecycleGeneration) return@synchronized null
        snapshot().optString(recordId, null)
    }

    fun write(recordId: String, value: String) = writeBatch(mapOf(recordId to value))

    fun delete(recordId: String) = writeBatch(emptyMap(), setOf(recordId))

    /**
     * Permanently fences stale/background coordinators before deleting all encrypted state.
     * The fence is released only by a new explicit E2EE opt-in. Every read/write uses the same
     * process lock, so a write already in progress completes before deletion and any later write
     * from an old executor is rejected instead of resurrecting forgotten key material.
     */
    fun clearAll() = synchronized(PROCESS_LOCK) {
        val nextGeneration = Math.addExact(
            lifecyclePreferences.getLong(KEY_GENERATION, 0L), 1L
        )
        check(lifecyclePreferences.edit()
            .putLong(KEY_GENERATION, nextGeneration)
            .putBoolean(KEY_FORGOTTEN, true)
            .commit()) {
            "Could not persist the E2EE state-removal fence"
        }
        vault.clearAll()
        Unit
    }

    /** Fail before network or cryptographic work when this coordinator belongs to a forgotten generation. */
    fun assertActive() = synchronized(PROCESS_LOCK) {
        check(!lifecyclePreferences.getBoolean(KEY_FORGOTTEN, false) &&
            lifecyclePreferences.getLong(KEY_GENERATION, 0L) == lifecycleGeneration) {
            "E2EE state was explicitly forgotten; only a new user opt-in may initialize a coordinator"
        }
    }

    /** Called only after a new explicit group-E2EE opt-in, never by passive service startup. */
    fun activateAfterExplicitOptIn() = synchronized(PROCESS_LOCK) {
        val currentGeneration = lifecyclePreferences.getLong(KEY_GENERATION, 0L)
        val forgotten = lifecyclePreferences.getBoolean(KEY_FORGOTTEN, false)
        check(currentGeneration == lifecycleGeneration) {
            "This E2EE coordinator belongs to an older, explicitly forgotten state generation"
        }
        // Repeated explicit opt-in for an already active group is harmless and must preserve
        // existing account/ratchet material. Only a forgotten generation requires an empty vault.
        if (!forgotten) return@synchronized
        check(!vault.hasPersistedStateArtifacts()) {
            "Encrypted E2EE state could not be fully removed; retry Forget before enabling a new group epoch"
        }
        check(lifecyclePreferences.edit().remove(KEY_FORGOTTEN).commit()) {
            "Could not activate E2EE state after explicit opt-in"
        }
        Unit
    }

    fun writeBatch(values: Map<String, String>, removals: Set<String> = emptySet()) = synchronized(PROCESS_LOCK) {
        check(!lifecyclePreferences.getBoolean(KEY_FORGOTTEN, false) &&
            lifecyclePreferences.getLong(KEY_GENERATION, 0L) == lifecycleGeneration) {
            "E2EE state was explicitly forgotten or superseded; create a new coordinator after explicit group opt-in"
        }
        require(values.keys.all(::validRecordId) && removals.all(::validRecordId))
        val next = JSONObject(snapshot().toString())
        removals.forEach { next.remove(it) }
        values.forEach { (key, value) -> next.put(key, value) }
        require(next.toString().toByteArray(Charsets.UTF_8).size <= MAX_STATE_BYTES) {
            "Encrypted E2EE state exceeds the local safety limit"
        }
        vault.write(STATE_RECORD, next.toString())
        Unit
    }

    private fun snapshot(): JSONObject =
        JSONObject(vault.read(STATE_RECORD) ?: "{}")

    private fun validRecordId(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9_.:-]{1,180}"))

    private companion object {
        const val LIFECYCLE_PREFERENCES = "meshnet-e2ee-vault-lifecycle-v1"
        const val KEY_FORGOTTEN = "explicitly_forgotten"
        const val KEY_GENERATION = "state_generation"
        const val STATE_RECORD = "meshnet-cryptographic-state-v1"
        const val MAX_STATE_BYTES = 7 * 1024 * 1024
        val PROCESS_LOCK = Any()
    }
}
