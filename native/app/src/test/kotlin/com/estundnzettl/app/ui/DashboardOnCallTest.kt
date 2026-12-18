package com.estundnzettl.app.ui

import com.estundnzettl.core.calc.MissingWorkDay
import com.estundnzettl.core.calc.onCallPeriod
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

class DashboardOnCallTest {
    private val december = YearMonth.of(2026, 12)

    private fun period(id: Long, date: String, start: String, endDate: String, end: String) = checkNotNull(
        Entry(id = EntryId.of(id), type = EntryType.ON_CALL, date = date, start = start, endDate = endDate, end = end)
            .onCallPeriod(),
    )

    @Test
    fun `weekend spans two weeks and keeps the Saturday callout separate`() {
        val duty = period(1, "2026-12-18", "12:00", "2026-12-21", "06:00")
        val callout = Entry(id = EntryId.of(2), date = "2026-12-19", start = "14:00", end = "14:45", netDuration = 45)
        val month = dashboardOnCall(december, listOf(duty))
        val weeks = dashboardWeeks(listOf(callout), emptyList(), oldestFirst = true, monthOnCall = month)
        val days = weeks.values.flatten()

        assertEquals(66 * 60, month.single().monthPart.minutes)
        assertEquals(mapOf(51 to 60 * 60, 52 to 6 * 60), weeks.mapValues { (_, week) ->
            week.sumOf { day -> day.onCall.single().minutes }
        })
        assertEquals(listOf(18, 19, 20, 21), days.map { it.date.dayOfMonth })
        assertEquals(listOf(720, 1440, 1440, 360), days.map { it.onCall.single().minutes })
        assertEquals(listOf(callout), days.flatMap { it.entries })
        assertFalse(days.last().hasRegularData)
        days.forEach { assertSame(duty.entry, it.onCall.single().entry) }
    }

    @Test
    fun `month limits and midnight keep only touched days and preserve missing work`() {
        val incoming = period(1, "2026-11-30", "18:00", "2026-12-01", "06:00")
        val toMidnight = period(2, "2026-12-01", "12:00", "2026-12-02", "00:00")
        val outgoing = period(3, "2026-12-31", "20:00", "2027-01-01", "06:00")
        val month = dashboardOnCall(december, listOf(outgoing, toMidnight, incoming))
        val missing = MissingWorkDay(LocalDate.of(2026, 12, 1), 480)
        val days = dashboardWeeks(emptyList(), listOf(missing), oldestFirst = false, monthOnCall = month).values.flatten()

        assertEquals(listOf(6 * 60, 12 * 60, 4 * 60), month.map { it.monthPart.minutes })
        assertEquals(listOf(31, 1), days.map { it.date.dayOfMonth })
        assertEquals(missing, days.last().missing)
        assertEquals(listOf(incoming.entry, toMidnight.entry), days.last().onCall.map { it.entry })
        assertSame(outgoing, month.last().original)
    }
}
