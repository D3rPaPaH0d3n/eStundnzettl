package com.estundnzettl.core.calc

import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.PdfDisplayConfig
import com.estundnzettl.core.model.UserData
import java.time.LocalDate
import kotlin.test.*

class OnCallPeriodTest {
    private val friday = LocalDate.of(2026, 12, 18)
    private val user = UserData(workDays = listOf(0, 480, 480, 480, 480, 300, 0))
    private val form = EntryFormInput("on_call", "2026-12-18", "12:00", "06:00", 30, "old", 5,
        overnight = true, endDate = "2026-12-21")
    private fun save(input: EntryFormInput, entries: List<Entry> = emptyList()) =
        prepareEntryToSave(input, entries, user, emptyList(), entries.size + 1L)
    private fun saved(input: EntryFormInput, entries: List<Entry> = emptyList()) =
        assertIs<SaveEntryResult.Success>(save(input, entries)).entry
    private val duty = saved(form)
    private fun display(entries: List<Entry>) = deriveAppData(entries, user, 2026, 12, entries, friday)

    @Test fun fridayToMondayWithoutACallIsOnePeriodAndNoBooking() {
        assertEquals(EntryType.ON_CALL, duty.type)
        assertNull(duty.project)
        assertNull(duty.code)
        assertEquals(0, duty.pause)
        assertFalse(duty.overnight)
        assertEquals(0, duty.netDuration)
        assertEquals(0, computeExpectedNetDuration(duty, user))
        val month = display(listOf(duty))
        assertEquals(display(emptyList()), month.copy(onCallPeriods = emptyList()))
        val period = month.onCallPeriods.single()
        assertEquals(66 * 60, period.minutes)
        assertEquals(60 * 60, period.clip(friday.minusDays(4), friday.plusDays(2))?.minutes)
        assertEquals(6 * 60, period.clip(friday.plusDays(3), friday.plusDays(9))?.minutes)
        assertEquals(listOf(720, 1440, 1440, 360), (0L..3L).map {
            val date = friday.plusDays(it)
            period.clip(date, date)?.minutes
        })
    }

    @Test fun workAndDutyCanOverlapInEitherOrderButWorkStillCannotOverlapWork() {
        val call = EntryFormInput("work", "2026-12-19", "14:00", "14:45", 0, "Einsatz", 1)
        val work = saved(call, listOf(duty))
        assertEquals(45, work.netDuration)
        assertEquals(45, display(listOf(duty, work)).stats.work)
        assertEquals(display(listOf(work)).stats, display(listOf(duty, work)).stats)
        assertEquals(SaveEntryResult.Overlap, save(call, listOf(work, duty)))
        val late = saved(call.copy(formDate = form.formDate), listOf(duty))
        assertIs<SaveEntryResult.Success>(save(form, listOf(late)))
        assertEquals(duty.id, saved(form.copy(editingEntry = duty, endTime = "07:30"), listOf(duty, work)).id)
    }

    @Test fun endIsExclusiveAndPeriodsMustBePositiveAndDisjoint() {
        assertEquals(SaveEntryResult.InvalidOnCallRange, save(form.copy(endDate = form.formDate)))
        assertEquals(SaveEntryResult.InvalidOnCallRange, save(form.copy(endDate = null, endTime = "12:00")))
        assertEquals(SaveEntryResult.InvalidOnCallRange, save(form.copy(endTime = "25:00")))
        assertEquals(SaveEntryResult.OnCallOverlap, save(form.copy(formDate = "2026-12-19"), listOf(duty)))
        assertIs<SaveEntryResult.Success>(save(form.copy(formDate = "2026-12-21", startTime = "06:00", endTime = "07:00"), listOf(duty)))
        val midnight = saved(form.copy(endTime = "00:00"))
        assertNull(midnight.onCallPeriod()!!.clip(friday.plusDays(3), friday.plusDays(3)))
    }

    @Test fun acrossNewYearOriginalCanBeEditedAndArchiveHashFollowsVisibility() {
        val original = saved(form.copy(formDate = "2026-12-31", endDate = "2027-01-02"))
        val next = deriveAppData(emptyList(), user, 2027, 1, listOf(original), friday)
        val period = next.onCallPeriods.single()
        val jan = friday.withDayOfMonth(1).plusMonths(1)
        assertEquals(30 * 60, period.clip(jan, jan.plusDays(1))?.minutes)
        assertEquals(original, period.entry)
        assertTrue(filterEntriesForMonth(listOf(original), 2026, 12).isEmpty())
        fun hash(entries: List<Entry>, visible: Boolean) = hashMonthContent(entries, user, 2027, 1,
            config = getDefaultCalculationConfig(getLocale("at"), user.workDays)
                .copy(pdfDisplay = PdfDisplayConfig(showOnCall = visible)), currentDate = friday)
        assertNotEquals(hash(emptyList(), true), hash(listOf(original), true))
        assertEquals(hash(emptyList(), false), hash(listOf(original), false))
    }
}
