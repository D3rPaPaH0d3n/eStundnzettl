package com.estundnzettl.core.calc

import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.AutoPauseRule
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.PauseInterval
import com.estundnzettl.core.model.SickOnWorkDayMode
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * Port der handleSaveEntry-Semantik aus useEntryActions.ts als UI-freie Tests.
 */
class EntrySaveTest {

    private val noWorkDays = UserData(workDays = null)
    private val codes = listOf(WorkCode(1, "01 - Arbeit"), WorkCode(19, "19 - Fahrzeit"))

    private fun form(
        entryType: String = "work",
        start: String = "08:00",
        end: String = "17:00",
        pause: Int = 30,
        date: String = "2024-01-02",
        project: String = "Projekt X",
        code: Int = 1,
        manual: Boolean = false,
        editing: Entry? = null,
    ) = EntryFormInput(entryType, date, start, end, pause, project, code, manual, editing)

    @Test
    fun `night breaks replace duration and auto pause, even out of order`() {
        val intervals = listOf(PauseInterval("02:00", "02:15"), PauseInterval("23:55", "00:15"))
        val input = form(start = "22:00", end = "06:00", pause = 45).copy(pauseIntervals = intervals)
        val config = getDefaultCalculationConfig(getLocale("neutral"), null).copy(autoPauseRules = listOf(AutoPauseRule(360, 60)))
        val entry = assertIs<SaveEntryResult.Success>(prepareEntryToSave(input, emptyList(), noWorkDays, codes, 1, config = config)).entry
        assertEquals(35, entry.pause)
        assertEquals(445, entry.netDuration)
        assertEquals(intervals, entry.pauseIntervals)
    }

    @Test
    fun `invalid and overlapping breaks are rejected but adjacent breaks are valid`() {
        val input = form(start = "22:00", end = "06:00").copy(pauseIntervals = listOf(PauseInterval("23:55", "00:15")))
        for (invalid in listOf(PauseInterval("00:00", "01:00"), PauseInterval("06:00", "06:15"),
            PauseInterval("20:00", "22:30"), PauseInterval("01:00", "01:00"), PauseInterval("04:00", "03:00"),
            PauseInterval("25:00", "25:30"))) {
            assertIs<SaveEntryResult.InvalidPause>(prepareEntryToSave(input.copy(pauseIntervals = input.pauseIntervals + invalid), emptyList(), noWorkDays, codes, 1))
        }
        assertEquals(30, intervalPauseMinutes("22:00", "06:00", input.pauseIntervals + PauseInterval("00:15", "00:25")))
    }

    @Test
    fun `speichert Work-Eintrag mit Pause-Abzug und lastCode`() {
        val result = prepareEntryToSave(form(), emptyList(), noWorkDays, codes, newEntryId = 42)
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(EntryId.of(42L), success.entry.id)
        assertEquals(EntryType.WORK, success.entry.type)
        assertEquals(8 * 60 + 30, success.entry.netDuration)
        assertEquals(30, success.entry.pause)
        assertEquals("Projekt X", success.entry.project)
        assertEquals(1, success.entry.code)
        assertEquals(1, success.lastCodeToSave)
    }

    @Test
    fun `Start gleich Ende wird abgelehnt`() {
        val result = prepareEntryToSave(
            form(start = "08:00", end = "08:00"), emptyList(), noWorkDays, codes, 1,
        )
        assertIs<SaveEntryResult.StartEqualsEnd>(result)
    }

    @Test
    fun `Ueberlappung mit bestehendem Eintrag wird abgelehnt`() {
        val existing = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-02",
            start = "07:00", end = "12:00", netDuration = 300,
        )
        val result = prepareEntryToSave(
            form(start = "11:00", end = "15:00"), listOf(existing), noWorkDays, codes, 2,
        )
        assertIs<SaveEntryResult.Overlap>(result)
    }

    @Test
    fun `Nachtschicht und Fruehschicht am Folgetag werden abgelehnt`() {
        val night = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-01",
            start = "22:00", end = "06:00", netDuration = 480,
        )
        val result = prepareEntryToSave(
            form(date = "2024-01-02", start = "05:00", end = "13:00", pause = 0),
            listOf(night), noWorkDays, codes, 2,
        )
        assertIs<SaveEntryResult.Overlap>(result)
    }

    @Test
    fun `Schicht die genau am Ende der Nachtschicht beginnt ist erlaubt`() {
        val night = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-01",
            start = "22:00", end = "06:00", netDuration = 480,
        )
        val result = prepareEntryToSave(
            form(date = "2024-01-02", start = "06:00", end = "14:00", pause = 0),
            listOf(night), noWorkDays, codes, 2,
        )
        assertIs<SaveEntryResult.Success>(result)
    }

    @Test
    fun `Nachtschicht ohne Beruehrung des naechsten Arbeitstags ist erlaubt`() {
        val night = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-01",
            start = "22:00", end = "06:00", netDuration = 480,
        )
        val result = prepareEntryToSave(
            form(date = "2024-01-02", start = "08:00", end = "16:00", pause = 0),
            listOf(night), noWorkDays, codes, 2,
        )
        assertIs<SaveEntryResult.Success>(result)
    }

    @Test
    fun `beim Editieren zaehlt der eigene Eintrag nicht als Ueberlappung`() {
        val existing = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-02",
            start = "07:00", end = "12:00", netDuration = 300,
        )
        val result = prepareEntryToSave(
            form(start = "07:00", end = "13:00", editing = existing),
            listOf(existing), noWorkDays, codes, 2,
        )
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(EntryId.of(1L), success.entry.id) // ID bleibt erhalten
    }

    @Test
    fun `Drive wird als work mit Code 19 ohne Pause gespeichert, kein lastCode`() {
        val result = prepareEntryToSave(
            form(entryType = "drive", start = "08:00", end = "10:00", pause = 45, code = 19),
            emptyList(), noWorkDays, codes, 5,
        )
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(EntryType.WORK, success.entry.type)
        assertEquals(19, success.entry.code)
        assertEquals(0, success.entry.pause)
        assertEquals(120, success.entry.netDuration) // Pause ignoriert
        assertNull(success.lastCodeToSave)
    }

    @Test
    fun `Urlaub im Auto-Modus nutzt Tagessoll und deutsches Label`() {
        val result = prepareEntryToSave(
            form(entryType = "vacation", date = "2024-01-01"), // Montag → 510
            emptyList(), noWorkDays, codes, 7,
        )
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(EntryType.VACATION, success.entry.type)
        assertEquals(510, success.entry.netDuration)
        assertEquals("Urlaub", success.entry.project)
        assertNull(success.entry.start)
        assertNull(success.entry.code)
    }

    @Test
    fun `Krank im Manual-Modus persistiert Start und Ende`() {
        val result = prepareEntryToSave(
            form(entryType = "sick", start = "08:00", end = "12:00", manual = true),
            emptyList(), noWorkDays, codes, 8,
        )
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(EntryType.SICK, success.entry.type)
        assertEquals(240, success.entry.netDuration)
        assertEquals("08:00", success.entry.start)
        assertEquals("12:00", success.entry.end)
        assertEquals("Krank", success.entry.project)
    }

    @Test
    fun `Easy rejects special types and reserved travel codes`() {
        val easy = UserData(simpleMode = true)
        val unsupported = listOf("drive", "sick", "vacation", "day_off", "time_comp").map { form(entryType = it) } +
            listOf(form(code = WorkCodes.ARRIVAL), form(code = WorkCodes.DRIVE))
        unsupported.forEach { assertEquals(SaveEntryResult.RequiresProMode, prepareEntryToSave(it, emptyList(), easy, codes, 9)) }
    }

    @Test
    fun `Easy deducts only the entered pause even with active Pro rules`() {
        val easy = UserData(simpleMode = true)
        val config = getBlankCalculationConfig(null).copy(autoPauseRules = listOf(AutoPauseRule(360, 45)))
        for (pause in listOf(0, 20)) {
            val result = prepareEntryToSave(form(end = "16:00", pause = pause), emptyList(), easy, codes, 9, config = config)
            val saved = assertIs<SaveEntryResult.Success>(result)
            assertEquals(480 - pause, saved.entry.netDuration)
            assertNull(saved.entry.code)
            assertNull(saved.lastCodeToSave)
        }
    }

    @Test
    fun `Easy editing a project keeps historical net minutes and overnight marker`() {
        val old = Entry(EntryId.of(8L), EntryType.WORK, "2024-01-02", "08:00", "17:00",
            pause = 0, code = 1, netDuration = 495, overnight = true)
        val result = prepareEntryToSave(form(pause = 0, editing = old), listOf(old), UserData(simpleMode = true), codes, 9)
        val updated = assertIs<SaveEntryResult.Success>(result).entry
        assertEquals(old.copy(project = "Projekt X"), updated)
    }

    @Test
    fun `editing a timed break uses its minutes, not the inactive duration field`() {
        val lunch = listOf(PauseInterval("12:00", "12:30"))
        val base = form(end = "16:00", pause = 0)
        for (user in listOf(UserData(simpleMode = true), noWorkDays)) {
            fun save(input: EntryFormInput, previous: Entry? = null): Entry =
                assertIs<SaveEntryResult.Success>(prepareEntryToSave(input.copy(editingEntry = previous),
                    listOfNotNull(previous), user, codes, 9)).entry

            val original = save(base)
            assertEquals(480, original.netDuration)
            val withLunch = save(base.copy(pauseIntervals = lunch), original)
            assertEquals(30, withLunch.pause)
            assertEquals(lunch, withLunch.pauseIntervals)
            assertEquals(450, withLunch.netDuration)
            assertEquals(withLunch, save(base.copy(pauseIntervals = lunch))) // new entry, same inputs
            val durationOnly = save(base.copy(pauseDuration = 20), withLunch)
            assertEquals(emptyList(), durationOnly.pauseIntervals)
            assertEquals(460, durationOnly.netDuration)
            assertEquals(480, save(base, withLunch).netDuration)
        }
    }

    @Test
    fun `Easy preserves historical net only when the recorded times and breaks are unchanged`() {
        val lunch = listOf(PauseInterval("12:00", "12:30"))
        val old = Entry(EntryId.of(8L), EntryType.WORK, "2024-01-02", "08:00", "16:00",
            pause = 30, pauseIntervals = lunch, netDuration = 440)
        val input = form(end = "16:00", pause = 0, editing = old).copy(pauseIntervals = lunch)
        fun save(form: EntryFormInput) = assertIs<SaveEntryResult.Success>(
            prepareEntryToSave(form, listOf(old), UserData(simpleMode = true), codes, 9)).entry

        assertEquals(old.copy(project = input.project), save(input))
        assertEquals(450, save(input.copy(pauseIntervals = listOf(PauseInterval("13:00", "13:30")))).netDuration)
        assertEquals(450, save(input.copy(pauseDuration = 30, pauseIntervals = emptyList())).netDuration)
        assertEquals(390, save(input.copy(endTime = "15:00")).netDuration)
    }

    @Test
    fun `mixed sick day stores the full booking and caps only the credited duration`() {
        val existingWork = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-02",
            start = "06:00", end = "11:00", pause = 0,
            code = WorkCodes.OFFICE, netDuration = 300,
        )
        val result = prepareEntryToSave(
            form(entryType = "sick", date = "2024-01-02", start = "", end = ""),
            listOf(existingWork), noWorkDays, codes, 10,
        )
        val success = assertIs<SaveEntryResult.Success>(result)
        assertEquals(510, success.entry.netDuration)
        val credited = applyEffectiveDurations(listOf(existingWork, success.entry), noWorkDays)
        assertEquals(210, credited.single { it.type == EntryType.SICK }.netDuration) // 510 - 300
    }

    @Test
    fun `gemischter Krank-Tag im additiven Modus behaelt die Krankzeit`() {
        val existingWork = Entry(
            EntryId.of(1L), EntryType.WORK, "2024-01-02",
            start = "06:00", end = "11:00", pause = 0,
            code = WorkCodes.OFFICE, netDuration = 300,
        )
        val config = getDefaultCalculationConfig(getLocale("neutral"), null).copy(
            sickOnWorkDayMode = SickOnWorkDayMode.ADDITIVE,
        )
        val full = assertIs<SaveEntryResult.Success>(
            prepareEntryToSave(
                form(entryType = "sick", date = "2024-01-02", start = "", end = ""),
                emptyList(), noWorkDays, codes, 11, config = config,
            ),
        )
        val mixed = assertIs<SaveEntryResult.Success>(
            prepareEntryToSave(
                form(entryType = "sick", date = "2024-01-02", start = "", end = ""),
                listOf(existingWork), noWorkDays, codes, 12, config = config,
            ),
        )
        assertEquals(full.entry.netDuration, mixed.entry.netDuration)
    }

    // ─── getDefaultTimesForDate ──────────────────────────────

    @Test
    fun `Default-Zeiten schliessen an letzten Eintrag des Tages an`() {
        val entries = listOf(
            Entry(EntryId.of(1L), EntryType.WORK, "2024-01-02", "06:00", "10:00", netDuration = 240),
            Entry(EntryId.of(2L), EntryType.WORK, "2024-01-02", "10:00", "14:30", netDuration = 270),
        )
        assertEquals("14:30" to "14:30", getDefaultTimesForDate(entries, "2024-01-02"))
        assertEquals("06:00" to "16:30", getDefaultTimesForDate(entries, "2024-01-03"))
    }
}
