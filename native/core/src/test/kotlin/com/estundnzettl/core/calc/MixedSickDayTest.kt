package com.estundnzettl.core.calc

import com.estundnzettl.core.backup.BackupIntegrity
import com.estundnzettl.core.backup.BackupSections
import com.estundnzettl.core.backup.analyzeBackupData
import com.estundnzettl.core.backup.composeBackupPayload
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.SickOnWorkDayMode
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkScheduleChange
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MixedSickDayTest {
    private val date = LocalDate.of(2026, 12, 10)
    private val locale = getLocale("at")
    private val user = UserData(workDays = listOf(0, 510, 510, 510, 510, 270, 0))
        .withSchedule(WorkScheduleChange("2026-12-11", listOf(0, 240, 240, 240, 240, 240, 0)), locale)
    private val config = getDefaultCalculationConfig(locale, user.workDays)
    private val work = EntryFormInput("work", date.toString(), "08:00", "11:00", 0, "Test", WorkCodes.OFFICE)
    private val sick = work.copy(entryType = "sick", startTime = "", endTime = "")

    private fun save(rows: List<Entry>, id: Long, input: EntryFormInput, rules: CalculationConfig = config): List<Entry> {
        val previous = rows.singleOrNull { it.id == EntryId.of(id) }
        val result = prepareEntryToSave(input.copy(editingEntry = previous), rows, user, emptyList(), id, locale, rules)
        val saved = assertIs<SaveEntryResult.Success>(result).entry
        return rows.filterNot { it.id == saved.id } + saved
    }

    private fun reload(rows: List<Entry>): List<Entry> {
        val json = composeBackupPayload(BackupSections(entries = rows), "test", "2026-12-10T12:00:00Z", "UTC")
        val restored = analyzeBackupData(Json.parseToJsonElement(json.toString()))
        assertEquals(BackupIntegrity.VERIFIED, restored.integrity)
        assertEquals(rows, restored.entries)
        return restored.entries
    }

    private fun assertDay(rows: List<Entry>, worked: Int, sick: Int, rules: CalculationConfig = config) {
        val credited = buildEntriesWithHolidays(rows, user, date.year, date.monthValue, date, locale, rules)
            .filter { it.date == date.toString() }
        val stats = calculatePeriodStats(credited, user, date, date, locale = locale, config = rules)
        assertEquals(510, stats.totalTarget) // use the plan on the booking date, not the later 240-minute day
        assertEquals(worked, stats.work)
        assertEquals(sick, stats.sick)
        assertEquals(worked + sick, stats.totalIst)
        assertEquals(stats.totalIst, calculateDisplayedDayMinutes(credited))
    }

    @Test
    fun `both booking orders refill a full day after work is shortened, extended and removed`() {
        val sickFirst = save(save(emptyList(), 2, sick), 1, work)
        val workFirst = save(save(emptyList(), 1, work), 2, sick)
        for (booked in listOf(sickFirst, workFirst)) {
            assertDay(booked, 180, 330)
            val restored = reload(booked)
            assertDay(restored, 180, 330)
            val shorter = save(restored, 1, work.copy(endTime = "10:00"))
            assertDay(shorter, 120, 390)
            // A separate drive is not worked time and does not eat into the sick credit.
            val withDrive = save(shorter, 3, work.copy(entryType = "drive", startTime = "18:00", endTime = "19:00"))
            assertDay(withDrive, 120, 390)
            val longer = save(reload(withDrive), 1, work.copy(endTime = "17:00"))
            assertDay(longer, 540, 0)
            assertDay(reload(longer).filterNot { it.id == EntryId.of(1L) }, 0, 510)
        }
    }

    @Test
    fun `explicit timed and ambiguous legacy sick minutes do not grow when work is shortened`() {
        val manual = sick.copy(startTime = "12:00", endTime = "13:15", specialManualMode = true)
        val mixed = save(save(emptyList(), 1, work), 2, manual)
        val partial = mixed.single { it.type == EntryType.SICK }
        assertEquals(75, partial.netDuration)
        // A pre-fix remainder (510 - 180) is indistinguishable from an explicit untimed 330-minute entry.
        val legacy = partial.copy(start = null, end = null, netDuration = 330)
        for (record in listOf(partial, legacy)) {
            val restored = reload(mixed.filter { it.type == EntryType.WORK } + record)
            val shorter = save(restored, 1, work.copy(endTime = "10:00"))
            assertDay(shorter, 120, record.netDuration)
            assertEquals(record, shorter.single { it.type == EntryType.SICK })
            val unchanged = save(shorter, 2, if (record.start == null) sick else manual)
            assertEquals(record, unchanged.single { it.type == EntryType.SICK })
            val recalculated = computeExpectedNetDuration(record, user, locale, config)
            if (record.start == null) assertNull(recalculated) else assertEquals(75, recalculated)
        }
    }

    @Test
    fun `explicitly switching to automatic books the whole day and reopening a credited copy keeps its origin`() {
        val manual = sick.copy(startTime = "12:00", endTime = "13:15", specialManualMode = true)
        val mixed = save(save(emptyList(), 1, work), 2, manual)
        val automatic = save(mixed, 2, sick.copy(code = WorkCodes.DRIVE)) // inactive work code in the form
        val raw = automatic.single { it.type == EntryType.SICK }
        assertEquals(510, raw.netDuration)
        assertNull(raw.start)
        assertNull(raw.end)
        val displayed = applyEffectiveDurations(automatic, user, locale, config).single { it.id == raw.id }
        assertEquals(330, displayed.netDuration)
        val result = prepareEntryToSave(sick.copy(editingEntry = displayed), automatic, user, emptyList(), 3, locale, config)
        assertEquals(raw, assertIs<SaveEntryResult.Success>(result).entry)
    }

    @Test
    fun `additive and ignore apply at read time and neither loses the original sick day`() {
        for ((mode, expectedSick) in listOf(SickOnWorkDayMode.ADDITIVE to 510, SickOnWorkDayMode.IGNORE to 0)) {
            val rules = config.copy(sickOnWorkDayMode = mode)
            val rows = reload(save(save(emptyList(), 1, work, rules), 2, sick, rules))
            assertDay(rows, 180, expectedSick, rules)
            assertDay(rows.filter { it.type == EntryType.SICK }, 0, 510, rules)
            assertDay(rows, 180, 330) // switching to CAP_TO_TARGET must use the same unaltered minutes
        }
    }
}
