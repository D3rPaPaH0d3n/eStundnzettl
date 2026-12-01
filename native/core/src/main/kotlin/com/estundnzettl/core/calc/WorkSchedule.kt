package com.estundnzettl.core.calc

import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.*

fun UserData?.changeAt(date: String) = this?.workScheduleChanges?.lastOrNull { it.abDatum <= date }

fun UserData?.daysAt(date: String, locale: AppLocale?) = changeAt(date)?.days
    ?: this?.workDays?.takeIf { it.size == 7 } ?: (locale ?: getLocale(null)).defaultWorkDays

fun UserData.withSchedule(change: WorkScheduleChange, locale: AppLocale) = copy(
    implicitWorkDaysOrigin = implicitWorkDaysOrigin || workDays == null,
    workDays = workDays?.takeIf { it.size == 7 } ?: locale.defaultWorkDays,
    workScheduleChanges = (workScheduleChanges.filterNot { it.abDatum == change.abDatum } + change).sortedBy { it.abDatum },
)

/** Resolve the plan separately from the weekday (a partial period may look past its end). */
fun scheduledTarget(date: String, user: UserData?, locale: AppLocale?, config: CalculationConfig?, asOf: String = date) =
    getTargetMinutesForDate(date, user.daysAt(minOf(date, asOf), locale), locale, config)

fun scheduledWeekdayTarget(date: String, user: UserData?, locale: AppLocale?) =
    getWeekdayTargetMinutes(date, user.daysAt(date, locale), locale)
