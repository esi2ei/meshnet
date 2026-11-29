package com.meshnet.app.roadmap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Group-scoped append-only journal. The Android adapter supplies encrypted blob persistence. */
class SignedGroupPolicyJournal(
    private val persistence: AtomicBlobPersistence,
    private val expectedGroupId: String? = null,
    private val key: String = "signed_group_policy_journal_v1",
    private val maxEntries: Int = 512,
    private val maxBytes: Int = 3 * 1024 * 1024
) {
    private val lock = Any()

    init {
        require(key.matches(Regex("[A-Za-z0-9_-]{1,96}")))
        require(expectedGroupId == null || RoadmapPrimitives.isSha256(expectedGroupId))
        require(maxEntries in 1..4096 && maxBytes in 4096..4 * 1024 * 1024)
    }

    /** Exact duplicate is an idempotent success; conflicting command-ID reuse is rejected. */
    fun append(command: SignedGroupPolicyCommand): Boolean = synchronized(lock) {
        if (expectedGroupId != null && command.groupId != expectedGroupId) return@synchronized false
        if (!command.verifySignature(command.actorId, command.groupId)) return@synchronized false
        val encoded = command.encode()
        val current = readEncodedLocked() ?: return@synchronized false
        val existing = decodeRows(current) ?: return@synchronized false
        val duplicate = existing.firstOrNull { it.commandId == command.commandId }
        if (duplicate != null) return@synchronized duplicate.encode().contentEquals(encoded)
        if (existing.size >= maxEntries) return@synchronized false
        val next = existing + command
        val committed = encodeRows(next) ?: return@synchronized false
        if (committed.size > maxBytes) return@synchronized false
        persistence.writeAtomically(key, committed)
    }

    fun entries(): List<SignedGroupPolicyCommand>? = synchronized(lock) {
        val current = readEncodedLocked() ?: return@synchronized if (persistence.exists(key)) null else emptyList()
        decodeRows(current)
    }

    private fun readEncodedLocked(): ByteArray? {
        if (!persistence.exists(key)) return ByteArray(0)
        return persistence.read(key)
    }

    private fun encodeRows(rows: List<SignedGroupPolicyCommand>): ByteArray? = runCatching {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { d ->
            d.writeInt(MAGIC)
            d.writeShort(VERSION)
            d.writeInt(rows.size)
            rows.forEach { RoadmapPrimitives.writeLengthPrefixed(d, it.encode(), MAX_RECORD_BYTES) }
        }
        output.toByteArray().takeIf { it.size <= maxBytes }
    }.getOrNull()

    private fun decodeRows(bytes: ByteArray): List<SignedGroupPolicyCommand>? = runCatching {
        if (bytes.isEmpty()) return@runCatching emptyList()
        require(bytes.size <= maxBytes)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        require(input.readInt() == MAGIC && input.readUnsignedShort() == VERSION)
        val count = input.readInt().also { require(it in 0..maxEntries) }
        val rows = List(count) {
            val size = input.readInt().also { require(it in 1..MAX_RECORD_BYTES && it <= input.available()) }
            val record = ByteArray(size).also(input::readFully)
            val command = SignedGroupPolicyCommand.decode(record) ?: error("Corrupt policy journal record")
            require(command.verifySignature(command.actorId, command.groupId)) { "Invalid signature in policy journal" }
            require(expectedGroupId == null || command.groupId == expectedGroupId) { "Cross-group policy journal record" }
            command
        }
        require(rows.map { it.commandId }.distinct().size == rows.size && input.available() == 0)
        rows
    }.getOrNull()

    companion object {
        private const val MAGIC = 0x4D4E474A
        private const val VERSION = 1
        private const val MAX_RECORD_BYTES = 16 * 1024
    }
}
