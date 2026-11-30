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

    fun read(recordId: String): String? = synchronized(PROCESS_LOCK) {
        snapshot().optString(recordId, null)
    }

    fun write(recordId: String, value: String) = writeBatch(mapOf(recordId to value))

    fun delete(recordId: String) = writeBatch(emptyMap(), setOf(recordId))

    /** Remove every E2EE account, ratchet, Megolm key, cursor, inbox and encrypted outbox record. */
    fun clearAll() = synchronized(PROCESS_LOCK) {
        vault.clearAll()
        Unit
    }

    fun writeBatch(values: Map<String, String>, removals: Set<String> = emptySet()) = synchronized(PROCESS_LOCK) {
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
        const val STATE_RECORD = "meshnet-cryptographic-state-v1"
        const val MAX_STATE_BYTES = 7 * 1024 * 1024
        val PROCESS_LOCK = Any()
    }
}
