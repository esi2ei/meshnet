package com.meshnet.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded streaming file transfer with receiver-acknowledged windows and durable resume
 * checkpoints. Sender I/O is streaming; receiver file data is checkpointed in batches.
 */
class MeshFileTransfer(
    private val context: Context,
    private val sendMessage: (String) -> Boolean,
    private val onEvent: (String) -> Unit,
    private val canQueueBatch: (Int) -> Boolean = { true },
    private val onCompleted: (File) -> Unit = {},
    /** Directed transport used for requested library downloads; default is fail-closed. */
    private val sendMessageTo: (String, String) -> Boolean = { _, _ -> false },
    private val localNodeId: String? = null,
    /** Called at manifest, chunk, completion and read/export boundaries; unknown public transfers may pass. */
    private val authorizeIncoming: (origin: String?, digest: String, permission: String) -> Boolean = { _, _, _ -> true },
    /** Private transfers are authorized against the immutable plaintext content ID, not the envelope digest. */
    private val authorizePrivateIncoming: (origin: String?, fileId: String, permission: String) -> Boolean = { _, _, _ -> false },
    /** Converts a validated recipient envelope into plaintext only after the current READ/DOWNLOAD grant is checked. */
    private val decryptPrivateEnvelope: (fileId: String, origin: String?, envelope: ByteArray) -> ByteArray? = { _, _, _ -> null },
    /** Private transfers use a separate event channel so filenames never reach OS notifications. */
    private val onPrivateEvent: (String) -> Unit = onEvent
) {
    private fun reportEvent(message: String, privateContent: Boolean = false) {
        if (privateContent) onPrivateEvent(message) else onEvent(message)
    }
    private data class Incoming(
        val name: String,
        val size: Int,
        val chunks: Int,
        val digest: String,
        val file: File,
        val meta: File,
        val received: BitSet,
        var handle: RandomAccessFile?,
        val sourceNodeId: String? = null,
        val privateFileId: String? = null,
        var lastAckNext: Int = 0,
        var unackedChunks: Int = 0
    )

    private class SenderAck(val expectedOrigin: String?) {
        val lock = java.lang.Object()
        var hasAck = false
        var nextChunk = 0
    }

    private val incoming = ConcurrentHashMap<String, Incoming>()
    private val senderAcks = ConcurrentHashMap<String, SenderAck>()
    private val activeSends = ConcurrentHashMap.newKeySet<String>()
    private val activePrivateSends = ConcurrentHashMap.newKeySet<String>()
    private val activeSendThreads = ConcurrentHashMap<String, Thread>()
    private val activeTransferIdFiles = ConcurrentHashMap<String, File>()
    private val activeSendDestinations = ConcurrentHashMap<String, String>()
    private val root = File(context.filesDir, "meshnet-received").apply {
        mkdirs()
        listFiles()?.filter {
            (it.name.endsWith(".part") || it.name.endsWith(".meta") ||
                it.name.endsWith(".meta.tmp") || it.name.endsWith(".plain.tmp") ||
                it.name.endsWith(".cancelled") || it.name.endsWith(".cancelled.tmp")) &&
                System.currentTimeMillis() - it.lastModified() > PARTIAL_TTL_MS
        }?.forEach { it.delete() }
    }
    private val outgoingRoot = File(context.filesDir, "meshnet-outgoing").apply {
        mkdirs()
        listFiles()?.filter {
            it.name.endsWith(".id") &&
                System.currentTimeMillis() - it.lastModified() > OUTGOING_ID_TTL_MS
        }?.forEach { it.delete() }
    }

    init {
        require(localNodeId == null || localNodeId.matches(Regex("[A-Za-z0-9_-]{16,32}"))) {
            "Invalid local MeshNet node identity for file transfer"
        }
    }

    fun send(uri: Uri): Boolean = sendInternal(null, uri)

    /** Send a file to exactly one mesh node. This is routed unicast, not E2E confidentiality. */
    fun sendTo(destination: String, uri: Uri): Boolean {
        require(destination.matches(Regex("[A-Za-z0-9_-]{16,32}"))) { "Invalid file-transfer destination" }
        return sendInternal(destination, uri)
    }

    /**
     * Sends an already-encrypted recipient envelope. The receiver authorizes the transfer
     * against [fileId] (the plaintext SHA-256), decrypts it after full integrity verification,
     * and never publishes the envelope bytes as a received file.
     */
    fun sendPrivateTo(destination: String, fileId: String, uri: Uri, displayName: String): Boolean {
        require(destination.matches(Regex("[A-Za-z0-9_-]{16,32}"))) { "Invalid file-transfer destination" }
        require(fileId.matches(Regex("[a-f0-9]{64}"))) { "Invalid private-file content ID" }
        require(displayName.isNotBlank() && displayName.length <= 128) { "Invalid private-file display name" }
        // Do not let an internal caller label an arbitrary file as a private envelope.
        // The signed direct sender identity, envelope owner, immutable file hash and recipient
        // must agree before the first manifest is emitted.
        val encoded = readBounded(uri, MAX_FILE_BYTES) ?: return false
        val envelope = try {
            com.meshnet.app.roadmap.PrivateContentEnvelopeCodec.decode(encoded)
        } finally {
            encoded.fill(0)
        } ?: return false
        if (localNodeId == null || envelope.fileId != fileId ||
            envelope.ownerId != localNodeId || envelope.recipientId != destination
        ) {
            reportEvent("Private file send rejected: envelope owner, recipient or content ID does not match this transfer", privateContent = true)
            return false
        }
        return sendInternal(destination, uri, fileId, displayName)
    }

    private fun sendInternal(
        destination: String?, uri: Uri,
        privateFileId: String? = null,
        displayName: String? = null
    ): Boolean {
        val report: (String) -> Unit = { message -> reportEvent(message, privateFileId != null) }

        val name = compactName((displayName ?: queryName(uri)).replace(Regex("[^A-Za-z0-9._-]"), "_"))
            .let { if (it.isBlank() || it == "." || it == "..") "mesh-file.bin" else it }
        val inspected = inspect(uri)
        require(inspected.first in 1..MAX_FILE_BYTES.toLong()) {
            "File must be between 1 byte and 10 MiB"
        }
        val size = inspected.first.toInt()
        val digest = inspected.second
        val id = transferIdFor(digest, name, destination)
        if (!activeSends.add(id)) {
            report("File transfer $id is already active on this device")
            return false
        }
        if (privateFileId != null) activePrivateSends.add(id)
        val ackState = senderAcks.computeIfAbsent(id) { SenderAck(destination) }
        if (destination != null) activeSendDestinations[id] = destination
        activeSendThreads[id] = Thread.currentThread()
        try {
            val count = (size + CHUNK_BYTES - 1) / CHUNK_BYTES
            val startedAtNs = System.nanoTime()
            report("File transfer progress: $name · 0/$count chunks · 0% · 0/$size bytes · 0 B/s")
            val safeName = Base64.encodeToString(
                name.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            synchronized(ackState.lock) {
                ackState.hasAck = false
                ackState.nextChunk = 0
            }
            if (!canQueueBatch(1)) {
                report("File not started: the durable outbox has no room for its manifest")
                return false
            }
            val manifest = if (privateFileId == null) {
                "~F2M|$id|$size|$count|$digest|$safeName"
            } else {
                "~F2M|$id|$size|$count|$digest|$safeName|E2EE|$privateFileId"
            }
            if (!sendPayload(destination, manifest)) {
                report("File manifest could not be queued")
                return false
            }

            val initialCheckpoint = awaitCheckpoint(ackState, null, INITIAL_ACK_TIMEOUT_MS)
            if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
            if (initialCheckpoint == null) {
                report("File transfer $id paused: receiver checkpoint was not received; retry with the same file")
                return false
            }
            var next = initialCheckpoint.coerceIn(0, count)

            while (next < count) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
                val end = minOf(next + WINDOW_SIZE, count)
                val windowCount = end - next
                if (!waitForOutboxCapacity(windowCount)) {
                    report("File transfer $id paused at chunk $next/$count: outbox remained full")
                    return false
                }
                var ack: Int? = null
                var retry = 0
                while (ack == null && retry <= MAX_WINDOW_RETRIES) {
                    if (!sendWindow(destination, uri, id, size, count, next, end)) {
                        report("File transfer $id paused at chunk $next/$count: source changed or a chunk could not be queued")
                        return false
                    }
                    ack = awaitCheckpoint(ackState, next, ACK_TIMEOUT_MS)
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
                    if (ack == null) retry++
                }
                if (ack == null) {
                    report("File transfer $id paused at chunk $next/$count after $MAX_WINDOW_RETRIES retries; reselect the same file to resume")
                    return false
                }
                next = ack.coerceIn(next + 1, count)
                val acknowledgedBytes = minOf(size.toLong(), next.toLong() * CHUNK_BYTES)
                val elapsedMs = ((System.nanoTime() - startedAtNs) / 1_000_000L).coerceAtLeast(1L)
                val averageBytesPerSecond = acknowledgedBytes * 1_000L / elapsedMs
                val percentage = (acknowledgedBytes * 100L / size).toInt().coerceIn(0, 100)
                report(
                    "File transfer progress: $name · $next/$count chunks · $percentage% · " +
                        "$acknowledgedBytes/$size bytes · $averageBytesPerSecond B/s"
                )
            }

            val afterSend = inspect(uri)
            if (afterSend.first != inspected.first || afterSend.second != inspected.second) {
                report("File source changed while sending; receiver will reject the digest")
                return false
            }
            report("File transfer completed: $name ($size bytes, $count acknowledged chunks)")
            return true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            report("File transfer $id cancelled on this device")
            return false
        } finally {
            activeSends.remove(id)
            activePrivateSends.remove(id)
            activeSendThreads.remove(id, Thread.currentThread())
            activeTransferIdFiles.remove(id)
            activeSendDestinations.remove(id)
            senderAcks.remove(id, ackState)
        }
    }

    /** Cancel active local senders and ask group peers to discard their partial checkpoints. */
    fun cancelOutgoing(): Boolean {
        val active = activeSendThreads.entries.toList()
        if (active.isEmpty()) {
            onEvent("No outgoing file transfer is currently active")
            return false
        }
        val privateContent = active.any { (id, _) -> id in activePrivateSends }
        active.forEach { (id, thread) ->
            runCatching {
                val destination = activeSendDestinations[id]
                if (destination == null) sendMessage("~F2X|$id") else sendPayload(destination, "~F2X|$id")
            }
            activeTransferIdFiles.remove(id)?.let { mapping ->
                if (mapping.isFile && runCatching { mapping.readText().trim() == id }.getOrDefault(false)) {
                    mapping.delete()
                }
            }
            thread.interrupt()
        }
        reportEvent(
            "Cancellation requested for ${active.size} outgoing file transfer(s)",
            privateContent = privateContent
        )
        return true
    }

    /** Only files with a durable completion marker are exposed to the UI. */
    fun receivedFiles(): List<File> = completedRecords()
        .filter { (marker, _) -> completedRecordAuthorized(marker) }
        .map { it.second }
        .sortedByDescending { it.lastModified() }

    fun latestReceivedFile(): File? = receivedFiles().firstOrNull()

    fun latestVoiceNote(): File? = receivedFiles()
        .filter { it.extension.equals("m4a", ignoreCase = true) }
        .firstOrNull()
        ?.let { file -> runCatching { verifyCompletedFile(file.name) }.getOrNull() }

    fun exportReceivedFile(fileName: String, destination: Uri) {
        val source = verifyCompletedFile(fileName)
        val output = context.contentResolver.openOutputStream(destination, "w")
            ?: throw IllegalStateException("Unable to open the selected destination")
        output.use { target ->
            source.inputStream().buffered().use { input -> input.copyTo(target, IO_BUFFER_BYTES) }
        }
        val privateContent = completedRecords().firstOrNull { it.second == source }?.first?.let { marker ->
            runCatching { JSONObject(marker.readText()).optString("privateFileId").isNotBlank() }.getOrDefault(true)
        } ?: true
        reportEvent("Saved received file: ${source.name}", privateContent = privateContent)
    }

    @Synchronized
    fun accept(message: String): Boolean = accept(null, message)

    @Synchronized
    fun accept(origin: String?, message: String): Boolean {
        if (!message.startsWith("~F2")) return false
        if (origin != null && !origin.matches(Regex("[A-Za-z0-9_-]{16,32}"))) return true
        val fields = message.split('|')
        return when (fields.firstOrNull()) {
            "~F2M" -> receiveManifest(fields, origin)
            "~F2C" -> receiveChunk(fields, origin)
            "~F2A" -> receiveAck(fields, origin)
            "~F2X" -> cancelIncoming(fields, origin)
            else -> true
        }
    }

    private fun receiveManifest(fields: List<String>, origin: String?): Boolean {
        val privateFileId = when {
            fields.size == 6 -> null
            fields.size == 8 && fields[6] == "E2EE" -> fields[7]
            else -> return true
        }
        if (privateFileId != null && !privateFileId.matches(Regex("[a-f0-9]{64}"))) return true
        val report: (String) -> Unit = { message -> reportEvent(message, privateFileId != null) }
        val id = fields[1]
        if (!validTransferId(id)) return true
        val cancellationMarker = File(root, "$id.cancelled")
        if (cancellationMarker.exists()) {
            if (System.currentTimeMillis() - cancellationMarker.lastModified() <= PARTIAL_TTL_MS) {
                report("Ignored delayed manifest for cancelled transfer $id")
                return true
            }
            cancellationMarker.delete()
        }
        val size = fields[2].toIntOrNull() ?: return true
        val count = fields[3].toIntOrNull() ?: return true
        val digest = fields[4]
        if (size !in 1..MAX_FILE_BYTES || count !in 1..MAX_CHUNKS ||
            count != (size + CHUNK_BYTES - 1) / CHUNK_BYTES ||
            !digest.matches(Regex("[A-Za-z0-9_-]{43}"))
        ) return true
        if (!isAuthorizedTransfer(origin, digest, "READ", privateFileId) ||
            !isAuthorizedTransfer(origin, digest, "DOWNLOAD", privateFileId)) {
            report("Rejected private file manifest without a current owner grant and recipient approval")
            return true
        }

        val decodedName = try {
            String(Base64.decode(fields[5], Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (_: Exception) { "mesh-file.bin" }
        val name = compactName(decodedName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            .let { if (it.isBlank() || it == "." || it == "..") "mesh-file.bin" else it }

        incoming[id]?.let { existing ->
            if (existing.sourceNodeId != origin) {
                report("Rejected file manifest $id from a different sender than the active transfer")
                return true
            }
            if (existing.name == name && existing.size == size &&
                existing.chunks == count && existing.digest == digest && existing.privateFileId == privateFileId
            ) {
                if (existing.received.cardinality() == existing.chunks) {
                    finishIfComplete(id, existing)
                    if (incoming[id] === existing) {
                        existing.lastAckNext = (existing.chunks - 1).coerceAtLeast(0)
                        sendAck(id, existing.lastAckNext, existing.sourceNodeId)
                    }
                } else {
                    sendAck(id, existing.lastAckNext, existing.sourceNodeId)
                }
                return true
            }
            closeHandle(existing)
            incoming.remove(id)
        }

        val done = File(root, "$id.done")
        if (done.exists()) {
            val completed = runCatching { JSONObject(done.readText()) }.getOrNull()
            val destinationName = completed?.optString("destination").orEmpty()
            val completedFile = if (destinationName.isNotBlank() && File(destinationName).name == destinationName) {
                runCatching { File(root, destinationName).canonicalFile }.getOrNull()
            } else null
            val completedFileIsValid = completedFile != null &&
                completedFile.parentFile == root.canonicalFile &&
                completedFile.isFile &&
                completedFile.length() == completed?.optLong("size", -1L) &&
                runCatching { digestFile(completedFile) }.getOrNull() == completed?.optString("digest")
            if (completedFileIsValid) {
                val completedOrigin = completed?.optString("origin")?.takeIf { it.isNotBlank() }
                val sameTransfer = if (privateFileId != null) {
                    completed?.optInt("transferSize", -1) == size &&
                        completed.optString("transferDigest") == digest &&
                        completed.optString("privateFileId") == privateFileId &&
                        completed.optString("name") == name && completedOrigin == origin
                } else {
                    completed?.optInt("size") == size && completed.optString("digest") == digest &&
                        completed.optString("name") == name && completedOrigin == origin
                }
                if (sameTransfer) sendAck(id, count, origin)
                else report("Rejected manifest that conflicts with completed transfer ID $id")
                return true
            }
            // A marker is not proof of delivery if its file was removed or modified.
            done.delete()
        }
        if (recoverPendingCompletion(id, name, size, count, digest, origin, privateFileId)) return true

        val partial = File(root, "$id.part")
        val meta = File(root, "$id.meta")
        if (incoming.size >= MAX_ACTIVE && !incoming.containsKey(id)) return true

        try {
            val saved = if (partial.exists() && meta.exists()) runCatching {
                JSONObject(meta.readText())
            }.getOrNull() else null
            if (saved != null && saved.optString("origin").takeIf { it.isNotBlank() } != origin) {
                report("Rejected file manifest $id from a different sender than its saved checkpoint")
                return true
            }
            val savedPrivateFileId = saved?.optString("privateFileId")?.takeIf { it.isNotBlank() }
            val matches = saved != null && saved.optString("name") == name &&
                saved.optInt("size") == size && saved.optInt("chunks") == count &&
                saved.optString("digest") == digest && savedPrivateFileId == privateFileId &&
                saved.optString("origin").takeIf { it.isNotBlank() } == origin
            val bits = if (matches) restoreReceivedBits(saved!!, count) else {
                partial.delete()
                meta.delete()
                BitSet()
            }
            val handle = RandomAccessFile(partial, "rw")
            if (!matches || handle.length() != size.toLong()) {
                handle.setLength(size.toLong())
                bits.clear()
            }
            if (bits.nextSetBit(count) >= 0) bits.clear(count, bits.length())
            val state = Incoming(name, size, count, digest, partial, meta, bits, handle, origin, privateFileId)
            incoming[id] = state
            checkpoint(state)
            state.lastAckNext = nextContiguous(state)
            report(
                if (bits.cardinality() == 0) "Incoming file: $name ($size bytes)"
                else "Resuming file: $name (${bits.cardinality()}/$count chunks already stored)"
            )
            if (state.received.cardinality() == state.chunks) {
                finishIfComplete(id, state)
                if (incoming[id] === state) {
                    state.lastAckNext = (state.chunks - 1).coerceAtLeast(0)
                    sendAck(id, state.lastAckNext, origin)
                }
            } else {
                sendAck(id, state.lastAckNext, origin)
            }
        } catch (error: Exception) {
            incoming.remove(id)?.let(::closeHandle)
            partial.delete()
            meta.delete()
            report("Unable to create private transfer checkpoint: ${error.message}")
        }
        return true
    }

    private fun restoreReceivedBits(saved: JSONObject, count: Int): BitSet {
        val contiguous = saved.optInt("contiguous", -1)
        if (contiguous >= 0) {
            val bits = BitSet(count)
            bits.set(0, contiguous.coerceIn(0, count))
            val sparse = runCatching {
                BitSet.valueOf(Base64.decode(saved.optString("sparse", ""), Base64.DEFAULT))
            }.getOrDefault(BitSet())
            var bit = sparse.nextSetBit(0)
            while (bit >= 0 && contiguous + bit < count) {
                bits.set(contiguous + bit)
                bit = sparse.nextSetBit(bit + 1)
            }
            return bits
        }
        // Compatibility with checkpoints written by the earlier F2 implementation.
        return runCatching {
            BitSet.valueOf(Base64.decode(saved.optString("received", ""), Base64.DEFAULT))
        }.getOrDefault(BitSet())
    }

    private fun receiveChunk(fields: List<String>, origin: String?): Boolean {
        if (fields.size != 5) return true
        val id = fields[1]
        if (!validTransferId(id)) return true
        val index = fields[2].toIntOrNull() ?: return true
        val count = fields[3].toIntOrNull() ?: return true
        val data = try {
            Base64.decode(fields[4], Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (_: Exception) { return true }
        val state = incoming[id] ?: return true
        val report: (String) -> Unit = { message -> reportEvent(message, state.privateFileId != null) }
        if (state.sourceNodeId != origin) return true
        if (!isAuthorizedTransfer(origin, state.digest, "DOWNLOAD", state.privateFileId)) {
            incoming.remove(id, state)
            closeHandle(state)
            state.file.delete()
            state.meta.delete()
            report("Stopped private file transfer because its download grant is no longer valid")
            return true
        }
        storeChunk(id, index, count, data, state)
        return true
    }

    private fun storeChunk(id: String, index: Int, count: Int, data: ByteArray, state: Incoming) {
        val report: (String) -> Unit = { message -> reportEvent(message, state.privateFileId != null) }

        if (count != state.chunks || index !in 0 until state.chunks ||
            data.size != minOf(CHUNK_BYTES, state.size - index * CHUNK_BYTES)
        ) return
        if (state.received[index]) {
            if (state.received.cardinality() == state.chunks) finishIfComplete(id, state)
            else sendAck(id, state.lastAckNext, state.sourceNodeId)
            return
        }
        try {
            val handle = state.handle ?: throw IllegalStateException("Transfer file handle is closed")
            handle.seek((index * CHUNK_BYTES).toLong())
            handle.write(data)
            state.received.set(index)
            state.unackedChunks++
            val next = nextContiguous(state)
            if (state.received.cardinality() == state.chunks) {
                // The terminal ACK is sent only after digest verification, optional E2EE
                // decryption, file promotion, and durable completion-marker publication.
                finishIfComplete(id, state)
                if (incoming[id] === state) {
                    state.lastAckNext = (state.chunks - 1).coerceAtLeast(0)
                    sendAck(id, state.lastAckNext, state.sourceNodeId)
                }
                return
            }
            if (next - state.lastAckNext >= ACK_EVERY_CHUNKS ||
                state.unackedChunks >= ACK_EVERY_CHUNKS
            ) {
                // Intermediate window ACKs confirm durable chunks, not completed-file delivery.
                checkpoint(state)
                state.lastAckNext = next
                state.unackedChunks = 0
                val percentage = (next * 100 / state.chunks).coerceIn(0, 100)
                report("Incoming file progress: ${state.name} · $next/${state.chunks} chunks · $percentage%")
                sendAck(id, next, state.sourceNodeId)
            }
        } catch (error: Exception) {
            report("File chunk could not be checkpointed durably: ${error.message}")
        }
    }

    private fun checkpoint(state: Incoming) {
        val handle = state.handle ?: throw IllegalStateException("Transfer file handle is closed")
        handle.fd.sync()
        val contiguous = nextContiguous(state)
        val sparse = state.received.get(contiguous, state.chunks)
        val json = JSONObject()
            .put("name", state.name)
            .put("size", state.size)
            .put("chunks", state.chunks)
            .put("digest", state.digest)
            .put("origin", state.sourceNodeId ?: "")
            .put("privateFileId", state.privateFileId ?: "")
            .put("contiguous", contiguous)
            .put("sparse", Base64.encodeToString(sparse.toByteArray(), Base64.NO_WRAP))
        persistMetadata(state.meta, json)
    }

    private fun persistMetadata(meta: File, json: JSONObject) {
        val temp = File(root, "${meta.name}.tmp")
        FileOutputStream(temp).use { output ->
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (meta.exists() && !meta.delete()) {
            temp.delete()
            throw IllegalStateException("Unable to replace transfer checkpoint")
        }
        if (!temp.renameTo(meta)) {
            temp.delete()
            throw IllegalStateException("Unable to persist transfer resume state")
        }
    }

    private fun finishIfComplete(id: String, state: Incoming) {
        val report: (String) -> Unit = { message -> reportEvent(message, state.privateFileId != null) }

        if (state.received.cardinality() != state.chunks) return
        if (!isAuthorizedTransfer(state.sourceNodeId, state.digest, "READ", state.privateFileId) ||
            !isAuthorizedTransfer(state.sourceNodeId, state.digest, "DOWNLOAD", state.privateFileId)) {
            incoming.remove(id, state)
            closeHandle(state)
            state.file.delete()
            state.meta.delete()
            report("Private file completion was blocked because its grant expired or was revoked")
            return
        }
        var transformedFile: File? = null
        try {
            checkpoint(state)
            closeHandle(state)
            if (digestFile(state.file) != state.digest) {
                state.file.delete()
                state.meta.delete()
                incoming.remove(id)
                report("File integrity check failed: ${state.name}")
                return
            }

            val finalSource: File
            val finalSize: Long
            val finalDigest: String
            if (state.privateFileId == null) {
                finalSource = state.file
                finalSize = state.size.toLong()
                finalDigest = state.digest
            } else {
                val envelopeBytes = state.file.readBytes()
                val envelope = com.meshnet.app.roadmap.PrivateContentEnvelopeCodec.decode(envelopeBytes)
                if (envelope == null || envelope.fileId != state.privateFileId ||
                    envelope.ownerId != state.sourceNodeId || envelope.recipientId != localNodeId
                ) {
                    envelopeBytes.fill(0)
                    incoming.remove(id)
                    state.file.delete()
                    state.meta.delete()
                    report("Rejected private file: envelope identity does not match the authorized transfer")
                    return
                }
                val plaintext = try {
                    decryptPrivateEnvelope(state.privateFileId, state.sourceNodeId, envelopeBytes)
                } finally {
                    envelopeBytes.fill(0)
                }
                if (plaintext == null) {
                    // The encrypted control message can arrive after the file chunks. Retain the
                    // verified envelope checkpoint and withhold the terminal ACK; a sender retry
                    // or duplicate chunk will re-enter this path after the Olm key is installed.
                    state.handle = RandomAccessFile(state.file, "rw")
                    report("Private file envelope is verified and queued locally; waiting for its Olm content key before acknowledging delivery")
                    return
                }
                if (plaintext.isEmpty() || plaintext.size > MAX_FILE_BYTES ||
                    sha256Hex(plaintext) != state.privateFileId
                ) {
                    plaintext.fill(0)
                    incoming.remove(id)
                    state.file.delete()
                    state.meta.delete()
                    report("Rejected private file: decrypted content does not match its immutable SHA-256 ID")
                    return
                }
                val plaintextTemp = File(root, "$id.plain.tmp")
                try {
                    FileOutputStream(plaintextTemp).use { output ->
                        output.write(plaintext)
                        output.fd.sync()
                    }
                    transformedFile = plaintextTemp
                    finalSource = plaintextTemp
                    finalSize = plaintext.size.toLong()
                    finalDigest = digestBytes(plaintext)
                } finally {
                    plaintext.fill(0)
                }
            }

            // Re-check the live grant after potentially expensive decrypt/write work.
            if (state.privateFileId != null &&
                (!isAuthorizedTransfer(state.sourceNodeId, state.digest, "READ", state.privateFileId) ||
                    !isAuthorizedTransfer(state.sourceNodeId, state.digest, "DOWNLOAD", state.privateFileId))) {
                transformedFile?.delete()
                incoming.remove(id, state)
                state.file.delete()
                state.meta.delete()
                report("Private file was discarded because its grant was revoked during decryption")
                return
            }
            if (!ensureCompletedFileCapacity(finalSize)) {
                transformedFile?.delete()
                state.handle = RandomAccessFile(state.file, "rw")
                report("Received-file storage quota is full; checkpoint retained for retry")
                return
            }
            val destination = uniqueDestination(state.name)
            val done = File(root, "$id.done")
            val doneTemp = File(root, "$id.done.tmp")
            val record = JSONObject()
                .put("name", state.name)
                .put("size", finalSize)
                .put("chunks", state.chunks)
                .put("digest", finalDigest)
                .put("transferSize", state.size)
                .put("transferDigest", state.digest)
                .put("privateFileId", state.privateFileId ?: "")
                .put("origin", state.sourceNodeId ?: "")
                .put("destination", destination.name)
            // Persist both the received-envelope identity and the final plaintext identity.
            // Recovery can then distinguish a crash before/after the plaintext rename.
            FileOutputStream(doneTemp).use { output ->
                output.write(record.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }

            if (!finalSource.renameTo(destination)) {
                doneTemp.delete()
                transformedFile?.delete()
                state.handle = RandomAccessFile(state.file, "rw")
                report("Verified file could not be moved; transfer checkpoint retained for retry")
                return
            }

            if (!doneTemp.renameTo(done)) {
                // Never ACK a completed transfer without a durable deduplication marker.
                // Roll back to the exact source representation so a retry can safely resume.
                val rolledBack = destination.renameTo(finalSource)
                doneTemp.delete()
                if (rolledBack) {
                    transformedFile?.delete()
                    state.handle = RandomAccessFile(state.file, "rw")
                } else {
                    incoming.remove(id, state)
                    report("File delivered to ${destination.name}, but completion metadata could not be committed; no ACK was sent")
                }
                report("Completion marker could not be committed; sender may retry this file")
                return
            }

            if (state.privateFileId != null) state.file.delete() // discard the received ciphertext after durable plaintext commit
            state.meta.delete()
            incoming.remove(id, state)
            sendAck(id, state.chunks, state.sourceNodeId)
            runCatching { onCompleted(destination) }
                .onFailure { report("Completed file callback failed: ${it.message}") }
            report("File received and verified: ${destination.name} ($finalSize bytes)")
        } catch (error: Exception) {
            transformedFile?.delete()
            if (state.file.exists() && state.handle == null) {
                state.handle = runCatching { RandomAccessFile(state.file, "rw") }.getOrNull()
            }
            report("File completion could not be persisted: ${error.message}")
        }
    }


    /**
     * Recovers the narrow crash window after the verified partial file was renamed but before
     * its .done marker was atomically published. The marker is trusted only if the final file
     * is still inside our private directory and its size and SHA-256 digest match.
     *
     * Returns true when this manifest was fully handled or must be retried later.
     */
    private fun recoverPendingCompletion(
        id: String,
        name: String,
        size: Int,
        chunks: Int,
        digest: String,
        origin: String?,
        privateFileId: String?
    ): Boolean {
        val report: (String) -> Unit = { message -> reportEvent(message, privateFileId != null) }

        val pendingFile = File(root, "$id.done.tmp")
        if (!pendingFile.isFile) return false
        val record = runCatching { JSONObject(pendingFile.readText()) }.getOrNull()
            ?: run { pendingFile.delete(); return false }
        if (!isAuthorizedTransfer(origin, digest, "READ", privateFileId) ||
            !isAuthorizedTransfer(origin, digest, "DOWNLOAD", privateFileId)) {
            report("Pending private-file completion is no longer authorized")
            return true
        }
        val recordedTransferSize = record.optInt("transferSize", record.optInt("size", -1))
        val recordedTransferDigest = record.optString("transferDigest", record.optString("digest"))
        if (record.optString("name") != name ||
            recordedTransferSize != size ||
            record.optInt("chunks") != chunks ||
            recordedTransferDigest != digest ||
            record.optString("privateFileId").takeIf { it.isNotBlank() } != privateFileId ||
            record.optString("origin").takeIf { it.isNotBlank() } != origin
        ) {
            report("Rejected manifest that conflicts with pending completion ID $id")
            return true
        }

        val destinationName = record.optString("destination")
        if (destinationName.isBlank()) {
            pendingFile.delete()
            return false
        }
        val destination = runCatching { File(root, destinationName).canonicalFile }.getOrNull()
            ?: run { pendingFile.delete(); return false }
        if (destination.parentFile != root.canonicalFile ||
            !destination.isFile ||
            destination.length() != record.optLong("size", -1L) ||
            runCatching { digestFile(destination) }.getOrNull() != record.optString("digest")
        ) {
            // The crash happened before the final (decrypted, for private transfers) rename.
            pendingFile.delete()
            File(root, "$id.plain.tmp").delete()
            return false
        }

        if (!ensureCompletedFileCapacity(destination.length())) {
            report("Received-file storage quota is full; completion recovery will retry before acknowledging")
            return true
        }
        val done = File(root, "$id.done")
        if (!pendingFile.renameTo(done)) {
            report("Verified file ${destination.name} is present; completion recovery will retry before acknowledging")
            return true
        }
        File(root, "$id.part").delete()
        File(root, "$id.meta").delete()
        File(root, "$id.plain.tmp").delete()
        sendAck(id, chunks, origin)
        runCatching { onCompleted(destination) }
            .onFailure { report("Recovered file callback failed: ${it.message}") }
        report("Recovered completed file: ${destination.name} (${destination.length()} bytes)")
        return true
    }


    /**
     * Re-check the stored SHA-256 before exposing a completed file outside the private inbox.
     * A size-matching but modified file must never be played or exported as a verified transfer.
     */
    private fun verifyCompletedFile(fileName: String): File {
        val (marker, file) = completedRecords().firstOrNull { it.second.name == fileName }
            ?: throw IllegalArgumentException("The selected received file is no longer available")
        val record = runCatching { JSONObject(marker.readText()) }.getOrNull()
            ?: throw IllegalStateException("Received-file completion record is unreadable")
        val expectedDigest = record.optString("digest")
        val sourceOrigin = record.optString("origin").takeIf { it.isNotBlank() }
        val privateContent = record.optString("privateFileId").isNotBlank()
        if (!expectedDigest.matches(Regex("[A-Za-z0-9_-]{43}")) ||
            !isAuthorizedTransfer(sourceOrigin, expectedDigest, "READ", record.optString("privateFileId").takeIf { it.isNotBlank() }) ||
            runCatching { digestFile(file) }.getOrNull() != expectedDigest
        ) {
            file.delete()
            marker.delete()
            reportEvent("Discarded modified or corrupted received file: ${file.name}", privateContent = privateContent)
            throw IllegalStateException("The received file failed its integrity check")
        }
        return file
    }

    private fun completedRecordAuthorized(marker: File): Boolean {
        val record = runCatching { JSONObject(marker.readText()) }.getOrNull() ?: return false
        val digest = record.optString("digest")
        val origin = record.optString("origin").takeIf { it.isNotBlank() }
        val privateFileId = record.optString("privateFileId").takeIf { it.isNotBlank() }
        return digest.matches(Regex("[A-Za-z0-9_-]{43}")) &&
            isAuthorizedTransfer(origin, digest, "READ", privateFileId)
    }

    private fun isAuthorized(origin: String?, digest: String, permission: String): Boolean =
        runCatching { authorizeIncoming(origin, digest, permission) }.getOrDefault(false)

    private fun isAuthorizedTransfer(
        origin: String?, digest: String, permission: String, privateFileId: String?
    ): Boolean = if (privateFileId == null) {
        isAuthorized(origin, digest, permission)
    } else {
        runCatching { authorizePrivateIncoming(origin, privateFileId, permission) }.getOrDefault(false)
    }

    private fun completedRecords(): List<Pair<File, File>> {
        val rootPath = runCatching { root.canonicalFile }.getOrNull() ?: return emptyList()
        return root.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".done") }
            ?.mapNotNull { marker ->
                val record = runCatching { JSONObject(marker.readText()) }.getOrNull()
                val name = record?.optString("destination").orEmpty()
                val file = if (name.isNotBlank() && File(name).name == name) {
                    runCatching { File(root, name).canonicalFile }.getOrNull()
                } else null
                val valid = file != null &&
                    file.parentFile == rootPath &&
                    file.isFile &&
                    file.length() == record?.optLong("size", -1L) &&
                    file.length() > 0L
                if (valid) {
                    marker to file!!
                } else {
                    // Discard stale/malformed markers so they cannot consume unbounded inbox metadata.
                    marker.delete()
                    null
                }
            } ?: emptyList()
    }

    /**
     * Retain a bounded inbox. When necessary, the oldest completed MeshNet file is removed
     * together with its deduplication marker so a later retransmission can be accepted again.
     */
    private fun ensureCompletedFileCapacity(incomingBytes: Long): Boolean {
        if (incomingBytes !in 1L..MAX_COMPLETED_STORAGE_BYTES) return false
        val completed = completedRecords().sortedBy { it.second.lastModified() }
        var usedBytes = completed.sumOf { it.second.length() }
        var count = completed.size
        for ((marker, file) in completed) {
            if (usedBytes + incomingBytes <= MAX_COMPLETED_STORAGE_BYTES &&
                count < MAX_COMPLETED_FILES
            ) break
            val length = file.length()
            val privateContent = runCatching { JSONObject(marker.readText()).optString("privateFileId").isNotBlank() }.getOrDefault(true)
            if (file.delete()) {
                marker.delete()
                usedBytes = (usedBytes - length).coerceAtLeast(0L)
                count--
                reportEvent("Inbox quota: removed oldest received file ${file.name}", privateContent = privateContent)
            }
        }
        return usedBytes + incomingBytes <= MAX_COMPLETED_STORAGE_BYTES &&
            count < MAX_COMPLETED_FILES
    }

    private fun receiveAck(fields: List<String>, origin: String?): Boolean {
        if (fields.size != 3 || !validTransferId(fields[1])) return true
        val next = fields[2].toIntOrNull() ?: return true
        if (next !in 0..MAX_CHUNKS) return true
        val state = senderAcks[fields[1]] ?: return true
        // Broadcast-mode senders accept a receipt from an authenticated group member;
        // directed transfers require the exact expected recipient identity.
        if (state.expectedOrigin != null && state.expectedOrigin != origin) return true
        synchronized(state.lock) {
            state.nextChunk = maxOf(state.nextChunk, next)
            state.hasAck = true
            state.lock.notifyAll()
        }
        return true
    }

    private fun cancelIncoming(fields: List<String>, origin: String?): Boolean {
        if (fields.size != 2 || !validTransferId(fields[1])) return true
        val id = fields[1]
        val active = incoming[id]
        val savedMeta = if (active == null) {
            val meta = File(root, "$id.meta")
            if (meta.isFile) runCatching { JSONObject(meta.readText()) }.getOrNull() else null
        } else null
        val privateTransfer = active?.privateFileId != null ||
            savedMeta?.optString("privateFileId")?.isNotBlank() == true
        val savedOrigin = if (active != null) active.sourceNodeId else {
            savedMeta?.optString("origin")?.takeIf { it.isNotBlank() }
        }
        if (active == null && !File(root, "$id.meta").isFile) return true
        if (savedOrigin != origin) {
            reportEvent("Rejected cancellation for file transfer $id from a non-sender", privateContent = privateTransfer)
            return true
        }
        incoming.remove(id)?.let(::closeHandle)
        File(root, "$id.part").delete()
        File(root, "$id.meta").delete()
        File(root, "$id.meta.tmp").delete()
        val marker = File(root, "$id.cancelled")
        val temporary = File(root, "$id.cancelled.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(System.currentTimeMillis().toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (marker.exists() && !marker.delete()) {
                throw IllegalStateException("Unable to replace cancellation marker")
            }
            if (!temporary.renameTo(marker)) {
                throw IllegalStateException("Unable to persist cancellation marker")
            }
            reportEvent("Incoming file transfer $id cancelled; delayed frames are blocked temporarily", privateContent = privateTransfer)
        } catch (error: Exception) {
            temporary.delete()
            reportEvent("Incoming file transfer $id was cleared, but cancellation could not be persisted: ${error.message}", privateContent = privateTransfer)
        }
        return true
    }

    private fun sendAck(id: String, next: Int, destination: String?) {
        sendPayload(destination, "~F2A|$id|$next")
    }

    private fun sendPayload(destination: String?, payload: String): Boolean =
        if (destination == null) sendMessage(payload) else sendMessageTo(destination, payload)

    private fun awaitCheckpoint(state: SenderAck, previous: Int?, timeoutMs: Long): Int? {
        synchronized(state.lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!state.hasAck || (previous != null && state.nextChunk <= previous)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return null
                state.lock.wait(remaining)
            }
            return state.nextChunk
        }
    }

    private fun waitForOutboxCapacity(count: Int): Boolean {
        val deadline = System.currentTimeMillis() + OUTBOX_WAIT_MS
        while (!canQueueBatch(count)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
            if (System.currentTimeMillis() >= deadline) return false
            Thread.sleep(OUTBOX_POLL_MS)
        }
        return true
    }

    private fun sendWindow(destination: String?, uri: Uri, id: String, size: Int, count: Int, start: Int, endExclusive: Int): Boolean {
        val input = context.contentResolver.openInputStream(uri) ?: return false
        input.use { stream ->
            skipFully(stream, start.toLong() * CHUNK_BYTES)
            for (index in start until endExclusive) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File transfer cancelled")
                val expected = minOf(CHUNK_BYTES, size - index * CHUNK_BYTES)
                val data = readExactlyUpTo(stream, expected) ?: return false
                if (data.size != expected) return false
                val encoded = Base64.encodeToString(
                    data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
                if (!sendPayload(destination, "~F2C|$id|$index|$count|$encoded")) return false
            }
        }
        return true
    }

    private fun readBounded(uri: Uri, maximumBytes: Int): ByteArray? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        return try {
            input.use { stream ->
                val output = java.io.ByteArrayOutputStream(minOf(maximumBytes, 64 * 1024))
                val buffer = ByteArray(IO_BUFFER_BYTES)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    if (total > maximumBytes) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray().takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun inspect(uri: Uri): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_BYTES)
        var size = 0L
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Unable to open selected file")
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                size += read
                require(size <= MAX_FILE_BYTES) { "File exceeds the 10 MiB transfer limit" }
                digest.update(buffer, 0, read)
            }
        }
        return size to Base64.encodeToString(
            digest.digest(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    private fun digestBytes(bytes: ByteArray): String = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(bytes),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun digestFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(IO_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return Base64.encodeToString(
            digest.digest(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    /** Flushes checkpointed receiver state and closes open file descriptors when the mesh stops. */
    @Synchronized
    fun close() {
        incoming.values.toList().forEach { state ->
            runCatching { checkpoint(state) }
                .onFailure { reportEvent("Final file checkpoint failed: ${it.message}", privateContent = state.privateFileId != null) }
            closeHandle(state)
        }
        incoming.clear()
    }

    private fun closeHandle(state: Incoming) {
        runCatching { state.handle?.close() }
        state.handle = null
    }

    @Synchronized
    private fun transferIdFor(digest: String, name: String, destination: String?): String {
        val senderScope = localNodeId?.let { "from:$it" } ?: "legacy-sender"
        val destinationScope = if (destination == null) "broadcast" else "to:$destination"
        val key = MessageDigest.getInstance("SHA-256")
            .digest("$digest|$name|$senderScope|$destinationScope".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val file = File(outgoingRoot, "$key.id")
        if (file.exists()) {
            val saved = file.readText().trim()
            if (validTransferId(saved)) {
                activeTransferIdFiles[saved] = file
                return saved
            }
        }
        val id = ByteArray(9).also(java.security.SecureRandom()::nextBytes)
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
        file.writeText(id)
        activeTransferIdFiles[id] = file
        return id
    }

    private fun nextContiguous(state: Incoming): Int =
        state.received.nextClearBit(0).coerceAtMost(state.chunks)

    private fun validTransferId(id: String): Boolean =
        id.matches(Regex("[A-Za-z0-9_-]{8,24}"))

    private fun compactName(value: String): String {
        if (value.length <= MAX_NAME_CHARS) return value
        val dot = value.lastIndexOf('.')
        if (dot > 0 && value.length - dot <= 6) {
            val suffix = value.substring(dot)
            return value.substring(0, MAX_NAME_CHARS - suffix.length) + suffix
        }
        return value.take(MAX_NAME_CHARS)
    }

    private fun uniqueDestination(name: String): File {
        var file = File(root, name)
        var suffix = 1
        while (file.exists()) {
            val dot = name.lastIndexOf('.')
            file = if (dot > 0) File(root, name.substring(0, dot) + "-$suffix" + name.substring(dot))
            else File(root, "$name-$suffix")
            suffix++
        }
        return file
    }

    private fun queryName(uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment ?: "mesh-file.bin"
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) ?: "mesh-file.bin" else "mesh-file.bin"
                } ?: "mesh-file.bin"
        } catch (_: Exception) { "mesh-file.bin" }
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var remaining = bytes
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) remaining -= skipped
            else {
                if (input.read() < 0) throw IllegalArgumentException("Source file ended before resume offset")
                remaining--
            }
        }
    }

    private fun readExactlyUpTo(input: InputStream, size: Int): ByteArray? {
        val data = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(data, offset, size - offset)
            if (read < 0) break
            if (read > 0) offset += read
        }
        return if (offset == 0) null else data.copyOf(offset)
    }

    companion object {
        const val MAX_FILE_BYTES = 10 * 1024 * 1024
        private const val CHUNK_BYTES = 48
        private const val MAX_CHUNKS = (MAX_FILE_BYTES + CHUNK_BYTES - 1) / CHUNK_BYTES
        private const val MAX_NAME_CHARS = 20
        private const val MAX_ACTIVE = 2
        private const val WINDOW_SIZE = 16
        private const val ACK_EVERY_CHUNKS = 8
        private const val MAX_WINDOW_RETRIES = 3
        private const val INITIAL_ACK_TIMEOUT_MS = 20_000L
        private const val ACK_TIMEOUT_MS = 8_000L
        private const val OUTBOX_WAIT_MS = 15_000L
        private const val OUTBOX_POLL_MS = 100L
        private const val IO_BUFFER_BYTES = 8 * 1024
        private const val PARTIAL_TTL_MS = 24L * 60L * 60L * 1000L
        private const val MAX_COMPLETED_FILES = 50
        private const val MAX_COMPLETED_STORAGE_BYTES = 100L * 1024L * 1024L
        private const val OUTGOING_ID_TTL_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
