package com.estundnzettl.app.pdf

import com.estundnzettl.app.pdf.ReportTableRow.Background
import com.estundnzettl.app.pdf.ReportTableRow.Band
import com.estundnzettl.app.pdf.ReportTableRow.Marker
import com.estundnzettl.app.pdf.ReportTableRow.Record
import com.estundnzettl.core.calc.PeriodStatsResult
import com.estundnzettl.core.calc.onCallPeriod
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.UserData
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth

class ReportTableRowsTest {
    private val duty = Entry(
        EntryId.of(1L), type = EntryType.ON_CALL, date = "2026-12-18", start = "12:00",
        endDate = "2026-12-21", end = "06:00",
    )
    private val visit = Entry(EntryId.of(2L), date = "2026-12-19", start = "14:00", end = "14:45", netDuration = 45)
    private val report = ReportPdfInput(
        entries = emptyList(), userData = UserData(), monthDate = YearMonth.of(2026, 12),
        stats = PeriodStatsResult(), locale = getLocale(null), onCallPeriods = listOf(duty.onCallPeriod()!!),
    )

    @Test fun weekendShowsOnlyTheVisitAndRealBoundariesWithAnEmptySunday() {
        val before = visit.copy(id = EntryId.of(3L), date = duty.date, start = "11:15", end = "12:00")
        val after = visit.copy(id = EntryId.of(4L), date = "2026-12-21", start = "06:00", end = "06:45")
        val input = report.copy(entries = listOf(before, visit, after))
        assertEquals(listOf(
            Record(before, Background.WHITE),
            Band("2026-12-18", "12:00", Marker.START),
            Record(visit, Background.ON_CALL),
            Band("2026-12-20"),
            Band("2026-12-21", "06:00", Marker.END),
            Record(after, Background.WHITE),
        ), input.tableRows(true))
        val ordinary = listOf(Record(before), Record(visit), Record(after))
        assertEquals(ordinary, input.tableRows(false))
        assertEquals(ordinary, input.copy(userData = UserData(simpleMode = true)).tableRows(true))
    }

    @Test fun dutyAloneOffersBothWeeksWithoutInventingBoundariesWhenClipped() {
        val ranges = reportWeekRanges(report.monthDate)
        assertEquals(listOf(52, 51), availableReportWeeks(ranges, emptyList(), report.onCallPeriods))
        fun rows(week: Int): List<ReportTableRow> {
            val range = ranges.getValue(week)
            val periods = report.onCallPeriods.mapNotNull { it.clip(range.start, range.end) }
            return report.copy(filterWeek = week, onCallPeriods = periods).tableRows(true)
        }
        assertEquals(listOf(
            Band("2026-12-18", "12:00", Marker.START), Band("2026-12-19"), Band("2026-12-20"),
        ), rows(51))
        assertEquals(listOf(Band("2026-12-21", "06:00", Marker.END)), rows(52))
    }

    @Test fun midnightDoesNotAddTheFollowingWeek() {
        val periods = listOf(duty.copy(end = "00:00").onCallPeriod()!!)
        assertEquals(listOf(51), availableReportWeeks(reportWeekRanges(report.monthDate), emptyList(), periods))
        assertEquals(Band("2026-12-20", "24:00", Marker.END), report.copy(onCallPeriods = periods).tableRows(true).last())
    }

    @Test fun priorMonthDutyOnlyShowsJanuaryDatesInThePreviousIsoYear() {
        val periods = listOf(duty.copy(date = "2026-12-31", endDate = "2027-01-02").onCallPeriod()!!)
        val jan = report.copy(monthDate = YearMonth.of(2027, 1), onCallPeriods = periods)
        assertEquals(listOf(53), availableReportWeeks(reportWeekRanges(jan.monthDate), emptyList(), periods))
        val expected = listOf(Band("2027-01-01"), Band("2027-01-02", "06:00", Marker.END))
        assertEquals(expected, jan.tableRows(true))
        assertEquals(expected, jan.copy(filterWeek = 53).tableRows(true))
    }
}
