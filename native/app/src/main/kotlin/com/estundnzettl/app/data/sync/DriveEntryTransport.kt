package com.estundnzettl.app.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
internal fun SyncReply.obj() = Json.parseToJsonElement(text()).jsonObject
private val api = "https://www.googleapis.com/drive/v3/files".toHttpUrl()
private val jsonType = "application/json; charset=utf-8".toMediaType()

internal class DriveEntryTransport(private val http: SyncHttp) : EntrySyncTransport {
    // Remember IDs from THIS run's complete listing, avoiding a metadata lookup per incoming batch.
    private var listed: Map<String, Set<String>> = emptyMap()

    /** Drive permits several files with the same name; never choose the newest arbitrarily. */
    private suspend fun files(id: String? = null): Map<String, Set<String>> {
        val filter = if (id == null) "name contains '$SYNC_NAME_PREFIX'" else "name = '${batchName(id)}'"
        val base = api.newBuilder()
            .addQueryParameter("q", "'appDataFolder' in parents and trashed = false and $filter")
            .addQueryParameter("spaces", "appDataFolder").addQueryParameter("pageSize", "1000")
            .addQueryParameter("fields", "nextPageToken,incompleteSearch,files(id,name)").build()
        val tokens = mutableSetOf<String>()
        val byId = linkedMapOf<String, MutableSet<String>>()
        var page: String? = null
        do {
            val url = base.newBuilder().apply { page?.let { addQueryParameter("pageToken", it) } }.build()
            val obj = http.send(Request.Builder().url(url).build(), 1024 * 1024).requireStatus(200).obj()
            if (obj["incompleteSearch"]?.jsonPrimitive?.content == "true") throw IOException("Drive-Liste unvollständig")
            for (file in obj.getValue("files").jsonArray) {
                val name = file.jsonObject.string("name") ?: throw IOException("Drive-Dateiname fehlt")
                val found = batchId(name) ?: continue
                if (id != null && found != id) throw IOException("Unerwartete Drive-Datei")
                val fileId = file.jsonObject.string("id")?.takeIf { driveId.matches(it) }
                    ?: throw IOException("Ungültige Drive-Dateikennung")
                val copies = byId.getOrPut(found) { mutableSetOf() }
                copies.add(fileId)
                if (byId.size > MAX_BATCH_IDS || copies.size > 32) throw IOException("Drive-Liste zu groß")
            }
            page = obj.string("nextPageToken")
            if (page != null && (page.isBlank() || !tokens.add(page) || tokens.size > 1000)) {
                throw IOException("Ungültige Drive-Folgeseite")
            }
        } while (page != null)
        return byId
    }

    override suspend fun listIds(): Set<String> {
        val all = files()
        // Validate duplicates even for batches the coordinator already knows and won't download.
        for (copies in all.values) if (copies.size > 1) checkCopies(copies)
        listed = all
        return all.keys.toSet()
    }

    private suspend fun checkCopies(copies: Set<String>, expected: ByteArray? = null): ByteArray {
        if (copies.isEmpty()) throw IOException("Sync-Datei nicht gefunden")
        var reference = expected
        for (fileId in copies) {
            val url = api.newBuilder().addPathSegment(fileId).addQueryParameter("alt", "media").build()
            val bytes = http.send(Request.Builder().url(url).build(), MAX_BATCH_BYTES).requireStatus(200).bytes
            if (reference == null) reference = bytes else requireSame(reference, bytes)
        }
        return checkNotNull(reference)
    }

    override suspend fun read(id: String): String {
        batchName(id)
        val copies = listed[id] ?: files(id)[id].orEmpty()
        return checkCopies(copies).decodeToString(throwOnInvalidSequence = true)
    }

    override suspend fun publish(id: String, payload: String) {
        val name = batchName(id)
        val bytes = payloadBytes(payload)
        val existing = files(id)[id].orEmpty()
        if (existing.isNotEmpty()) { checkCopies(existing, bytes); return }
        // Create only; NEVER PATCH a Drive file. A lost POST response is reconciled by name and bytes.
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart("""{"name":"$name","parents":["appDataFolder"]}""".toRequestBody(jsonType))
            .addPart(bytes.toRequestBody(jsonType)).build()
        val create = Request.Builder().url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
            .post(body).build()
        val created = http.send(create, 8192).requireStatus(200, 201).obj().string("id")
            ?.takeIf { driveId.matches(it) } ?: throw IOException("Drive-Dateikennung fehlt")
        val copies = files(id)[id].orEmpty()
        // If Drive's listing is lagging, do not acknowledge this batch yet. A retry reconciles it.
        if (created !in copies) throw IOException("Neue Drive-Datei noch nicht sichtbar")
        // The successful create already identifies our exact multipart body. Only other concurrent
        // creates need downloading/byte comparison; don't download every device's own new data.
        val others = copies - created
        if (others.isNotEmpty()) checkCopies(others, bytes)
    }

    private companion object { val driveId = Regex("[a-zA-Z0-9_-]{1,256}") }
}
