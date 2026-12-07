package com.estundnzettl.app.data.sync

import androidx.room.withTransaction
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString

data class SyncHistoryItem(
    val entryId: Long,
    val summary: String,
    val unread: Boolean,
    val alternatives: Map<String, String>,
    val timestamp: Long = 0,
)

/** An append-only, multi-value register for each numeric entry ID. Ordinary app writes don't
 * know about sync: capture them against the last *visible* value, never against unseen heads. */
class EntrySyncLedger(private val db: AppDatabase) {
    private val dao = db.entrySyncDao()

    suspend fun prepare(): Map<String, String> = db.withTransaction {
        captureLocal(historyText())
        dao.pending().associate { it.id to checkNotNull(it.pendingPayload) }
    }

    suspend fun knownBatchIds(): Set<String> = dao.confirmedIds().toSet()

    suspend fun acknowledge(ids: Set<String>) = db.withTransaction {
        ids.chunked(400).forEach { dao.acknowledge(it) }
    }

    /** Local data replacement only, never on a network failure or ordinary pause. */
    suspend fun clearLocalReplica() = db.withTransaction {
        dao.clearVersions(); dao.clearBatches(); dao.clearHistory()
    }

    suspend fun integrate(batches: Map<String, String>) = db.withTransaction {
        val words = historyText()
        captureLocal(words) // includes writes made while the worker was downloading
        val receipts = batches.keys.chunked(400).flatMap { dao.receipts(it) }.associate { it.id to it.digest }
        val incoming = mutableMapOf<String, EntryRevision>()
        val newReceipts = mutableListOf<SyncBatchRow>()
        for ((key, text) in batches) {
            require(text.length <= JOURNAL_BATCH_BYTES && text.encodeToByteArray().size <= JOURNAL_BATCH_BYTES) { "Batch too large" }
            val hash = digest(text)
            if (key in receipts) {
                check(receipts[key] == hash) { "Immutable sync batch changed" }
                continue
            }
            val batch = entryJson.decodeFromString<EntryBatch>(text)
            batch.checkValid(key)
            batch.revisions.forEach { incoming[it.version()] = it }
            newReceipts += SyncBatchRow(key, hash, null)
        }
        if (newReceipts.isEmpty()) return@withTransaction

        // Validate the entire closed graph (including cross-entry parent references) before
        // projecting ANY of it. A missing upload or unknown protocol cannot look like deletion.
        val references = buildSet { addAll(incoming.keys); incoming.values.forEach { addAll(it.parents) } }
        val known = references.chunked(400).flatMap { dao.known(it) }.associate { it.version to it.entryId }
        for (r in incoming.values) for (p in r.parents) {
            require((known[p] ?: incoming[p]?.entryId) == r.entryId) { "Missing or unrelated entry sync parent" }
        }
        val fresh = incoming.filterKeys { it !in known }
        if (fresh.isNotEmpty()) {
            // Insert first, then consume parents: ancestors and descendants may be listed in ANY order.
            dao.insertVersions(fresh.map { (version, r) -> r.asNode(version) })
            consume(fresh.values.flatMap { it.parents }.distinct())
            val assertions = mutableListOf<EntryRevision>()
            for (id in fresh.values.map { it.entryId }.distinct().sorted()) projectIncoming(id, words, assertions)
            saveOutbox(assertions)
        }
        dao.insertBatches(newReceipts)
    }

    private suspend fun projectIncoming(id: Long, words: HistoryText, assertions: MutableList<EntryRevision>) {
        val before = dao.visible(id)
        var heads = dao.heads(id)
        check(heads.isNotEmpty()) { "Invalid empty entry frontier" }
        val attached = dao.hasAttachments(id)
        if (attached && before?.value != null && heads.all { it.value == null }) {
            // Remote deletion cannot orphan local-only files. Assert the last displayed row as a
            // *sibling* of the delete. Include this protection in the outbox for all replicas.
            val keep = EntryRevision(id, listOf(before.version), decodeValue(before.value), UUID.randomUUID().toString())
            addLocal(keep)
            assertions += keep
            heads = dao.heads(id)
        }
        // Resolve independent sibling edits without involving the user. Deterministic parents and
        // body mean two replicas reaching this result offline create the identical revision.
        if (heads.size > 1 && heads.all { it.value != null } && heads.distinctBy { it.value }.size > 1) {
            val ancestor = heads.map { it.singleParent }.distinct().singleOrNull()?.let { dao.version(it) }
            val merged = ancestor?.value?.let { base ->
                mergeIndependent(decodeValue(base), heads.map { decodeValue(checkNotNull(it.value)) })
            }
            if (merged != null) {
                val revision = EntryRevision(id, heads.map { it.version }, merged)
                addLocal(revision)
                assertions += revision
                heads = dao.heads(id)
            }
        }
        // Keep this device's row during a genuine conflict. New replicas pick a deterministic
        // live version. No conflicted version disappears from the journal or comparison UI.
        val chosen = before?.let { old -> heads.firstOrNull { it.value == old.value } }
            ?: heads.firstOrNull { it.value != null } ?: heads.first()
        if (before?.value != chosen.value) {
            if (chosen.value == null) {
                check(!attached) { "Local attachments prevent entry deletion" }
                db.entryDao().deleteById(id)
            } else db.entryDao().upsert(decodeValue(chosen.value).toRow(id))
        }
        show(id, chosen.version)
        record(id, before?.value, chosen.value, heads, words, attached = attached, unread = true)
    }

    /** Discover inserts/edits/deletes (including the pre-existing local seed) in one snapshot. */
    private suspend fun captureLocal(words: HistoryText) {
        val prior = dao.visible().associateBy { it.entryId }
        val current = db.entryDao().getAll().associateBy { it.id }
        val emitted = mutableListOf<EntryRevision>()
        for (id in prior.keys + current.keys) {
            val before = prior[id]
            check(before?.head != false) { "Invalid local sync projection" }
            val value = current[id]?.syncValue()
            val encoded = value?.let { entryJson.encodeToString(it) }
            if (encoded == before?.value) continue
            val heads = dao.heads(id)
            check((before == null) == heads.isEmpty()) { "Missing local sync projection" }
            // A form edit of the displayed branch isn't an explicit decision about the others.
            val parents = heads.filter { it.value == before?.value }.map { it.version }
            val rev = EntryRevision(id, parents, value)
            val version = addLocal(rev)
            emitted += rev
            show(id, version)
            if (heads.map { it.value }.distinct().size > 1) {
                record(id, before?.value, encoded, dao.heads(id), words, attached = dao.hasAttachments(id), unread = false)
            }
        }
        saveOutbox(emitted)
    }

    /** Commit resolution only for the exact frontier the user saw. If an edit raced the dialog,
     * keep that edit (and its updated dialog) and reject the stale decision outside the transaction. */
    suspend fun resolve(entryId: Long, version: String) {
        val failure = db.withTransaction {
            val words = historyText()
            captureLocal(words)
            val heads = dao.heads(entryId)
            val choice = choices(heads)[version] ?: return@withTransaction "Conflict changed; review its current versions"
            val attached = dao.hasAttachments(entryId)
            if (choice.value == null && attached) return@withTransaction "Remove local attachments before choosing deletion"
            val before = dao.visible(entryId)
            val r = EntryRevision(entryId, heads.map { it.version }, choice.value?.let(::decodeValue))
            val merged = addLocal(r)
            if (choice.value == null) db.entryDao().deleteById(entryId)
            else db.entryDao().upsert(decodeValue(choice.value).toRow(entryId))
            show(entryId, merged)
            saveOutbox(listOf(r))
            record(entryId, before?.value, choice.value, dao.heads(entryId), words, attached, unread = false, resolved = true)
            null
        }
        check(failure == null) { failure.orEmpty() }
    }

    private suspend fun addLocal(revision: EntryRevision): String {
        revision.checkValid()
        val version = revision.version()
        dao.insertVersions(listOf(revision.asNode(version)))
        consume(revision.parents)
        return version
    }

    private suspend fun consume(parents: List<String>) = parents.chunked(400).forEach { dao.consume(it) }

    private suspend fun show(id: Long, version: String) {
        dao.clearVisible(id)
        check(dao.show(version) == 1) { "Entry sync projection is not a head" }
    }

    private suspend fun saveOutbox(revisions: List<EntryRevision>) {
        if (revisions.isNotEmpty()) dao.insertBatches(revisions.batches())
    }

    private suspend fun historyText(): HistoryText {
        val lang = SettingsRepository(db.settingsDao()).getString(SettingsRepository.Keys.LANGUAGE) ?: Locale.getDefault().language
        return HistoryText(lang == "en")
    }

    private suspend fun record(id: Long, before: String?, after: String?, heads: List<SyncVersionRow>, words: HistoryText,
        attached: Boolean, unread: Boolean, resolved: Boolean = false) {
        val variants = choices(heads).mapValues { (_, r) -> words.display(r.value, attached, full = true) }
        val summary = words.summary(id, before, after, heads.firstNotNullOfOrNull { it.value }, variants.isNotEmpty(), resolved)
        val encodedChoices = variants.takeUnless { it.isEmpty() }?.let { entryJson.encodeToString(it) }
        require(encodedChoices == null || encodedChoices.encodeToByteArray().size <= JOURNAL_BATCH_BYTES) { "Too many concurrent entry variants" }
        dao.retireChoices(id)
        dao.record(SyncHistoryRow(entryId = id, timestamp = System.currentTimeMillis(), summary = summary, unread = unread,
            choices = encodedChoices))
    }

    fun observeHistory(): Flow<List<SyncHistoryItem>> = dao.observeHistory().map { rows ->
        rows.map { SyncHistoryItem(it.entryId, it.summary, it.unread, it.choices?.let { json ->
            entryJson.decodeFromString<Map<String, String>>(json)
        }.orEmpty(), it.timestamp) }
    }

    suspend fun markRead() = dao.markRead()
}

private fun decodeValue(raw: String) = entryJson.decodeFromString<EntryValue>(raw)

/** Choices are opaque, bound to the exact frontier, not merely the selected version. */
private fun choices(heads: List<SyncVersionRow>): Map<String, SyncVersionRow> {
    val variants = heads.distinctBy { it.value }
    if (variants.size <= 1) return emptyMap()
    val frontier = digest(heads.joinToString(",") { it.version }) // DAO guarantees sorted order
    return variants.associateBy { "$frontier:${it.version}" }
}

private class HistoryText(private val en: Boolean) {
    fun display(raw: String?, attached: Boolean = false, full: Boolean = false): String {
        if (raw == null) return when {
            attached && en -> "Deleted (remove local attachments before choosing this version)"
            attached -> "Gelöscht (vor der Auswahl lokale Anhänge entfernen)"
            en -> "Deleted"
            else -> "Gelöscht"
        }
        val v = decodeValue(raw)
        val type = when (v.type) {
            "work" -> if (en) "Work" else "Arbeit"
            "day_off" -> if (en) "Day off" else "Frei"
            "time_comp" -> if (en) "Time off in lieu" else "Zeitausgleich"
            "sick" -> if (en) "Sick leave" else "Krank"
            "vacation" -> if (en) "Vacation" else "Urlaub"
            "public_holiday" -> if (en) "Public holiday" else "Feiertag"
            else -> v.type
        }
        val project = v.project?.let { if (full || it.length <= 640) it else it.take(480) + " … " + it.takeLast(120) }
        val breaks = if (full) v.pauseIntervals else v.pauseIntervals.take(12)
        val intervals = breaks.joinToString { "${it.start}–${it.end}" } + if (breaks.size < v.pauseIntervals.size) " … (${v.pauseIntervals.size})" else ""
        return listOfNotNull(v.date, type, project, if (v.start != null || v.end != null) "${v.start ?: "?"}–${v.end ?: "?"}" else null,
            "${v.netDuration} min", if (v.pause != 0) "${if (en) "Break" else "Pause"} ${v.pause} min" else null,
            intervals.ifEmpty { null },
            v.code?.let { "Code $it" }, if (v.overnight) (if (en) "Overnight" else "Nächtigung") else null).joinToString(" · ")
    }

    fun summary(id: Long, before: String?, after: String?, live: String?, conflict: Boolean, resolved: Boolean): String {
        val action = when {
            conflict -> if (en) "Conflicting versions" else "Widersprüchliche Versionen"
            resolved -> if (en) "Conflict resolved" else "Konflikt gelöst"
            after == null -> if (en) "Deleted" else "Gelöscht"
            before == null -> if (en) "Added" else "Hinzugefügt"
            else -> if (en) "Updated" else "Geändert"
        }
        val detail = when {
            resolved && after == null -> listOfNotNull(before?.let { display(it) }, display(null)).joinToString(" → ")
            !conflict && before != null && after != null && before != after -> "${display(before)} → ${display(after)}"
            after != null || before != null || live != null -> display(after ?: before ?: live)
            else -> "#${id}"
        }
        return "$action: $detail"
    }
}
