package com.estundnzettl.app.ui

import com.estundnzettl.core.calc.MissingWorkDay
import com.estundnzettl.core.calc.getWeekNumber
import com.estundnzettl.core.locale.LocaleCountry
import com.estundnzettl.core.model.Entry
import java.time.LocalDate

internal data class DashboardDay(val date: LocalDate, val entries: List<Entry>, val missing: MissingWorkDay?)

/** Only display data from the selected month; ISO weeks follow their dates (including week 1 in December). */
internal fun dashboardWeeks(
    monthEntries: List<Entry>,
    missingDays: List<MissingWorkDay>,
    oldestFirst: Boolean,
    workedDates: Set<LocalDate> = emptySet(),
): Map<Int, List<DashboardDay>> {
    val entries = monthEntries.groupBy { LocalDate.parse(it.date) }
    val missing = missingDays.associateBy { it.date }
    val dates = (entries.keys + missing.keys + workedDates).sortedWith(if (oldestFirst) naturalOrder() else reverseOrder())
    return dates.map { date ->
        DashboardDay(date, entries[date].orEmpty(), missing[date]?.takeUnless { date in workedDates })
    }.groupBy { getWeekNumber(it.date) }
}

/** The selected work region chooses the key; translations decide whether to use dialect. */
internal fun monthWorkedLabelKey(country: LocaleCountry): String = when (country) {
    LocaleCountry.AT -> "dashboard.details.workedAt"
    LocaleCountry.DE -> "dashboard.details.workedDe"
    LocaleCountry.CH, LocaleCountry.NEUTRAL -> "dashboard.details.worked"
}
