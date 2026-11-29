package com.meshnet.app.roadmap

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Small atomic blob store for bounded metadata records. Keys cannot contain path separators. */
class FileAtomicBlobPersistence(private val directory: File, private val maxBytes: Int = 2 * 1024 * 1024) : AtomicBlobPersistence {
    override fun read(key: String): ByteArray? = runCatching {
        require(safeKey(key))
        val file = File(directory, "$key.blob")
        if (!file.isFile || file.length() !in 1..maxBytes.toLong()) return null
        file.readBytes().takeIf { it.size <= maxBytes }
    }.getOrNull()

    override fun writeAtomically(key: String, value: ByteArray): Boolean = runCatching {
        require(safeKey(key) && value.isNotEmpty() && value.size <= maxBytes)
        if (!directory.exists() && !directory.mkdirs()) return false
        val target = File(directory, "$key.blob").toPath()
        val temp = File(directory, ".$key.${UUID.randomUUID()}.tmp").toPath()
        try {
            FileOutputStream(temp.toFile()).use { stream -> stream.write(value); stream.fd.sync() }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } finally { Files.deleteIfExists(temp) }
    }.getOrDefault(false)

    override fun exists(key: String): Boolean = runCatching { safeKey(key) && File(directory, "$key.blob").isFile }.getOrDefault(false)

    override fun delete(key: String): Boolean = runCatching {
        require(safeKey(key)); Files.deleteIfExists(File(directory, "$key.blob").toPath()); true
    }.getOrDefault(false)

    private fun safeKey(key: String) = key.matches(Regex("[A-Za-z0-9_-]{1,96}"))
}
