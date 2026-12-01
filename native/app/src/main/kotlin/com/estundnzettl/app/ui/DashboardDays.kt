package com.estundnzettl.app.ui

import com.estundnzettl.core.calc.MissingWorkDay
import com.estundnzettl.core.calc.getWeekNumber
import com.estundnzettl.core.model.Entry
import java.time.LocalDate

internal data class DashboardDay(val date: LocalDate, val entries: List<Entry>, val missing: MissingWorkDay?)

/** Only display data from the selected month; ISO weeks follow their dates (including week 1 in December). */
internal fun dashboardWeeks(
    monthEntries: List<Entry>,
    missingDays: List<MissingWorkDay>,
    oldestFirst: Boolean,
): Map<Int, List<DashboardDay>> {
    val entries = monthEntries.groupBy { LocalDate.parse(it.date) }
    val missing = missingDays.associateBy { it.date }
    val dates = (entries.keys + missing.keys).sortedWith(if (oldestFirst) naturalOrder() else reverseOrder())
    return dates.map { DashboardDay(it, entries[it].orEmpty(), missing[it]) }.groupBy { getWeekNumber(it.date) }
}
