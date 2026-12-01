package com.estundnzettl.core.calc

import com.estundnzettl.core.backup.*
import com.estundnzettl.core.config.decodeUserData
import com.estundnzettl.core.config.toJson
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class WorkScheduleTest {
    private val at = getLocale("at")
    private val old = UserData(workDays = listOf(0,84,84,84,84,84,0))
    private val dec = WorkScheduleChange("2026-12-01", listOf(0,264,264,264,264,264,0))
    private val new = old.withSchedule(dec, at)
    private val nov = YearMonth.of(2026, 11)
    private val cfg = getDefaultCalculationConfig(at, old.workDays).copy(overtimeAccount = OvertimeAccountConfig(true, "2026-11", 120))
    private fun entry(date: String, minutes: Int, type: EntryType = EntryType.WORK) =
        Entry(EntryId.of("$date-$type"), type = type, date = date, netDuration = minutes)

    @Test fun `change crosses weekday month and calendar year without dividing by five`() {
        fun week(user: UserData) = calculatePeriodStats(emptyList(), user, nov.atEndOfMonth(), LocalDate.parse("2026-12-06"), locale = at).totalTarget
        assertEquals(84, scheduledTarget("2026-11-30", new, at, cfg))
        assertEquals(264, scheduledTarget(dec.abDatum, new, at, cfg))
        assertEquals(19*60, week(new))
        assertEquals(420 + 4*264, week(old.copy(workDays = listOf(0,420,0,0,0,0,0)).withSchedule(dec, at)))
        val jan = WorkScheduleChange("2027-01-01", List(7) { 15 })
        val corrected = old.withSchedule(jan, at).withSchedule(dec, at).withSchedule(dec.copy(days = List(7){60}), at)
        assertEquals(listOf(dec.abDatum, jan.abDatum), corrected.workScheduleChanges.map { it.abDatum })
        assertEquals(60, scheduledTarget("2026-12-30", corrected, at, cfg))
        assertEquals(15, scheduledTarget("2027-01-04", corrected, at, cfg))
    }

    @Test fun `historical November report split account opening and PDF stay unchanged with real overtime`() {
        val entries = (1..30).map { nov.atDay(it) }.filter { it.dayOfWeek.value <= 5 }.map {
            when(it.dayOfMonth) {
                30 -> entry(it.toString(), 600)
                27 -> entry(it.toString(), 84, EntryType.VACATION)
                else -> entry(it.toString(), 84)
            }
        }
        fun stats(u: UserData, start: LocalDate) = calculatePeriodStats(entries, u, start, nov.atEndOfMonth(), locale = at, config = cfg)
        assertTrue(stats(old, nov.atDay(1)).overtimeSplit.mehrarbeit > 0)
        for (start in listOf(nov.atDay(1), nov.atDay(30))) assertEquals(stats(old,start), stats(new,start))
        fun opening(u: UserData) = calculateOvertimeAccount(entries,u,nov.plusMonths(1),LocalDate.parse("2026-12-15"),at,cfg)!!.openingMinutes
        assertEquals(opening(old), opening(new))
        assertEquals(2, calculateVacationBalance(entries,new,nov,at,cfg)!!.usedHalfDays)
        fun hash(u: UserData, m: Int, c: CalculationConfig) = hashMonthContent(entries,u,2026,m,at,c,LocalDate.parse("2027-01-01"))
        assertEquals(hash(old,11,cfg),hash(new,11,cfg.copy(weeklyTargetMinutes=1320)))
        assertNotEquals(hash(old,12,cfg),hash(new,12,cfg))
        assertNotEquals(hash(new,11,cfg), hash(new,11,cfg.copy(vacationAllowanceDays=31)))
    }

    @Test fun `half day holiday sick and recalculation use the schedule on the booking date`() {
        val half = cfg.copy(halfDayMode = HalfDayConfig(HalfDayMode.CUSTOM, listOf("12-24")))
        assertEquals(132, scheduledTarget("2026-12-24",new,at,half))
        val vacation = entry("2026-12-24",132,EntryType.VACATION)
        assertEquals(1, calculateVacationBalance(listOf(vacation),new,nov.plusMonths(1),at,half)!!.usedHalfDays)
        assertEquals(264,generateHolidayEntries(2026,12,new,at,cfg,LocalDate.parse("2026-12-31")).first { it.date=="2026-12-08" }.netDuration)
        val sick = entry("2026-11-30",84,EntryType.SICK)
        assertEquals(84, computeExpectedNetDuration(sick,new,at,cfg))
        assertEquals(54,applyEffectiveDurations(listOf(sick,entry(sick.date,30)),new,at,cfg).first().netDuration)
    }

    @Test fun `implicit baseline and history round trip through full legacy-compatible backup`() {
        val raw = Json.parseToJsonElement("""{"name":"Test"}""")
        fun restored(profile: kotlinx.serialization.json.JsonElement): UserData {
            val payload = composeBackupPayload(BackupSections(user=profile), "test", "2026-12-01T10:00:00Z", "UTC")
            val result = analyzeBackupData(payload)
            assertTrue(result.valid)
            return decodeUserData(result.settings)!!
        }
        val legacy = restored(raw)
        assertNull(legacy.workDays)
        val migrated = legacy.withSchedule(dec, at)
        assertEquals(at.defaultWorkDays,migrated.workDays)
        assertEquals(migrated,restored(migrated.toJson()))
        assertEquals(hashMonthContent(emptyList(),legacy,2026,11,at,cfg),
            hashMonthContent(emptyList(),migrated,2026,11,at,cfg))
        assertEquals(at.defaultWorkDays, migrated.daysAt("2026-11-30",getLocale("neutral")))
        val invalid = Json.parseToJsonElement("""{"workScheduleChanges":[{"abDatum":"2026-02-31","days":[0,1,1,1,1,1,0]},{"abDatum":"2026-12-01","days":[1.5,1,1,1,1,1,0]}]}""")
        assertTrue(decodeUserData(invalid)!!.workScheduleChanges.isEmpty())
    }
}
