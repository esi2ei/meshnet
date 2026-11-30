package com.meshnet.app

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/** Explicitly published, content-addressed offline files and bounded remote catalogue. */
internal class MeshOfflineLibrary(
    context: Context,
    groupId: String,
    private val beforePersist: () -> Unit = {},
    /** Optional product-policy guard invoked before local publish/download capacity is committed. */
    private val quotaGuard: ((incomingBytes: Long, usedBytes: Long, now: Long) -> Boolean)? = null
) {
    data class Item(
        val id: String,
        val name: String,
        val size: Long,
        val createdAt: Long,
        val local: Boolean,
        val origin: String?,
        val pending: Boolean = false,
        val revision: String = LEGACY_REVISION,
        val visibility: String = VISIBILITY_PUBLIC,
        val ownerId: String? = null
    ) {
        val isPrivate: Boolean get() = visibility == VISIBILITY_PRIVATE
    }
    data class Revocation(val id: String, val origin: String, val revision: String, val revokedAt: Long)

    private val appContext=context.applicationContext
    private val root: File
    init {
        require(groupId.matches(Regex("[a-f0-9]{64}"))) { "Invalid offline-library group ID" }
        root = File(
            File(appContext.filesDir, LIBRARY_DIRECTORY),
            "groups/${namespaceFor(groupId)}"
        ).apply { check(mkdirs() || isDirectory) { "Unable to create group-scoped offline library" } }
    }
    private val index=File(root,"catalog.json")
    private val atomicIndex=AtomicFile(index)
    private val local=linkedMapOf<String,Item>()
    private val remote=linkedMapOf<String,Item>()
    private val pending=linkedSetOf<String>()
    private val revocations=linkedMapOf<String,Revocation>()

    private data class CatalogueSnapshot(
        val local: LinkedHashMap<String, Item>,
        val remote: LinkedHashMap<String, Item>,
        val pending: LinkedHashSet<String>,
        val revocations: LinkedHashMap<String, Revocation>
    )

    init { load() }

    @Synchronized fun publish(uri:Uri, ownerId:String?=null):Item {
        ownerId?.let { require(validOrigin(it)) { "Invalid local content owner identity" } }
        val temp=File(root,"publish-${System.nanoTime()}.tmp")
        val hash=MessageDigest.getInstance("SHA-256")
        var size=0L
        try {
            val input=appContext.contentResolver.openInputStream(uri) ?: error("Unable to read selected offline content")
            input.use { source -> FileOutputStream(temp).use { output ->
                val buffer=ByteArray(IO_BUFFER_BYTES)
                while(true){val n=source.read(buffer);if(n<0)break;if(n==0)continue
                    size+=n;require(size in 1..MAX_FILE_BYTES.toLong()){ "Offline content must be between 1 byte and 10 MiB" }
                    hash.update(buffer,0,n);output.write(buffer,0,n)
                }
                output.fd.sync()
            }}
            val id=hash.digest().toHex()
            local[id]?.let { existing ->
                if (localFile(id) != null) {
                    temp.delete()
                    if (existing.isPrivate || ownerId == null || !hasRevocationFor(ownerId, id)) return existing
                    val refreshed = existing.copy(createdAt = System.currentTimeMillis(), revision = newRevision())
                    return mutateAndPersist {
                        local[id] = refreshed
                        clearRevocationsFor(ownerId, id)
                        refreshed
                    }
                }
            }
            ensureCapacity(size)
            requireQuota(size)
            val name=safeName(queryName(uri))
            val dest=fileFor(id)
            if (dest.exists() && (dest.length() != size || runCatching { digest(dest) }.getOrNull() != id)) {
                check(dest.delete()) { "Unable to replace corrupt offline content" }
            }
            if (dest.exists()) temp.delete()
            else check(temp.renameTo(dest)) { "Unable to commit offline content" }
            check(dest.length() == size && digest(dest) == id) { "Published content failed integrity verification" }
            val item=Item(id,name,size,System.currentTimeMillis(),true,null, revision = newRevision())
            return mutateAndPersist {
                local[id]=item
                remote.remove(id)
                if (ownerId != null) clearRevocationsFor(ownerId, id)
                pruneRevocations(System.currentTimeMillis())
                item
            }
        } catch(e:Exception){temp.delete();throw e}
    }

    /** Legacy advertisements have no publication revision, so any owner/id tombstone suppresses them. */
    @Synchronized fun observeRemote(origin:String,id:String,size:Long,name:String,now:Long=System.currentTimeMillis()):Boolean {
        if (!validateRemoteAdvertisement(origin, id, size, now)) return false
        return mutateAndPersist {
            pruneRevocations(now)
            if (hasRevocationFor(origin, id) || local.containsKey(id)) return@mutateAndPersist false
            val previous=remote[id]
            // A legacy/public advertisement must not downgrade an owner-granted private entry.
            if (previous?.isPrivate == true) return@mutateAndPersist false
            if (previous?.origin == origin && previous.revision != LEGACY_REVISION) return@mutateAndPersist false
            remote[id]=Item(id,safeName(name),size,now,false,origin, revision = LEGACY_REVISION)
            pruneRemote(now)
            while(remote.size>MAX_REMOTE_ITEMS){val oldest=remote.values.minByOrNull{it.createdAt}?:break;remote.remove(oldest.id)}
            previous==null
        }
    }

    /** Versioned advertisements can safely supersede a tombstoned older publication of the same bytes. */
    @Synchronized fun observeRemoteVersioned(
        origin:String,id:String,size:Long,name:String,revision:String,now:Long=System.currentTimeMillis()
    ):Boolean {
        require(isValidRevision(revision)) { "Invalid content publication revision" }
        if (!validateRemoteAdvertisement(origin, id, size, now)) return false
        return mutateAndPersist {
            pruneRevocations(now)
            if (hasRevocation(origin, id, revision) || local.containsKey(id)) return@mutateAndPersist false
            val previous = remote[id]
            // Versioned public announcements cannot replace a private grant-bound record.
            if (previous?.isPrivate == true) return@mutateAndPersist false
            if (previous?.origin == origin && previous.revision == revision) {
                remote[id] = previous.copy(name = safeName(name), size = size, createdAt = now)
                pruneRemote(now)
                return@mutateAndPersist false
            }
            remote[id]=Item(id,safeName(name),size,now,false,origin, revision = revision)
            pruneRemote(now)
            while(remote.size>MAX_REMOTE_ITEMS){val oldest=remote.values.minByOrNull{it.createdAt}?:break;remote.remove(oldest.id)}
            previous == null || previous.origin != origin || previous.revision != revision
        }
    }

    /** Reject malformed/future claims, but treat expired advertisements as ordinary stale input. */
    private fun validateRemoteAdvertisement(origin:String,id:String,size:Long,now:Long):Boolean {
        require(validOrigin(origin)){ "Invalid content provider identity" }
        require(id.matches(Regex("[a-f0-9]{64}"))){ "Invalid content digest" }
        require(size in 1..MAX_FILE_BYTES.toLong()){ "Invalid advertised content size" }
        val currentTime = System.currentTimeMillis()
        require(now in 1..(currentTime + MAX_FUTURE_CLOCK_SKEW_MS)) { "Invalid advertisement timestamp" }
        return currentTime - now <= REMOTE_TTL_MS
    }

    @Synchronized fun remoteItem(id:String):Item? { pruneRemote(System.currentTimeMillis()); return remote[id] }
    @Synchronized fun localItem(id:String):Item? = local[id]

    /** Converts an already-published local item to owner-controlled private visibility. */
    @Synchronized fun markPrivate(id: String, ownerId: String): Item {
        require(validOrigin(ownerId)) { "Invalid private-file owner identity" }
        val existing = local[id] ?: throw IllegalArgumentException("Local offline content was not found")
        require(existing.ownerId == null || existing.ownerId == ownerId) {
            "Only the original local owner can change file visibility"
        }
        if (existing.isPrivate && existing.ownerId == ownerId) return existing
        val now = System.currentTimeMillis()
        val previousPublication = Revocation(id, ownerId, existing.revision, now)
        val updated = existing.copy(
            visibility = VISIBILITY_PRIVATE, ownerId = ownerId, revision = newRevision()
        )
        return mutateAndPersist {
            local[id] = updated
            revocations[revocationKey(previousPublication)] = previousPublication
            pruneRevocations(now)
            updated
        }
    }

    /** Private entries are inserted only after a grant has been verified by the service runtime. */
    @Synchronized fun observePrivateRemote(
        origin: String, id: String, size: Long, name: String, revision: String,
        ownerId: String, now: Long = System.currentTimeMillis()
    ): Boolean {
        require(ownerId == origin && validOrigin(origin)) { "Private-file owner must match the authenticated provider" }
        require(isValidRevision(revision)) { "Invalid private-file publication revision" }
        if (!validateRemoteAdvertisement(origin, id, size, now)) return false
        return mutateAndPersist {
            pruneRevocations(now)
            if (hasRevocation(origin, id, revision) || local.containsKey(id)) return@mutateAndPersist false
            val previous = remote[id]
            if (previous != null && previous.ownerId != ownerId) return@mutateAndPersist false
            remote[id] = Item(
                id, safeName(name), size, now, false, origin, id in pending,
                revision, VISIBILITY_PRIVATE, ownerId
            )
            pruneRemote(now)
            while (remote.size > MAX_REMOTE_ITEMS) {
                val oldest = remote.values.minByOrNull { it.createdAt } ?: break
                remote.remove(oldest.id)
                pending.remove(oldest.id)
            }
            previous == null || !previous.isPrivate || previous.revision != revision
        }
    }

    @Synchronized fun removePrivateRemote(origin: String, id: String): Boolean {
        val item = remote[id] ?: return false
        if (!item.isPrivate || item.origin != origin || item.ownerId != origin) return false
        return mutateAndPersist { remote.remove(id); pending.remove(id); true }
    }

    @Synchronized fun localFile(id:String):File? {
        val item=local[id]?:return null
        val file=fileFor(id)
        if(!file.isFile||file.length()!=item.size||runCatching{digest(file)}.getOrNull()!=id){
            local.remove(id)
            runCatching { file.delete() }
            persist()
            return null
        }
        return file
    }
    @Synchronized fun markPending(id:String):Boolean {
        if(!remote.containsKey(id)||id in pending||pending.size>=MAX_PENDING_DOWNLOADS)return false
        return mutateAndPersist { pending.add(id) }
    }
    @Synchronized fun cancelPending(id:String){
        if (id !in pending) return
        mutateAndPersist { pending.remove(id) }
    }
    @Synchronized fun completeDownload(id:String,received:File):Boolean {
        val advertisedBeforeCommit = remote[id]
        // Validate/remove any corrupt pre-existing local entry before taking the transaction
        // snapshot below; localFile may itself persist that repair.
        val existingLocalIsValid = advertisedBeforeCommit != null &&
            local[id]?.let { localFile(id) != null } == true
        return mutateAndPersist {
            val advertised=remote[id] ?: run { pending.remove(id); return@mutateAndPersist false }
            if(id !in pending||!received.isFile||received.length()!=advertised.size||runCatching{digest(received)}.getOrNull()!=id){
                pending.remove(id)
                return@mutateAndPersist false
            }
            if (!existingLocalIsValid) {
                ensureCapacity(advertised.size)
                requireQuota(advertised.size)
                val temp=File(root,"$id.tmp")
                try {
                    received.inputStream().use { input ->
                        FileOutputStream(temp).use { output ->
                            input.copyTo(output, IO_BUFFER_BYTES)
                            output.fd.sync()
                        }
                    }
                    check(temp.length() == advertised.size && digest(temp) == id) {
                        "Downloaded content changed while being committed"
                    }
                    val dest = fileFor(id)
                    if (dest.exists() && (dest.length() != advertised.size || runCatching { digest(dest) }.getOrNull() != id)) {
                        check(dest.delete()) { "Unable to replace corrupt offline content" }
                    }
                    if (dest.exists()) temp.delete()
                    else check(temp.renameTo(dest)) { "Unable to commit offline content" }
                    check(dest.length() == advertised.size && digest(dest) == id) {
                        "Committed offline content failed integrity verification"
                    }
                } catch (error: Exception) {
                    temp.delete()
                    throw error
                }
                local[id]=advertised.copy(
                    createdAt=System.currentTimeMillis(), local=true, origin=null, pending=false, revision=newRevision()
                )
            }
            pending.remove(id)
            remote.remove(id)
            true
        }
    }
    /**
     * Remove a local copy and persist an owner/generation-bound tombstone before deleting its blob.
     * ownerId is optional only for callers that intentionally do not publish revocations.
     */
    @Synchronized fun removeLocal(id:String, ownerId:String?=null):Boolean {
        val item = local[id] ?: return false
        ownerId?.let { require(validOrigin(it)) { "Invalid local content owner identity" } }
        val revocation = ownerId?.let {
            Revocation(id, it, item.revision, System.currentTimeMillis())
        }
        val previousRevocations = LinkedHashMap(revocations)
        val wasPending = id in pending
        local.remove(id)
        pending.remove(id)
        if (revocation != null) revocations[revocationKey(revocation)] = revocation
        try {
            pruneRevocations(System.currentTimeMillis())
            persist()
        } catch (error: Exception) {
            local[id] = item
            revocations.clear()
            revocations.putAll(previousRevocations)
            if (wasPending) pending.add(id)
            throw error
        }
        // If deletion fails the blob is no longer indexed or servable; startup orphan cleanup retries it.
        runCatching { fileFor(id).delete() }
        return true
    }

    /**
     * Apply a legacy, unversioned revocation only to a legacy advertisement. A v2 item must
     * be removed by its publication revision so a delayed old message cannot delete a republish.
     */
    @Synchronized fun removeRemote(origin:String,id:String):Boolean {
        val advertised = remote[id] ?: return false
        if (advertised.origin != origin || advertised.revision != LEGACY_REVISION) return false
        val wasPending = id in pending
        val previousRevocations = LinkedHashMap(revocations)
        val revocation = Revocation(id, origin, LEGACY_REVISION, System.currentTimeMillis())
        val key = revocationKey(revocation)
        remote.remove(id)
        pending.remove(id)
        revocations[key] = revocation
        try {
            pruneRevocations(System.currentTimeMillis())
            persist()
        } catch (error: Exception) {
            remote[id] = advertised
            if (wasPending) pending.add(id)
            revocations.clear()
            revocations.putAll(previousRevocations)
            throw error
        }
        return true
    }

    /** Persist a signed-origin, publication-generation-bound remote revocation. */
    @Synchronized fun recordRemoteRevocation(
        origin:String,
        id:String,
        revision:String,
        revokedAt:Long,
        now:Long=System.currentTimeMillis()
    ):Boolean {
        require(validOrigin(origin)) { "Invalid revocation owner identity" }
        require(id.matches(Regex("[a-f0-9]{64}"))) { "Invalid revoked content digest" }
        require(isValidRevision(revision)) { "Invalid revocation publication revision" }
        require(now in 1..(System.currentTimeMillis() + MAX_FUTURE_CLOCK_SKEW_MS)) { "Invalid revocation receive time" }
        require(revokedAt in 1..(now + MAX_FUTURE_CLOCK_SKEW_MS)) { "Invalid revocation timestamp" }
        if (now - revokedAt > REVOCATION_TTL_MS) return false

        val key = revocationKey(origin, id, revision)
        val previousRevocations = LinkedHashMap(revocations)
        val previousRemote = remote[id]
        val wasPending = id in pending
        val removed = previousRemote?.origin == origin &&
            (previousRemote.revision == LEGACY_REVISION || previousRemote.revision == revision)
        if (removed) {
            remote.remove(id)
            pending.remove(id)
        }
        revocations[key] = Revocation(id, origin, revision, revokedAt)
        try {
            pruneRevocations(now)
            persist()
        } catch (error: Exception) {
            revocations.clear()
            revocations.putAll(previousRevocations)
            if (removed && previousRemote != null) remote[id] = previousRemote
            if (wasPending) pending.add(id)
            throw error
        }
        return removed
    }

    /** Clear obsolete local-owner tombstones when a new local publication is made available. */
    @Synchronized fun clearLocalRevocations(ownerId:String,id:String) {
        require(validOrigin(ownerId)) { "Invalid local content owner identity" }
        val before = revocations.size
        clearRevocationsFor(ownerId, id)
        if (revocations.size != before) persist()
    }

    /** Tombstones owned by this node are replayed when any peer reconnects until they expire. */
    @Synchronized fun localRevocations(ownerId:String, now:Long=System.currentTimeMillis()):List<Revocation> {
        require(validOrigin(ownerId)) { "Invalid local content owner identity" }
        val before = revocations.size
        pruneRevocations(now)
        if (revocations.size != before) persist()
        return revocations.values.filter { it.origin == ownerId }.sortedBy { it.revokedAt }
    }

    @Synchronized fun localStorageUsedBytes(): Long = local.values.sumOf { it.size }

    @Synchronized fun items(now:Long=System.currentTimeMillis()):List<Item>{
        pruneRemote(now)
        return (local.values.map{it.copy(pending=false)}+remote.values.map{it.copy(pending=it.id in pending)})
            .sortedWith(compareByDescending<Item>{it.local}.thenByDescending{it.createdAt}.thenBy{it.name})
    }
    @Synchronized fun toJson():JSONArray=JSONArray().apply{items().forEach{put(JSONObject()
        .put("id",it.id).put("name",it.name).put("size",it.size).put("createdAt",it.createdAt)
        .put("local",it.local).put("origin",it.origin?:JSONObject.NULL).put("pending",it.pending)
        .put("visibility", it.visibility).put("ownerId", it.ownerId ?: JSONObject.NULL))}}

    private fun load(){
        val json = runCatching {
            atomicIndex.openRead().bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val locals = json.optJSONArray("local") ?: JSONArray()
        var recoveredLocalBytes = 0L
        for (i in 0 until locals.length()) {
            runCatching {
                val entry = locals.getJSONObject(i)
                val id = entry.getString("id")
                val size = entry.getLong("size")
                val createdAt = entry.getLong("createdAt")
                require(id.matches(Regex("[a-f0-9]{64}")))
                require(size in 1..MAX_FILE_BYTES.toLong())
                require(createdAt in 1..(now + MAX_FUTURE_CLOCK_SKEW_MS))
                val file = fileFor(id)
                if (file.isFile && file.length() == size && digest(file) == id &&
                    id !in local && local.size < MAX_LOCAL_ITEMS &&
                    size <= MAX_STORAGE_BYTES - recoveredLocalBytes
                ) {
                    val revision = entry.optString("revision").takeIf { isValidRevision(it) } ?: newRevision()
                    val visibility = entry.optString("visibility", VISIBILITY_PUBLIC)
                    val ownerId = entry.optString("ownerId").takeIf { it.isNotBlank() && it != "null" }
                    require(visibility == VISIBILITY_PUBLIC || visibility == VISIBILITY_PRIVATE)
                    require(visibility != VISIBILITY_PRIVATE || ownerId?.let(::validOrigin) == true)
                    local[id] = Item(
                        id, safeName(entry.getString("name")), size, createdAt, true, null,
                        revision = revision, visibility = visibility, ownerId = ownerId
                    )
                    recoveredLocalBytes += size
                }
            }
        }

        val revokedEntries = json.optJSONArray("revocations") ?: JSONArray()
        for (i in 0 until revokedEntries.length()) {
            runCatching {
                val entry = revokedEntries.getJSONObject(i)
                val id = entry.getString("id")
                val origin = entry.getString("origin")
                val revision = entry.optString("revision", LEGACY_REVISION)
                val revokedAt = entry.getLong("revokedAt")
                require(id.matches(Regex("[a-f0-9]{64}")))
                require(validOrigin(origin))
                require(revision == LEGACY_REVISION || isValidRevision(revision))
                require(revokedAt in 1..(now + MAX_FUTURE_CLOCK_SKEW_MS))
                if (now - revokedAt <= REVOCATION_TTL_MS && revocations.size < MAX_REVOCATIONS) {
                    val revocation = Revocation(id, origin, revision, revokedAt)
                    revocations[revocationKey(revocation)] = revocation
                }
            }
        }

        val remotes = json.optJSONArray("remote") ?: JSONArray()
        for (i in 0 until remotes.length()) {
            runCatching {
                val entry = remotes.getJSONObject(i)
                val id = entry.getString("id")
                val origin = entry.getString("origin")
                val size = entry.getLong("size")
                val createdAt = entry.getLong("createdAt")
                val revision = entry.optString("revision", LEGACY_REVISION)
                val visibility = entry.optString("visibility", VISIBILITY_PUBLIC)
                val ownerId = entry.optString("ownerId").takeIf { it.isNotBlank() && it != "null" }
                require(visibility == VISIBILITY_PUBLIC || visibility == VISIBILITY_PRIVATE)
                require(visibility != VISIBILITY_PRIVATE || (ownerId == origin && validOrigin(origin)))
                require(id.matches(Regex("[a-f0-9]{64}")))
                require(validOrigin(origin))
                require(size in 1..MAX_FILE_BYTES.toLong())
                require(createdAt in 1..(now + MAX_FUTURE_CLOCK_SKEW_MS))
                require(now - createdAt <= REMOTE_TTL_MS)
                require(revision == LEGACY_REVISION || isValidRevision(revision))
                val revoked = if (revision == LEGACY_REVISION) hasRevocationFor(origin, id)
                    else hasRevocation(origin, id, revision)
                if (!revoked && !local.containsKey(id) && remote.size < MAX_REMOTE_ITEMS) {
                    remote[id] = Item(
                        id, safeName(entry.getString("name")), size, createdAt, false, origin,
                        revision = revision, visibility = visibility, ownerId = ownerId
                    )
                }
            }
        }

        val pendingEntries = json.optJSONArray("pending") ?: JSONArray()
        for (i in 0 until pendingEntries.length()) {
            val id = pendingEntries.optString(i)
            if (remote.containsKey(id) && pending.size < MAX_PENDING_DOWNLOADS) pending.add(id)
        }
        pruneRemote(now)
        pruneRevocations(now)
        pruneOrphanedFiles()
        runCatching { persist() }.onFailure { error ->
            android.util.Log.e(
                "MeshOfflineLibrary",
                "Recovered library index could not be persisted; keeping verified in-memory entries",
                error
            )
        }
    }

    private fun pruneOrphanedFiles() {
        val retainedIds = local.keys
        root.listFiles()?.forEach { file ->
            val name = file.name
            when {
                name.endsWith(".blob") -> {
                    val id = name.removeSuffix(".blob")
                    if (id.matches(Regex("[a-f0-9]{64}")) && id !in retainedIds) {
                        runCatching { file.delete() }
                    }
                }
                name.endsWith(".tmp") -> runCatching { file.delete() }
            }
        }
    }
    private fun snapshot(): CatalogueSnapshot = CatalogueSnapshot(
        LinkedHashMap(local), LinkedHashMap(remote), LinkedHashSet(pending), LinkedHashMap(revocations)
    )

    private fun restore(snapshot: CatalogueSnapshot) {
        local.clear(); local.putAll(snapshot.local)
        remote.clear(); remote.putAll(snapshot.remote)
        pending.clear(); pending.addAll(snapshot.pending)
        revocations.clear(); revocations.putAll(snapshot.revocations)
    }

    /** Roll back the in-memory catalogue and discard unindexed blobs if the durable commit fails. */
    private inline fun <T> mutateAndPersist(change: () -> T): T {
        val previous = snapshot()
        try {
            val result = change()
            val changed = local != previous.local || remote != previous.remote ||
                pending != previous.pending || revocations != previous.revocations
            if (changed) persist()
            return result
        } catch (error: Exception) {
            restore(previous)
            runCatching { pruneOrphanedFiles() }
            throw error
        }
    }

    private fun persist(){
        beforePersist()
        val json = JSONObject().put("local", JSONArray().apply {
            local.values.forEach { put(itemJson(it)) }
        }).put("remote", JSONArray().apply {
            remote.values.forEach { put(itemJson(it)) }
        }).put("pending", JSONArray().apply {
            pending.forEach { put(it) }
        }).put("revocations", JSONArray().apply {
            revocations.values.forEach { put(revocationJson(it)) }
        })
        val stream = atomicIndex.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            atomicIndex.finishWrite(stream)
        } catch (error: Exception) {
            atomicIndex.failWrite(stream)
            throw error
        }
    }
    private fun itemJson(item: Item): JSONObject = JSONObject()
        .put("id", item.id)
        .put("name", item.name)
        .put("size", item.size)
        .put("createdAt", item.createdAt)
        .put("local", item.local)
        .put("origin", item.origin ?: JSONObject.NULL)
        .put("pending", item.pending)
        .put("revision", item.revision)
        .put("visibility", item.visibility)
        .put("ownerId", item.ownerId ?: JSONObject.NULL)

    private fun revocationJson(value: Revocation): JSONObject = JSONObject()
        .put("id", value.id)
        .put("origin", value.origin)
        .put("revision", value.revision)
        .put("revokedAt", value.revokedAt)

    private fun ensureCapacity(incoming:Long){
        require(incoming in 1..MAX_FILE_BYTES.toLong())
        require(local.size<MAX_LOCAL_ITEMS&&local.values.sumOf{it.size}+incoming<=MAX_STORAGE_BYTES){
            "Offline library is full; remove an item before publishing or downloading more content"
        }
    }

    private fun requireQuota(incoming: Long) {
        val guard = quotaGuard ?: return
        val now = System.currentTimeMillis()
        require(guard(incoming, local.values.sumOf { it.size }, now)) {
            "Offline storage quota policy denied this publish/download request"
        }
    }
    private fun pruneRemote(now:Long){
        val expired=remote.values.filter {
            it.createdAt > now + MAX_FUTURE_CLOCK_SKEW_MS || now - it.createdAt > REMOTE_TTL_MS
        }.map{it.id}.toSet()
        remote.entries.removeAll{it.key in expired}
        if(expired.isNotEmpty())pending.removeAll(expired)
    }
    private fun namespaceFor(groupId:String):String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("meshnet-offline-library:$groupId".toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    companion object {
        const val MAX_FILE_BYTES=10*1024*1024
        const val MAX_STORAGE_BYTES=100L*1024L*1024L
        const val MAX_LOCAL_ITEMS=32
        const val MAX_REMOTE_ITEMS=256
        const val MAX_PENDING_DOWNLOADS=8
        const val MAX_REVOCATIONS=512
        const val MAX_REVOCATIONS_PER_ORIGIN=128
        const val VISIBILITY_PUBLIC = "PUBLIC"
        const val VISIBILITY_PRIVATE = "PRIVATE"
        const val UNASSIGNED_GROUP_ID = "0000000000000000000000000000000000000000000000000000000000000000"
        private const val LIBRARY_DIRECTORY = "meshnet-library"
        private const val LEGACY_REVISION="legacy"
        private const val MAX_NAME_CHARS=32
        private const val IO_BUFFER_BYTES=8192
        private const val REMOTE_TTL_MS=7L*24L*60L*60L*1000L
        private const val REVOCATION_TTL_MS=8L*24L*60L*60L*1000L
        private const val MAX_FUTURE_CLOCK_SKEW_MS=5L*60L*1000L

        /** Forgetting credentials intentionally removes all locally retained group namespaces. */
        fun clearAllNamespaces(context: Context) {
            val root = File(context.applicationContext.filesDir, LIBRARY_DIRECTORY)
            if (root.exists()) check(root.deleteRecursively()) { "Unable to remove offline-library namespaces" }
            check(root.mkdirs() || root.isDirectory) { "Unable to recreate offline-library root" }
        }
    }

    private fun pruneRevocations(now:Long) {
        val expired = revocations.values.filter { it.revokedAt > now + MAX_FUTURE_CLOCK_SKEW_MS || now - it.revokedAt > REVOCATION_TTL_MS }
            .map { revocationKey(it) }.toSet()
        revocations.keys.removeAll(expired)
        revocations.values.groupBy { it.origin }.values.forEach { ownerEntries ->
            val overflow = ownerEntries.size - MAX_REVOCATIONS_PER_ORIGIN
            if (overflow > 0) ownerEntries.sortedBy { it.revokedAt }.take(overflow).forEach { revocations.remove(revocationKey(it)) }
        }
        while (revocations.size > MAX_REVOCATIONS) {
            val oldest = revocations.values.minByOrNull { it.revokedAt } ?: break
            revocations.remove(revocationKey(oldest))
        }
    }

    private fun hasRevocation(origin:String,id:String,revision:String):Boolean =
        revocationKey(origin,id,revision) in revocations

    private fun hasRevocationFor(origin:String,id:String):Boolean =
        revocations.values.any { it.origin == origin && it.id == id }

    private fun clearRevocationsFor(origin:String,id:String) {
        val keys = revocations.values.filter { it.origin == origin && it.id == id }
            .map { revocationKey(it) }
        revocations.keys.removeAll(keys.toSet())
    }

    private fun revocationKey(value:Revocation):String = revocationKey(value.origin,value.id,value.revision)
    private fun revocationKey(origin:String,id:String,revision:String):String = "$origin:$id:$revision"
    private fun newRevision():String = UUID.randomUUID().toString().replace("-", "")
    private fun validOrigin(value:String):Boolean = value.matches(Regex("[A-Za-z0-9_-]{1,32}"))
    private fun isValidRevision(value:String):Boolean = value.matches(Regex("[a-f0-9]{32}"))

    private fun fileFor(id:String)=File(root,"$id.blob")
    private fun safeName(value:String):String{
        val safe=value.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"),"_").take(MAX_NAME_CHARS)
        return safe.takeIf{it.isNotBlank()&&it!="."&&it!=".."}?:"offline-content.bin"
    }
    private fun queryName(uri:Uri):String{
        if(uri.scheme=="file")return uri.lastPathSegment?:"offline-content.bin"
        return runCatching{appContext.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}}.getOrNull()?:"offline-content.bin"
    }
    private fun digest(file:File):String{
        val hash=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use{input->val buffer=ByteArray(IO_BUFFER_BYTES);while(true){val n=input.read(buffer);if(n<0)break;if(n>0)hash.update(buffer,0,n)}}
        return hash.digest().toHex()
    }
    private fun ByteArray.toHex()=joinToString(""){"%02x".format(it)}
}
