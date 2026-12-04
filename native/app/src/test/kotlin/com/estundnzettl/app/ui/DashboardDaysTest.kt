package com.estundnzettl.app.ui

import com.estundnzettl.core.calc.MissingWorkDay
import com.estundnzettl.core.locale.LocaleCountry
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class DashboardDaysTest {
    @Test
    fun `month footer follows selected work region`() {
        assertEquals("dashboard.details.workedAt", monthWorkedLabelKey(LocaleCountry.AT))
        assertEquals("dashboard.details.workedDe", monthWorkedLabelKey(LocaleCountry.DE))
        for (country in listOf(LocaleCountry.CH, LocaleCountry.NEUTRAL)) {
            assertEquals("dashboard.details.worked", monthWorkedLabelKey(country))
        }
    }

    @Test
    fun `night shift carried over from prior month is not a missing day`() {
        val monday = LocalDate.of(2026, 6, 1)
        val days = dashboardWeeks(emptyList(), listOf(MissingWorkDay(monday, 480)), false, setOf(monday))
        val continuation = days.values.single().single()
        assertEquals(monday, continuation.date)
        assertEquals(null, continuation.missing)
        assertEquals(emptyList(), continuation.entries)
    }

    @Test
    fun `both directions order dates across ISO year boundary including missing weeks`() {
        fun entry(id: Long, date: String) = Entry(id = EntryId.of(id), date = date)
        val first = entry(1, "2024-12-30") // ISO week 1 of 2025
        val second = first.copy(id = EntryId.of(2))
        val entries = listOf(first, entry(3, "2024-12-23"), second)
        val missing = listOf("2024-12-16", "2024-12-31").map { MissingWorkDay(LocalDate.parse(it), 480) }
        val oldest = dashboardWeeks(entries, missing, oldestFirst = true)
        val newest = dashboardWeeks(entries, missing, oldestFirst = false)
        assertEquals(listOf(51, 52, 1), oldest.keys.toList())
        assertEquals(listOf(1, 52, 51), newest.keys.toList())
        assertEquals(listOf(16, 23, 30, 31), oldest.values.flatten().map { it.date.dayOfMonth })
        assertEquals(listOf(31, 30, 23, 16), newest.values.flatten().map { it.date.dayOfMonth })
        assertEquals(listOf(first, second), newest.getValue(1).last().entries)
    }
}
