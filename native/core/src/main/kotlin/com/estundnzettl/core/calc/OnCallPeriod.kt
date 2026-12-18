package com.estundnzettl.core.calc

import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryType
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/** Local wall-clock time, like a shift. Clipping never changes the editable original. */
data class OnCallPeriod(val entry: Entry, val start: LocalDateTime, val end: LocalDateTime) {
    val minutes: Int get() = Duration.between(start, end).toMinutes().toInt()

    fun clip(from: LocalDate, through: LocalDate): OnCallPeriod? {
        val first = maxOf(start, from.atStartOfDay())
        val limit = minOf(end, through.plusDays(1).atStartOfDay())
        return if (first < limit) copy(start = first, end = limit) else null
    }
}

fun Entry.onCallPeriod(): OnCallPeriod? {
    if (type != EntryType.ON_CALL || endDate == null || start == null || end == null ||
        start.length != 5 || end.length != 5 || date.length != 10 || endDate.length != 10
    ) return null
    return try {
        val from = LocalDateTime.parse(date + "T" + start)
        val until = LocalDateTime.parse(endDate + "T" + end)
        if (from < until) OnCallPeriod(this, from, until) else null
    } catch (_: DateTimeParseException) {
        null
    }
}

/** Include periods starting in a previous month, not those ending exactly at midnight on day one. */
fun List<Entry>.onCallPeriods(from: LocalDate, through: LocalDate): List<OnCallPeriod> {
    val start = from.atStartOfDay()
    val end = through.plusDays(1).atStartOfDay()
    return asSequence().mapNotNull { it.onCallPeriod() }
        .filter { it.start < end && it.end > start }.sortedBy { it.start }.toList()
}
