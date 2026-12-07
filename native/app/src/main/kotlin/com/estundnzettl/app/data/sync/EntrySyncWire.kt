package com.estundnzettl.app.data.sync

import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.core.calc.intervalPauseMinutes
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.PauseInterval
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// v1 is a closed protocol; don't start uploading future columns via a Room serializer.
internal val entryJson = Json { encodeDefaults = true }
private val clock = Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d|24:00")
private val hashPattern = Regex("[a-f0-9]{64}")
private const val HEX = "0123456789abcdef"
internal const val JOURNAL_BATCH_BYTES = 512 * 1024 // also stays within SQLite CursorWindow limits
internal const val JOURNAL_BATCH_COUNT = 128

internal fun digest(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray(throwOnInvalidSequence = true))
    return buildString(bytes.size * 2) {
        bytes.forEach { b -> append(HEX[(b.toInt() and 255) ushr 4]); append(HEX[b.toInt() and 15]) }
    }
}

@Serializable
internal data class EntryValue(
    val type: String, val date: String, val start: String?, val end: String?, val pause: Int,
    val project: String?, val code: Int?, val netDuration: Int, val overnight: Boolean,
    val pauseIntervals: List<PauseInterval>,
) {
    fun checkValid() {
        require(type in EntryType.entries.map { it.wireName }) { "Unknown entry type" }
        require(date.length == 10 && LocalDate.parse(date).toString() == date) { "Invalid entry date" }
        require((start == null || clock.matches(start)) && (end == null || clock.matches(end))) { "Invalid entry time" }
        require(project != "") { "Noncanonical empty project" }
        require(pause >= 0 && netDuration >= 0) { "Invalid entry duration" }
        if (pauseIntervals.isNotEmpty()) require(intervalPauseMinutes(start.orEmpty(), end.orEmpty(), pauseIntervals) == pause) {
            "Invalid entry pause intervals"
        }
    }

    fun toRow(id: Long) = EntryRow(id, type, date, start, end, pause, project, code, netDuration, overnight,
        pauseIntervals.takeIf { it.isNotEmpty() }?.let { entryJson.encodeToString(it) })
}

internal fun EntryRow.syncValue() = EntryValue(type, date, start?.ifEmpty { null }, end?.ifEmpty { null },
    pause, project?.ifEmpty { null }, code, netDuration, overnight,
    pauseIntervals?.let { entryJson.decodeFromString<List<PauseInterval>>(it) }.orEmpty())

/** A version is the SHA-256 of this canonical serialization. Equal seeds on different devices
 * are the same ancestor; parents express causality, never a clock or upload order. */
@Serializable
internal data class EntryRevision(
    val entryId: Long,
    val parents: List<String>,
    val value: EntryValue?,
    // Only the attachment guard needs a fresh identity: it can assert the same old value again.
    val assertion: String? = null,
) {
    fun version() = digest(entryJson.encodeToString(this))

    fun checkValid() {
        require(parents == parents.distinct().sorted() && parents.all(hashPattern::matches)) { "Invalid parents" }
        require(parents.isNotEmpty() || (value != null && assertion == null)) { "Invalid entry root" }
        if (assertion != null) require(UUID.fromString(assertion).toString() == assertion && value != null)
        value?.checkValid()
    }

    fun asNode(version: String) = SyncVersionRow(version, entryId, value?.let { entryJson.encodeToString(it) }, parents.singleOrNull(), true, false)
}

@Serializable
internal data class EntryBatch(val schema: Int, val id: String, val revisions: List<EntryRevision>) {
    fun checkValid(key: String) {
        require(schema == 1 && key == id && UUID.fromString(id).toString() == id) { "Invalid entry sync envelope" }
        require(revisions.size in 1..JOURNAL_BATCH_COUNT) { "Invalid entry sync batch length" }
        revisions.forEach(EntryRevision::checkValid)
    }
}

internal fun List<EntryRevision>.batches(): List<SyncBatchRow> {
    val result = mutableListOf<SyncBatchRow>()
    val part = mutableListOf<EntryRevision>()
    var size = 0
    fun flush() {
        if (part.isEmpty()) return
        val id = UUID.randomUUID().toString()
        val payload = entryJson.encodeToString(EntryBatch(1, id, part))
        check(payload.encodeToByteArray().size <= JOURNAL_BATCH_BYTES)
        result += SyncBatchRow(id, digest(payload), payload)
        part.clear()
        size = 0
    }
    for (revision in this) {
        val bytes = entryJson.encodeToString(revision).encodeToByteArray().size + 1
        require(bytes <= JOURNAL_BATCH_BYTES - 128) { "Entry too large for sync" }
        if (part.size == JOURNAL_BATCH_COUNT || size + bytes > JOURNAL_BATCH_BYTES - 128) flush()
        part += revision
        size += bytes
    }
    flush()
    return result
}

/** Conservative three-way merge: accounting inputs and derived minutes are one inseparable group.
 * Project text and the overnight marker do not affect those calculations. Never merge by time. */
internal fun mergeIndependent(base: EntryValue, values: List<EntryValue>): EntryValue? {
    fun <T> choose(initial: T, field: (EntryValue) -> T): List<T> =
        values.map(field).distinct().filterNot { it == initial }
    fun accounting(v: EntryValue) = v.copy(project = null, overnight = false)
    val account = choose(accounting(base), ::accounting)
    val project = choose(base.project) { it.project }
    val overnight = choose(base.overnight) { it.overnight }
    if (maxOf(account.size, project.size, overnight.size) > 1) return null
    return (account.firstOrNull() ?: accounting(base)).copy(
        project = if (project.isEmpty()) base.project else project.single(),
        overnight = overnight.firstOrNull() ?: base.overnight,
    )
}
