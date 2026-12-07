package com.estundnzettl.app.data.sync

import java.io.IOException

/** A short-lived, account-bound connection. IDs name immutable UTF-8 documents, never backups. */
interface EntrySyncTransport {
    suspend fun listIds(): Set<String>
    suspend fun read(id: String): String
    suspend fun publish(id: String, payload: String)
}

internal const val SYNC_NAME_PREFIX = "estundnzettl-entry-sync-v1-"
internal const val MAX_BATCH_BYTES = 4 * 1024 * 1024
internal const val MAX_BATCH_IDS = 50_000
private val uuid = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

internal fun batchName(id: String): String {
    require(uuid.matches(id)) { "Ungültige Sync-ID" }
    return "$SYNC_NAME_PREFIX$id.batch"
}

internal fun batchId(name: String): String? {
    if (!name.startsWith(SYNC_NAME_PREFIX) || !name.endsWith(".batch")) return null
    return name.removePrefix(SYNC_NAME_PREFIX).removeSuffix(".batch").takeIf(uuid::matches)
}

internal fun payloadBytes(payload: String): ByteArray {
    require(payload.length <= MAX_BATCH_BYTES) { "Sync-Datei zu groß" }
    return payload.encodeToByteArray(throwOnInvalidSequence = true).also {
        require(it.size <= MAX_BATCH_BYTES) { "Sync-Datei zu groß" }
    }
}

internal fun requireSame(expected: ByteArray, actual: ByteArray) {
    if (!expected.contentEquals(actual)) throw IOException("Widersprüchliche Inhalte für dieselbe Sync-ID")
}
