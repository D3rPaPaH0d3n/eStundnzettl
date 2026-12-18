package com.estundnzettl.app.data.sync

import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.core.backup.hasValidOnCallFields
import com.estundnzettl.core.calc.intervalPauseMinutes
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.PauseInterval
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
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

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class EntryValue(
    val type: String, val date: String, val start: String?, val end: String?, val pause: Int,
    val project: String?, val code: Int?, val netDuration: Int, val overnight: Boolean,
    val pauseIntervals: List<PauseInterval>,
    // Omit null even with encodeDefaults: existing revisions and demo fingerprints are immutable.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val endDate: String? = null,
) {
    fun checkValid(entryId: Long) {
        require(type in EntryType.entries.map { it.wireName }) { "Unknown entry type" }
        require(date.length == 10 && LocalDate.parse(date).toString() == date) { "Invalid entry date" }
        require((start == null || clock.matches(start)) && (end == null || clock.matches(end))) { "Invalid entry time" }
        require(project != "") { "Noncanonical empty project" }
        require(pause >= 0 && netDuration >= 0) { "Invalid entry duration" }
        if (type == EntryType.ON_CALL.wireName || endDate != null) {
            require(toRow(entryId).toDomain().hasValidOnCallFields()) { "Invalid on-call entry" }
        }
        if (pauseIntervals.isNotEmpty()) require(intervalPauseMinutes(start.orEmpty(), end.orEmpty(), pauseIntervals) == pause) {
            "Invalid entry pause intervals"
        }
    }

    fun toRow(id: Long) = EntryRow(id, type, date, start, end, pause, project, code, netDuration, overnight,
        pauseIntervals.takeIf { it.isNotEmpty() }?.let { entryJson.encodeToString(it) }, endDate = endDate)
}

internal fun EntryRow.syncValue() = EntryValue(type, date, start?.ifEmpty { null }, end?.ifEmpty { null },
    pause, project?.ifEmpty { null }, code, netDuration, overnight,
    pauseIntervals?.let { entryJson.decodeFromString<List<PauseInterval>>(it) }.orEmpty(), endDate = endDate)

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
        value?.checkValid(entryId)
    }

    fun asNode(version: String) = SyncVersionRow(version, entryId, value?.let { entryJson.encodeToString(it) }, parents.singleOrNull(), true, false)
}

/** These input heads are the two ORIGINAL records the user compared. Both the positive
 * assertion and the rejection travel together. Opposite offline decisions therefore leave
 * siblings (reviewable), not two unopposed tombstones. No attachment data goes on the wire. */
@Serializable
internal data class OverlapDecision(val kept: String, val skipped: String)

internal const val OVERLAP_FENCE_ID = "5ff5f0d7-9206-48ad-8561-20dafdd82e28"
internal val overlapFence = entryJson.encodeToString(EntryBatch(2, OVERLAP_FENCE_ID, emptyList()))

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class EntryBatch(val schema: Int, val id: String, val revisions: List<EntryRevision>,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val overlap: OverlapDecision? = null) {
    fun checkValid(key: String) {
        require(schema in 1..2 && key == id && UUID.fromString(id).toString() == id) { "Invalid entry sync envelope" }
        if (key == OVERLAP_FENCE_ID) {
            require(schema == 2 && revisions.isEmpty() && overlap == null) { "Invalid sync format marker" }
            return
        }
        require(revisions.size in 1..JOURNAL_BATCH_COUNT) { "Invalid entry sync batch length" }
        revisions.forEach(EntryRevision::checkValid)
        if (overlap != null) {
            require(schema == 2 && revisions.size == 2)
            val (keep, skip) = revisions
            require(keep.entryId != skip.entryId && keep.value != null && skip.value == null &&
                keep.assertion == null && skip.assertion == null && overlap.kept in keep.parents && overlap.skipped in skip.parents)
        }
    }

    fun stored(): SyncBatchRow {
        checkValid(id)
        val payload = entryJson.encodeToString(this)
        require(payload.encodeToByteArray().size <= JOURNAL_BATCH_BYTES) { "Entry batch too large for sync" }
        return SyncBatchRow(id, digest(payload), payload)
    }
}

internal fun List<EntryRevision>.batches(): List<SyncBatchRow> {
    val result = mutableListOf<SyncBatchRow>()
    val part = mutableListOf<EntryRevision>()
    var size = 0
    fun flush() {
        if (part.isEmpty()) return
        val id = UUID.randomUUID().toString()
        result += EntryBatch(2, id, part).stored()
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
    // A concurrent type switch must not carry a work edit (e.g. overnight) into an on-call period.
    if (values.any { it.endDate != null } && values.any { it.endDate == null }) return null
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
