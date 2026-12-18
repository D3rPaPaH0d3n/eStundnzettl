package com.estundnzettl.app.data.sync

import androidx.room.withTransaction
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.DemoReview
import com.estundnzettl.app.data.db.possibleDemo
import com.estundnzettl.app.data.db.reviewKey
import com.estundnzettl.app.data.db.refreshDemoReview
import com.estundnzettl.app.data.db.separateIds
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString

internal class DemoSyncPaused : IllegalStateException("Legacy example needs local review")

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
        val words = historyText()
        captureLocal(words)
        reconcileOverlaps(words)
        // Old offline clients may have staged immutable mixed batches. Do not edit them,
        // acknowledge them or publish any dependent revisions until the originals are safe.
        val approvals = db.demoReviewDao().all().filter { it.state == DemoReview.REAL }.associateBy { it.entryId }
        dao.pending().associate { batch ->
            val body = checkNotNull(batch.pendingPayload)
            for (revision in entryJson.decodeFromString<EntryBatch>(body).revisions) {
                val row = revision.value?.toRow(revision.entryId) ?: continue
                if (row.possibleDemo() && approvals[row.id]?.fingerprint != row.reviewKey()) throw DemoSyncPaused()
            }
            batch.id to body
        }
    }

    /** Also runs offline for paused, upgraded and never-bound installations. Do not seed a journal. */
    internal suspend fun inspectDemoRows(replan: Boolean = true) = db.withTransaction {
        if (db.refreshDemoReview().isNotEmpty() && replan && dao.hasVersions()) reconcileOverlaps(historyText())
    }

    /** Already inside the backup transaction. Do not initialize sync, seed revisions or
     * touch an unrelated replica left behind by an interrupted local restore. */
    internal suspend fun inspectDemoRowsForBackup() {
        val separate = db.refreshDemoReview().separateIds()
        if (separate.isEmpty() || dao.holds().none { it.bookedId in separate || it.heldId in separate }) return
        val stored = dao.storedEntries().associateBy { it.id }
        // Only repair a matching projection. A stale snapshot must never replace a good backup.
        check(dao.visible().all { node ->
            node.value?.let(::decodeValue) == stored[node.entryId]?.syncValue()
        }) { "Entry snapshot changed before backup" }
        reconcileOverlaps(historyText())
    }

    /** A local display/booking decision, not a deletion or a change to the cloud protocol. */
    internal suspend fun reviewDemo(shown: List<DemoReview>, real: Boolean) = db.withTransaction {
        require(shown.isNotEmpty() && (!real || shown.size == 1))
        val current = db.refreshDemoReview().associateBy { it.entryId }
        check(shown.all { current[it.entryId] == it }) { "Review changed" }
        if (real) {
            val id = shown.single().entryId
            val row = db.demoReviewDao().range(id, id).single()
            // Without a synced baseline a second overlapping booking would count twice.
            val span = row.syncValue().span()
            if (span != null && dao.visible(id) == null) {
                check(db.entryDao().getAll().none { it.id != id && it.syncValue().span()?.overlaps(span) == true }) {
                    "Review overlapping hours first"
                }
            }
        }
        for (review in shown) db.demoReviewDao().put(review.copy(state = if (real) DemoReview.REAL else DemoReview.SEPARATE))
        if (dao.hasVersions()) reconcileOverlaps(historyText())
    }

    suspend fun knownBatchIds(): Set<String> = dao.confirmedIds().toSet()

    suspend fun reviewExistingReplica() = db.withTransaction {
        if (dao.hasVersions()) {
            val words = historyText()
            captureLocal(words); reconcileOverlaps(words)
        }
    }

    suspend fun acknowledge(ids: Set<String>) = db.withTransaction {
        ids.chunked(400).forEach { dao.acknowledge(it) }
    }

    /** Local data replacement only, never on a network failure or ordinary pause. */
    suspend fun clearLocalReplica() = db.withTransaction {
        dao.clearHolds(); dao.clearVersions(); dao.clearBatches(); dao.clearHistory()
    }

    suspend fun integrate(batches: Map<String, String>) = db.withTransaction {
        val words = historyText()
        captureLocal(words) // includes writes made while the worker was downloading
        val receipts = batches.keys.chunked(400).flatMap { dao.receipts(it) }.associate { it.id to it.digest }
        val incoming = mutableMapOf<String, EntryRevision>()
        val newReceipts = mutableListOf<SyncBatchRow>()
        val decisions = mutableListOf<EntryBatch>()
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
            if (batch.overlap != null) decisions += batch
            newReceipts += SyncBatchRow(key, hash, null)
        }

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
        }
        // A quarantined import was deliberately NOT seeded. An unrelated old replica may
        // reuse that ID; never overwrite the unseeded local row (or turn it into a deletion).
        val separate = db.demoReviewDao().all().separateIds()
        for (id in fresh.values.map { it.entryId }.distinct().filter { it in separate }) {
            if (dao.visible(id) != null) continue
            val saved = db.demoReviewDao().range(id, id).single().syncValue()
            if (dao.heads(id).any { it.value == null || decodeValue(it.value) != saved }) throw DemoSyncPaused()
        }
        projectChanges(fresh.values.map { it.entryId }, decisions, words, unread = true)
        if (newReceipts.isNotEmpty()) dao.insertBatches(newReceipts)
        // Also runs on an IDLE first pull after upgrading a v4 preview that already counted both.
        reconcileOverlaps(words)
    }

    private suspend fun projectChanges(ids: List<Long>, decisions: List<EntryBatch>, words: HistoryText, unread: Boolean) {
        val pairs = decisions.map { batch ->
            val link = checkNotNull(batch.overlap)
            val keep = checkNotNull(dao.version(link.kept)); val skip = checkNotNull(dao.version(link.skipped))
            val (yes, no) = batch.revisions
            require(keep.entryId == yes.entryId && skip.entryId == no.entryId &&
                checkNotNull(keep.value) == entryJson.encodeToString(checkNotNull(yes.value)) &&
                decodeValue(keep.value).span()?.overlaps(checkNotNull(decodeValue(checkNotNull(skip.value)).span())) == true)
            // Only the two displayed values and explicitly disclosed deletion siblings can be
            // decided. A different live edit (even of this ID) must remain a reviewable head.
            for ((revision, seen) in listOf(yes to keep, no to skip)) {
                for (parent in revision.parents) {
                    val value = checkNotNull(dao.version(parent)).value
                    require(value == seen.value || value == null)
                }
            }
            keep to skip
        }
        val links = decisions.groupBy { it.revisions[1].entryId }
        // A late replica may receive A→B and B→C together. Follow only explicit, still-effective
        // rejection heads, never a coincidental time match. No destination/cycle/ambiguity:
        // the attachment guard below keeps the original row and raises a live/delete conflict.
        for (skipped in links.keys) {
            if (!dao.hasAttachments(skipped)) continue
            val seen = mutableSetOf<Long>()
            var id = skipped
            while (seen.add(id)) {
                val heads = dao.heads(id)
                if (heads.any { it.value != null }) {
                    if (id != skipped) dao.relinkAttachments(skipped, id)
                    break
                }
                val matches = links[id].orEmpty().filter { batch -> heads.any { it.version == batch.revisions[1].version() } }
                if (matches.isEmpty() || heads.any { row -> matches.none { it.revisions[1].version() == row.version } }) break
                id = matches.map { it.revisions[0].entryId }.distinct().singleOrNull() ?: break
            }
        }
        val explained = decisions.flatMap { batch -> batch.revisions.map { it.version() } }.toSet()
        val assertions = mutableListOf<EntryRevision>()
        for (id in ids.distinct().sorted()) projectIncoming(id, words, assertions, explained)
        saveOutbox(assertions)
        for ((keep, skip) in pairs) {
            dao.record(SyncHistoryRow(entryId = keep.entryId, timestamp = System.currentTimeMillis(),
                summary = words.decision(keep, skip), unread = unread, choices = null))
        }
    }

    private suspend fun projectIncoming(id: Long, words: HistoryText, assertions: MutableList<EntryRevision>, explained: Set<String>) {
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
        // Opposite pair decisions have a live and a rejected head for BOTH IDs. Expose both
        // live originals to the (single-booking) pair projection instead of losing the pair UI.
        val preferLive = attached || heads.any { it.version in explained }
        val chosen = before?.let { old -> heads.firstOrNull { it.value == old.value && (!preferLive || it.value != null) } }
            ?: heads.firstOrNull { it.value != null } ?: heads.first()
        if (before?.value != chosen.value) {
            if (chosen.value == null) {
                check(!attached) { "Local attachments prevent entry deletion" }
                db.entryDao().deleteById(id)
            } else db.entryDao().upsert(decodeValue(chosen.value).toRow(id))
        }
        show(id, chosen.version)
        if (heads.all { it.version in explained } && heads.distinctBy { it.value }.size == 1) dao.retireChoices(id)
        else record(id, before?.value, chosen.value, heads, words, attached = attached, unread = true)
    }

    /** Discover inserts/edits/deletes (including the pre-existing local seed) in one snapshot. */
    private suspend fun captureLocal(words: HistoryText) {
        val separate = db.refreshDemoReview().separateIds()
        val prior = dao.visible().associateBy { it.entryId }
        val current = dao.storedEntries().associateBy { it.id }
        val held = dao.holds().mapTo(mutableSetOf()) { it.heldId }
        val emitted = mutableListOf<EntryRevision>()
        for (id in prior.keys + current.keys) {
            val before = prior[id]
            check(before?.head != false) { "Invalid local sync projection" }
            if (id in separate) continue // raw rows stay present; exclusion is never a tombstone
            if (id in held && id !in current) {
                // A missing projection is not a request to destroy a held original. Repair it
                // locally; NEVER upload a tombstone for a row withheld from normal forms.
                before?.value?.let { db.entryDao().upsert(decodeValue(it).toRow(id)) }
                continue
            }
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

    private suspend fun reconcileOverlaps(words: HistoryText) {
        // Inspect the final projected values before releasing any holds. Existing real
        // shifts that used to lose to smaller example IDs become bookable again atomically.
        val separate = db.refreshDemoReview().separateIds()
        val selected = dao.visible().filterNot { it.entryId in separate }.associateBy { it.entryId }
        val attached = dao.attachedIds().toSet()
        val spans = selected.mapNotNull { (id, row) -> row.value?.let { decodeValue(it).span() }?.let { id to it } }.toMap()
        val planned = planHolds(spans, attached)
        val old = dao.holds().associateBy { it.heldId }
        for ((id, previous) in old) if (id !in planned) {
            dao.retireHold(previous.historyId); dao.release(id)
        }
        for ((id, bookedId) in planned) {
            val booked = selected.getValue(bookedId); val held = selected.getValue(id)
            val frontiers = mapOf(bookedId to dao.heads(bookedId), id to dao.heads(id))
            val frontier = digest(overlapFrontier(frontiers.getValue(bookedId), frontiers.getValue(id)) +
                listOf(booked.version, held.version).sorted().joinToString(","))
            val previous = old[id]
            if (previous?.bookedId != bookedId || previous.frontier != frontier) {
                if (previous != null) { dao.retireHold(previous.historyId); dao.release(id) }
                val options = listOf(booked, held).associate { row ->
                    overlapOption(frontier, row.version) to words.option(row, frontiers.getValue(row.entryId))
                }
                val labels = entryJson.encodeToString(options)
                require(labels.encodeToByteArray().size <= JOURNAL_BATCH_BYTES) { "Overlap evidence too large" }
                val event = dao.record(SyncHistoryRow(entryId = bookedId, timestamp = System.currentTimeMillis(), unread = true,
                    summary = words.overlap(booked, held), choices = labels))
                dao.hold(SyncHoldRow(id, bookedId, frontier, event))
            }
            // The booking queries omit held IDs. Neither the raw row nor its files are deleted.
        }
    }

    /** Commit resolution only for the exact frontier the user saw. If an edit raced the dialog,
     * keep that edit (and its updated dialog) and reject the stale decision outside the transaction. */
    suspend fun resolve(entryId: Long, version: String) {
        val failure = db.withTransaction {
            val words = historyText()
            captureLocal(words)
            reconcileOverlaps(words)
            if (entryId in db.demoReviewDao().all().separateIds()) return@withTransaction "Review separate entry first"
            if (version.startsWith("overlap:")) return@withTransaction resolveOverlap(entryId, version, words)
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
            reconcileOverlaps(words)
            null
        }
        check(failure == null) { failure.orEmpty() }
    }

    private suspend fun resolveOverlap(entryId: Long, token: String, words: HistoryText): String? {
        for (pair in dao.holds().filter { it.bookedId == entryId }) {
            val shown = listOf(checkNotNull(dao.visible(pair.bookedId)), checkNotNull(dao.visible(pair.heldId)))
            val keep = shown.singleOrNull { overlapOption(pair.frontier, it.version) == token } ?: continue
            val skip = shown.single { it != keep }
            suspend fun parents(row: SyncVersionRow) = dao.heads(row.entryId).filter { it.value == row.value || it.value == null }.map { it.version }
            val keepRev = EntryRevision(keep.entryId, parents(keep), decodeValue(checkNotNull(keep.value)))
            val skipRev = EntryRevision(skip.entryId, parents(skip), null)
            val revisions = listOf(keepRev, skipRev)
            // The very same choice made on two offline devices is the very same operation.
            val batchId = UUID.nameUUIDFromBytes(("overlap:" + revisions.joinToString(":") { it.version() } +
                ":${keep.version}:${skip.version}").encodeToByteArray()).toString()
            val batch = EntryBatch(2, batchId, revisions, OverlapDecision(keep.version, skip.version))
            val stored = batch.stored()
            revisions.forEach { addLocal(it) }
            dao.insertBatches(listOf(stored))
            projectChanges(revisions.map { it.entryId }, listOf(batch), words, unread = false)
            reconcileOverlaps(words)
            return null
        }
        return "Overlap changed; review its current versions"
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
    fun original(row: SyncVersionRow) = "#${row.entryId} · ${display(row.value, full = true)}"

    fun option(row: SyncVersionRow, heads: List<SyncVersionRow>) = buildString {
        append(original(row))
        if (heads.any { it.value == null }) append(if (en)
            "\nAlso marked deleted. Selecting this entry keeps it; selecting the other confirms its removal."
            else "\nAuch als gelöscht markiert. Wählst du diesen Eintrag, bleibt er; wählst du den anderen, wird die Entfernung bestätigt.")
        if (heads.any { it.value != null && it.value != row.value }) append(if (en)
            "\nOther edits of this ID stay open in history." else "\nWeitere Änderungen dieser ID bleiben im Verlauf zur Prüfung offen.")
    }

    fun overlap(booked: SyncVersionRow, held: SyncVersionRow): String {
        val note = if (en) "Overlapping time entries. For now only #${booked.entryId} counts."
            else "Zwei Zeiteinträge überschneiden sich. Vorläufig zählt nur #${booked.entryId}."
        return "$note\n#${booked.entryId} · ${display(booked.value)}\n#${held.entryId} · ${display(held.value)}"
    }

    fun decision(keep: SyncVersionRow, skip: SyncVersionRow): String = if (en)
        "Overlap reviewed. Chosen: ${original(keep)}\nNot booked: ${original(skip)}"
        else "Überschneidung geprüft. Gewählt: ${original(keep)}\nNicht gebucht: ${original(skip)}"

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
            "on_call" -> if (en) "On call" else "Bereitschaft"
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
        val time = when {
            v.endDate != null -> "${v.start} – ${v.endDate} ${v.end}"
            v.start != null || v.end != null -> "${v.start ?: "?"}–${v.end ?: "?"}"
            else -> null
        }
        return listOfNotNull(v.date, type, project, time, if (v.endDate == null) "${v.netDuration} min" else null,
            if (v.pause != 0) "${if (en) "Break" else "Pause"} ${v.pause} min" else null,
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
