package com.estundnzettl.app

import com.estundnzettl.core.calc.deriveAppData
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.UserData
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DashboardEntrySnapshotTest {
    private val date = LocalDate.of(2026, 6, 15) // Monday, 510 minutes scheduled.
    private val sick = Entry(EntryId.of(1L), type = EntryType.SICK, date = date.toString(), netDuration = 510)
    private val work = Entry(EntryId.of(2L), date = date.toString(), start = "08:00", end = "11:00", netDuration = 180)

    private fun month(absence: Entry): MainUiState {
        val originals = listOf(absence, work)
        val data = deriveAppData(originals, UserData(workDays = listOf(0, 510, 0, 0, 0, 0, 0)),
            date.year, date.monthValue, today = date, locale = getLocale("at"))
        return MainUiState(appData = data, dashboardOriginals = originals)
    }

    @Test fun `action captures original minutes from its own render even if a newer render looks identical`() {
        val first = month(sick)
        val shown = first.appData!!.entriesWithHolidays.single { it.id == sick.id }
        assertEquals(330, shown.netDuration)

        val selected = mutableListOf<Entry>()
        val pendingAction = first.dashboardEntryAction { selected += it }
        val changed = sick.copy(netDuration = 480)
        val next = month(changed)
        val shownNext = next.appData!!.entriesWithHolidays.single { it.id == sick.id }
        assertEquals(shown, shownNext)

        pendingAction(shown)
        next.dashboardEntryAction { selected += it }(shownNext)
        assertEquals(listOf(sick, changed), selected)
    }

    @Test fun `absent numeric and generated holiday ids never fall back to the display copy`() {
        val selected = mutableListOf<Entry>()
        val action = month(sick).dashboardEntryAction { selected += it }
        action(sick.copy(id = EntryId.of(3L)))
        action(sick.copy(id = EntryId.of("auto-holiday-$date"), type = EntryType.PUBLIC_HOLIDAY))
        assertTrue(selected.isEmpty())
    }
}
