package com.estundnzettl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.data.sync.SyncHistoryItem
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.core.calc.WorkCodes
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

internal enum class SnapshotCaption { PROVISIONAL, CHOSEN, NOT_BOOKED, BEFORE, AFTER }

internal data class HistorySnapshot(
    val entry: Entry?,
    val note: String,
    val caption: SnapshotCaption? = null,
)

internal data class HistoryCards(
    val title: String,
    val choices: Map<String, HistorySnapshot> = emptyMap(),
    val cards: Collection<HistorySnapshot> = choices.values,
)

// The journal stores HistoryText snapshots, not references to today's (possibly deleted)
// entries. Decode the two existing formats for display only. Never reconstruct choice tokens.
private const val FIELD = " · "
private val entryPrefix = Regex("""^#(-?\d+) · """)
private val technicalId = Regex("""#-?\d+\b(?: · )?""")
private val pairBoundary = Regex("""\n(?=#-?\d+ · \d{4}-\d{2}-\d{2} · )""")
private val decisionBoundary = Regex("""\n(?=(?:Nicht gebucht|Not booked): #-?\d+ · )""")
private val changeBoundary = Regex(""" → (?=\d{4}-\d{2}-\d{2} · |Deleted$|Gelöscht$)""")
private val durationField = Regex(""" · (\d+) min(?= · |\n|$)""")
private val timeField = Regex("""(?:\d{1,2}:\d{2}|\?)–(?:\d{1,2}:\d{2}|\?)""")
private val breakField = Regex("""(?:Pause|Break) (\d+) min""")

internal fun SyncHistoryItem.historyCards(): HistoryCards {
    val overlap = alternatives.keys.any { it.startsWith("overlap:") }
    val heading = summary.substringBefore('\n').substringBefore(". ").substringBefore(": ").replace(technicalId, "").trim()
    if (alternatives.isNotEmpty()) {
        // Multiple holds can share a booked ID. Match it within this particular pair only.
        val booked = if (overlap) alternatives.entries.singleOrNull { it.value.startsWith("#$entryId$FIELD") }?.key else null
        return HistoryCards(heading, choices = alternatives.mapValues { (token, text) ->
            snapshot(text, entryId, if (token == booked) SnapshotCaption.PROVISIONAL else null)
        })
    }

    // Closed holds still contain their two original rows, but no longer have an active choice.
    val pair = summary.split(pairBoundary, limit = 3)
    if (pair.size == 3 && (pair.first().endsWith("#$entryId.") || pair.first().endsWith("#$entryId counts."))) {
        return HistoryCards(heading, cards = pair.drop(1).map { snapshot(it, entryId) })
    }
    val decision = summary.split(decisionBoundary, limit = 2)
    if (decision.size == 2) {
        return HistoryCards(heading, cards = listOf(
            snapshot(decision.first().substringAfter(": "), entryId, SnapshotCaption.CHOSEN),
            snapshot(decision.last().substringAfter(": "), entryId, SnapshotCaption.NOT_BOOKED),
        ))
    }
    val details = summary.substringAfter(": ", "")
    if (details == "#$entryId") return HistoryCards(heading)
    val change = details.split(changeBoundary, limit = 2)
    if (change.size == 2) {
        return HistoryCards(heading, cards = listOf(
            snapshot(change.first(), entryId, SnapshotCaption.BEFORE),
            snapshot(change.last(), entryId, SnapshotCaption.AFTER),
        ))
    }
    val single = snapshot(details, entryId)
    return if (single.entry != null) HistoryCards(heading, cards = listOf(single))
    else HistoryCards(summary.replace(technicalId, "").trim())
}

private fun snapshot(raw: String, eventId: Long, caption: SnapshotCaption? = null): HistorySnapshot {
    val prefix = entryPrefix.find(raw)
    val text = raw.removePrefix(prefix?.value.orEmpty())
    fun fallback() = HistorySnapshot(null, text.replace(technicalId, "").trim(), caption)

    // Projects are free text, including dots, arrows and line breaks. Anchor the optional
    // time range and structured suffix at the *last* recorded duration, never recalculate it.
    val duration = durationField.findAll(text).lastOrNull() ?: return fallback()
    val minutes = duration.groupValues[1].toIntOrNull() ?: return fallback()
    val fields = text.substring(0, duration.range.first).split(FIELD, limit = 3)
    val date = fields.first()
    try { LocalDate.parse(date) } catch (_: DateTimeParseException) { return fallback() }
    val type = when (fields.getOrNull(1)) {
        "Arbeit", "Work" -> EntryType.WORK
        "Frei", "Day off" -> EntryType.DAY_OFF
        "Zeitausgleich", "Time off in lieu" -> EntryType.TIME_COMP
        "Krank", "Sick leave" -> EntryType.SICK
        "Urlaub", "Vacation" -> EntryType.VACATION
        "Feiertag", "Public holiday" -> EntryType.PUBLIC_HOLIDAY
        else -> return fallback()
    }
    val projectAndTime = fields.getOrNull(2).orEmpty()
    val time = projectAndTime.substringAfterLast(FIELD).takeIf(timeField::matches)
    val project = if (time == null) projectAndTime else projectAndTime.substringBeforeLast(FIELD, "")
    val tail = text.substring(duration.range.last + 1)
    val extra = tail.substringBefore('\n').split(FIELD).filter { it.isNotBlank() }.toMutableList()
    val codeField = extra.firstOrNull { it.startsWith("Code ") }
    val code = codeField?.removePrefix("Code ")?.toIntOrNull()
    if (type == EntryType.WORK && codeField != null && code != null) extra.remove(codeField)
    val pauseField = extra.firstNotNullOfOrNull { breakField.matchEntire(it) }
    val pause = pauseField?.groupValues?.get(1)?.toIntOrNull()
    if (type == EntryType.WORK && code != WorkCodes.DRIVE && pauseField != null && pause != null) extra.remove(pauseField.value)
    val overnight = extra.remove("Nächtigung") || extra.remove("Overnight")
    val entry = Entry(
        id = EntryId.of(prefix?.groupValues?.get(1)?.toLongOrNull() ?: eventId),
        date = date, type = type, start = time?.substringBefore('–'), end = time?.substringAfter('–'),
        project = project.ifEmpty { null }, code = code, pause = pause ?: 0, netDuration = minutes, overnight = overnight,
    )
    // Keep exact pause intervals, attachment/deletion warnings and any unrecognized suffix.
    val note = listOf(extra.joinToString(FIELD), tail.substringAfter('\n', "")).filter { it.isNotBlank() }.joinToString("\n")
    return HistorySnapshot(entry, note, caption)
}

@Composable
internal fun HistoryEntryCard(snapshot: HistorySnapshot, workCodes: Map<Int, String>) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val entry = snapshot.entry
    val content: @Composable () -> Unit = {
        snapshot.caption?.let { caption ->
            val label = when (caption) {
                SnapshotCaption.PROVISIONAL -> t.t("entrySync.provisional")
                SnapshotCaption.CHOSEN -> t.t("entrySync.chosen")
                SnapshotCaption.NOT_BOOKED -> t.t("entrySync.notBooked")
                SnapshotCaption.BEFORE -> t.t("entrySync.before")
                SnapshotCaption.AFTER -> t.t("entrySync.after")
            }
            val active = caption == SnapshotCaption.PROVISIONAL || caption == SnapshotCaption.CHOSEN
            Text(
                label, color = if (active) colors.accent else colors.textSecondary,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().background(if (active) colors.accent.copy(alpha = 0.09f) else colors.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (entry != null) {
            val code = entry.code?.let { workCodes[it] ?: "${t.t("reports.columns.code")} $it" }
            DashboardEntryDetails(entry, code)
        }
        if (snapshot.note.isNotBlank()) {
            Text(
                snapshot.note, color = colors.textSecondary, fontSize = 13.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = if (entry == null) 12.dp else 0.dp),
            )
        }
    }
    if (entry == null) {
        AppCard { content() }
    } else {
        DashboardEntryCard(LocalDate.parse(entry.date), Locale.forLanguageTag(t.language), showYear = true) { content() }
    }
}
