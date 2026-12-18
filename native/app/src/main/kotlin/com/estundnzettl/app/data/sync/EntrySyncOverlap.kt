package com.estundnzettl.app.data.sync

import com.estundnzettl.core.calc.calculateRawDuration
import com.estundnzettl.core.calc.parseTime
import com.estundnzettl.core.calc.toAbsoluteRange
import com.estundnzettl.core.model.EntryType
import java.time.LocalDate
import java.util.TreeMap

/** Half-open calendar minutes, like the entry form. The overnight allowance is NOT a day
 * offset. Timeless and zero-length legacy rows give no evidence of an overlapping interval. */
internal data class EntrySpan(val start: Long, val end: Long, val onCall: Boolean = false) {
    fun overlaps(other: EntrySpan) = onCall == other.onCall && start < other.end && other.start < end
}

internal fun EntryValue.span(): EntrySpan? {
    if (start == null || end == null) return null
    val onCall = type == EntryType.ON_CALL.wireName
    if (!onCall && calculateRawDuration(start, end) <= 0) return null
    val day = LocalDate.parse(date).toEpochDay() * 1440
    if (onCall) {
        val lastDay = LocalDate.parse(endDate ?: return null).toEpochDay() * 1440
        return EntrySpan(day + parseTime(start), lastDay + parseTime(end), onCall = true)
    }
    val (from, to) = toAbsoluteRange(start, end)
    return EntrySpan(day + from, day + to)
}

/** A provisional, reversible display decision, NOT a merge. Each hidden row is paired with an
 * actual intersecting booked row. A–B–C chains never cause disjoint A and C to be deleted by
 * choosing a pair. Prefer local attachments, then a stable ID; neither means “true winner”. */
internal fun planHolds(spans: Map<Long, EntrySpan>, attached: Set<Long>): Map<Long, Long> {
    // A shift inside an on-call period must not hide either interval from its own neighbours.
    val shifts = TreeMap<Long, Long>()
    val periods = TreeMap<Long, Long>()
    return buildMap {
        for (id in spans.keys.sortedWith(compareBy<Long> { it !in attached }.thenBy { it })) {
            val span = spans.getValue(id)
            val booked = if (span.onCall) periods else shifts
            val other = booked.floorEntry(span.start)?.value?.takeIf { spans.getValue(it).overlaps(span) }
                ?: booked.ceilingEntry(span.start)?.value?.takeIf { spans.getValue(it).overlaps(span) }
            if (other == null) booked[span.start] = id else put(id, other)
        }
    }
}

internal fun overlapFrontier(a: List<SyncVersionRow>, b: List<SyncVersionRow>): String =
    digest((a + b).map { it.version }.sorted().joinToString(","))

internal fun overlapOption(frontier: String, version: String) = "overlap:$frontier:$version"
