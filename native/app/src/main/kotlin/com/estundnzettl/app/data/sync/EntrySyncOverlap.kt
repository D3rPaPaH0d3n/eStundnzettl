package com.estundnzettl.app.data.sync

import com.estundnzettl.core.calc.calculateRawDuration
import com.estundnzettl.core.calc.toAbsoluteRange
import java.time.LocalDate
import java.util.TreeMap

/** Half-open calendar minutes, like the entry form. The overnight allowance is NOT a day
 * offset. Timeless and zero-length legacy rows give no evidence of an overlapping interval. */
internal data class EntrySpan(val start: Long, val end: Long) {
    fun overlaps(other: EntrySpan) = start < other.end && other.start < end
}

internal fun EntryValue.span(): EntrySpan? {
    if (start == null || end == null || calculateRawDuration(start, end) <= 0) return null
    val day = LocalDate.parse(date).toEpochDay() * 1440
    val (from, to) = toAbsoluteRange(start, end)
    return EntrySpan(day + from, day + to)
}

/** A provisional, reversible display decision, NOT a merge. Each hidden row is paired with an
 * actual intersecting booked row. A–B–C chains never cause disjoint A and C to be deleted by
 * choosing a pair. Prefer local attachments, then a stable ID; neither means “true winner”. */
internal fun planHolds(spans: Map<Long, EntrySpan>, attached: Set<Long>): Map<Long, Long> {
    val booked = TreeMap<Long, Long>() // selected nonintersecting spans, indexed by start
    return buildMap {
        for (id in spans.keys.sortedWith(compareBy<Long> { it !in attached }.thenBy { it })) {
            val span = spans.getValue(id)
            val other = booked.floorEntry(span.start)?.value?.takeIf { spans.getValue(it).overlaps(span) }
                ?: booked.ceilingEntry(span.start)?.value?.takeIf { spans.getValue(it).overlaps(span) }
            if (other == null) booked[span.start] = id else put(id, other)
        }
    }
}

internal fun overlapFrontier(a: List<SyncVersionRow>, b: List<SyncVersionRow>): String =
    digest((a + b).map { it.version }.sorted().joinToString(","))

internal fun overlapOption(frontier: String, version: String) = "overlap:$frontier:$version"
