package com.estundnzettl.app.ui

import com.estundnzettl.core.calc.MissingWorkDay
import com.estundnzettl.core.calc.OnCallPeriod
import com.estundnzettl.core.calc.getWeekNumber
import com.estundnzettl.core.locale.LocaleCountry
import com.estundnzettl.core.model.Entry
import java.time.LocalDate
import java.time.YearMonth

internal data class DashboardDay(
    val date: LocalDate,
    val entries: List<Entry>,
    val missing: MissingWorkDay?,
    val overnightContinuation: Boolean,
    val onCall: List<OnCallPeriod>,
) {
    val hasRegularData: Boolean get() = entries.isNotEmpty() || missing != null || overnightContinuation
}

/** Keep the original bounds for editing and display, but count only this month's share. */
internal data class DashboardOnCall(val original: OnCallPeriod, val monthPart: OnCallPeriod)

internal fun dashboardOnCall(month: YearMonth, periods: List<OnCallPeriod>): List<DashboardOnCall> =
    periods.sortedBy { it.start }.mapNotNull { period ->
        period.clip(month.atDay(1), month.atEndOfMonth())?.let { DashboardOnCall(period, it) }
    }

/** Only display data from the selected month; ISO weeks follow their dates (including week 1 in December). */
internal fun dashboardWeeks(
    monthEntries: List<Entry>,
    missingDays: List<MissingWorkDay>,
    oldestFirst: Boolean,
    workedDates: Set<LocalDate> = emptySet(),
    monthOnCall: List<DashboardOnCall> = emptyList(),
): Map<Int, List<DashboardDay>> {
    val entries = monthEntries.groupBy { LocalDate.parse(it.date) }
    val missing = missingDays.associateBy { it.date }
    val onCall = mutableMapOf<LocalDate, MutableList<OnCallPeriod>>()
    for ((_, part) in monthOnCall) {
        var date = part.start.toLocalDate()
        while (date.atStartOfDay() < part.end) {
            part.clip(date, date)?.let { onCall.getOrPut(date) { mutableListOf() }.add(it) }
            date = date.plusDays(1)
        }
    }
    val dates = (entries.keys + missing.keys + workedDates + onCall.keys)
        .sortedWith(if (oldestFirst) naturalOrder() else reverseOrder())
    return dates.map { date ->
        DashboardDay(
            date = date,
            entries = entries[date].orEmpty(),
            missing = missing[date]?.takeUnless { date in workedDates },
            overnightContinuation = date in workedDates && date !in entries,
            onCall = onCall[date].orEmpty(),
        )
    }.groupBy { getWeekNumber(it.date) }
}

/** The selected work region chooses the key; translations decide whether to use dialect. */
internal fun monthWorkedLabelKey(country: LocaleCountry): String = when (country) {
    LocaleCountry.AT -> "dashboard.details.workedAt"
    LocaleCountry.DE -> "dashboard.details.workedDe"
    LocaleCountry.CH, LocaleCountry.NEUTRAL -> "dashboard.details.worked"
}
