package com.estundnzettl.app.pdf

import com.estundnzettl.core.calc.DateRange
import com.estundnzettl.core.calc.OnCallPeriod
import com.estundnzettl.core.calc.getWeekNumber
import com.estundnzettl.core.calc.getWeekRangeInMonth
import com.estundnzettl.core.calc.onCallPeriod
import com.estundnzettl.core.model.Entry
import java.time.LocalDate
import java.time.YearMonth

/** Use dates in the selected month, including ISO weeks belonging to an adjacent year. */
internal fun reportWeekRanges(month: YearMonth): Map<Int, DateRange> = buildMap {
    var day = month.atDay(1)
    while (day <= month.atEndOfMonth()) {
        val range = getWeekRangeInMonth(day, month.atDay(1))
        put(getWeekNumber(day), range)
        day = range.end.plusDays(1)
    }
}

internal fun availableReportWeeks(
    ranges: Map<Int, DateRange>,
    entries: List<Entry>,
    periods: List<OnCallPeriod>,
): List<Int> {
    val entryWeeks = entries.mapTo(mutableSetOf()) { getWeekNumber(LocalDate.parse(it.date)) }
    return ranges.filter { (week, range) ->
        week in entryWeeks || periods.any { it.clip(range.start, range.end) != null }
    }.keys.reversed()
}

private val Entry.reportTime get() = start.orEmpty().ifEmpty { "00:00" }

internal sealed interface ReportTableRow {
    enum class Background { DEFAULT, WHITE, ON_CALL }
    enum class Marker { START, END, DATE_ONLY }

    val time: String

    data class Record(val entry: Entry, val background: Background = Background.DEFAULT) : ReportTableRow {
        override val time get() = entry.reportTime
    }

    data class Band(val date: String, override val time: String = "", val marker: Marker = Marker.DATE_ONLY) : ReportTableRow
}

/** Decorations never become entries: balance, subtotals and documents still use the original list. */
internal fun ReportPdfInput.tableRows(showOnCall: Boolean): List<ReportTableRow> {
    if (!showOnCall || userData?.simpleMode == true || onCallPeriods.isEmpty()) {
        return entries.map { ReportTableRow.Record(it) }
    }
    val range = if (filterWeek == null) {
        DateRange(monthDate.atDay(1), monthDate.atEndOfMonth())
    } else {
        reportWeekRanges(monthDate)[filterWeek] ?: return emptyList()
    }
    val byDate = entries.groupBy { it.date }
    val periods = onCallPeriods.sortedBy { it.start }
    return buildList {
        var day = range.start
        while (day <= range.end) {
            val records = byDate[day.toString()].orEmpty()
            val bands = periods.mapNotNull { it.clip(day, day) }
            if (bands.isEmpty()) {
                records.forEach { add(ReportTableRow.Record(it)) }
            } else {
                addAll(bandRows(day, records, bands))
            }
            day = day.plusDays(1)
        }
    }
}

private fun bandRows(day: LocalDate, records: List<Entry>, bands: List<OnCallPeriod>): List<ReportTableRow> {
    val date = day.toString()
    val rows = mutableListOf<ReportTableRow>()
    // At midnight the last covered day ends at 24:00; do not add a day or week for 00:00.
    fun OnCallPeriod.until() = if (end.toLocalDate() == day) end.toLocalTime().toString() else "24:00"

    for (band in bands) {
        val original = band.entry.onCallPeriod() ?: continue
        if (band.start == original.start) {
            rows += ReportTableRow.Band(date, band.start.toLocalTime().toString(), ReportTableRow.Marker.START)
        }
        if (band.end == original.end) {
            rows += ReportTableRow.Band(date, band.until(), ReportTableRow.Marker.END)
        }
    }
    for (entry in records) {
        val time = entry.reportTime
        val active = bands.any { time >= it.start.toLocalTime().toString() && time < it.until() }
        val background = if (active) ReportTableRow.Background.ON_CALL else ReportTableRow.Background.WHITE
        rows += ReportTableRow.Record(entry, background)
    }
    // Stable sort: a boundary precedes work starting at the same minute.
    if (rows.isEmpty()) rows += ReportTableRow.Band(date)
    return rows.sortedBy { it.time }
}
