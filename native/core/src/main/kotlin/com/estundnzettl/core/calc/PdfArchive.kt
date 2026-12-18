package com.estundnzettl.core.calc

import com.estundnzettl.core.backup.toJson
import com.estundnzettl.core.config.toJson
import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.model.Attachment
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate

/**
 * Kernlogik des automatischen Monats-PDF-Archivs — Port von
 * src/utils/pdfArchive.ts + src/utils/holidayEntries.ts.
 *
 * Der Content-Hash ist NUR innerhalb der nativen App stabil (die
 * JSON-Serialisierung weicht von JSON.stringify der TS-App ab). Nach
 * der Legacy-Migration führt das einmalig zu einem Re-Upload des
 * aktuellen Monats — unkritisch, da dieselbe Datei überschrieben wird.
 */

private fun pad2(n: Int): String = n.toString().padStart(2, '0')

/**
 * Synthetische public_holiday-Einträge für alle gesetzlichen Feiertage
 * eines Monats, die auf einen Arbeitstag fallen — nur bis [currentDate]
 * (Port von generateHolidayEntries).
 */
fun generateHolidayEntries(
    year: Int,
    month: Int,
    userData: UserData?,
    locale: AppLocale? = null,
    config: CalculationConfig? = null,
    currentDate: LocalDate = LocalDate.now(),
): List<Entry> {
    if (userData?.simpleMode == true) return emptyList()
    val holidayMap = getHolidayData(year, locale, config)
    val daysInMonth = LocalDate.of(year, month, 1).lengthOfMonth()
    val todayStr = "%04d-%02d-%02d".format(currentDate.year, currentDate.monthValue, currentDate.dayOfMonth)
    val holidays = ArrayList<Entry>()

    for (day in 1..daysInMonth) {
        val dateStr = "$year-${pad2(month)}-${pad2(day)}"
        val name = holidayMap[dateStr]
        if (name == null || dateStr > todayStr) continue

        val targetMin = scheduledTarget(dateStr, userData, locale, config)
        if (targetMin <= 0) continue

        holidays.add(
            Entry(
                id = EntryId.of("auto-holiday-$dateStr"),
                type = EntryType.PUBLIC_HOLIDAY,
                date = dateStr,
                project = name.ifEmpty { "Gesetzlicher Feiertag" },
                pause = 0,
                netDuration = targetMin,
            ),
        )
    }

    return holidays
}

/** Time bookings only. The report draws overlapping on-call periods separately. */
fun filterEntriesForMonth(entries: List<Entry>, year: Int, month: Int): List<Entry> {
    val prefix = "$year-${pad2(month)}"
    return entries
        .filter { it.type != EntryType.ON_CALL && it.date.startsWith(prefix) }
        .sortedWith(compareBy({ it.date }, { it.start ?: "" }))
}

/**
 * Deterministischer djb2-Hash über alle Inhalte, die sich im PDF
 * niederschlagen (Port von hashMonthContent). Feldreihenfolge wie das
 * TS-Objektliteral; der konkrete JSON-Text ist implementierungs-
 * spezifisch, aber innerhalb der App stabil.
 */
fun hashMonthContent(
    entries: List<Entry>,
    userData: UserData?,
    year: Int,
    month: Int,
    locale: AppLocale? = null,
    config: CalculationConfig? = null,
    currentDate: LocalDate = LocalDate.now(),
    workCodes: List<WorkCode> = emptyList(),
    language: String? = null,
    /** Übertrag + Abschluss-Status des ZA-Kontos; hängt an Vormonaten bzw. am Datum. */
    overtimeAccount: OvertimeAccountMonth? = null,
    /** Urlaubsbilanz des Monats; der Verbrauch hängt an den Vormonaten. */
    vacationBalance: VacationBalance? = null,
    /** Hochgeladene Dokumente; landen als Liste und Anhang-Seiten im PDF. */
    attachments: List<Attachment> = emptyList(),
): String {
    val monthEntries = filterEntriesForMonth(entries, year, month)
    val monthEntryIds = monthEntries.map { it.id }.toSet()
    val monthAttachments = attachments.filter { it.entryId in monthEntryIds }
    val holidayEntries = generateHolidayEntries(year, month, userData, locale, config, currentDate)
    val relevant = buildJsonObject {
        put("ym", "$year-${pad2(month)}")
        put("name", userData?.name ?: "")
        put("company", userData?.company ?: "")
        put("position", userData?.position ?: "")
        put("photo", userData?.photo ?: "")
        getEffectiveReportBranding(userData)?.let { branding ->
            put("reportBranding", buildJsonObject {
                put("logo", branding.logo ?: "")
                putJsonArray("footer") { branding.footerLines.forEach { add(it) } }
            })
        }
        put("simpleMode", userData?.simpleMode ?: false)
        put("monthlyTargetMinutes", userData?.monthlyTargetMinutes ?: 0)
        put("language", language ?: "")
        // A partial first week consults the preceding Monday; the last week uses
        // only schedules already in effect at month end, just like calculatePeriodStats.
        val first = LocalDate.of(year, month, 1)
        val monday = getISOWeekMonday(first)
        val last = first.withDayOfMonth(first.lengthOfMonth())
        if (userData?.simpleMode != true && getEffectivePdfDisplay(config).showOnCall) {
            val periods = entries.onCallPeriods(first, last)
            if (periods.isNotEmpty()) putJsonArray("onCall") {
                periods.forEach { add(it.start.toString() + "/" + it.end.toString()) }
            }
        }
        val initial = userData.daysAt(monday.toString(), locale)
        val legacyImplicit = userData?.workDays == null ||
            (userData.implicitWorkDaysOrigin && userData.changeAt(monday.toString()) == null)
        if (legacyImplicit) put("workDays", JsonNull)
        else putJsonArray("workDays") { initial.forEach { add(it) } }
        val lastDay = getISOWeekMonday(last).plusDays(6)
        // Repeated snapshots with the same effective minutes do not dirty a PDF.
        val daily = generateSequence(monday) { it.plusDays(1) }.takeWhile { !it.isAfter(lastDay) }
            .map { day -> getWeekdayTargetMinutes(day.toString(), userData.daysAt(minOf(day, last).toString(), locale), locale) }
            .toList()
        if (daily.indices.any { daily[it] != initial[monday.plusDays(it.toLong()).dayOfWeek.value % 7] }) {
            putJsonArray("targetMinutes") { daily.forEach { add(it) } }
        }
        put("workModel", JsonNull)
        put("calculationConfig", config?.copy(weeklyTargetMinutes = initial.sum())?.toJson() ?: JsonNull)
        overtimeAccount?.let { account ->
            put("overtimeAccount", buildJsonObject {
                put("opening", account.openingMinutes)
                put("complete", account.isComplete)
            })
        }
        vacationBalance?.let {
            put("vacationUsedHalfDays", it.usedHalfDays)
            if (it.opening != null) put("vacationUsedThroughOpening", it.usedThroughOpeningHalfDays)
        }
        putJsonArray("workCodes") {
            workCodes.sortedBy { it.id }.forEach { code ->
                add(buildJsonObject {
                    put("id", code.id)
                    put("label", code.label)
                })
            }
        }
        putJsonArray("holidays") {
            holidayEntries.forEach { e ->
                add(
                    buildJsonObject {
                        put("id", e.id.toJson())
                        put("d", e.date)
                        put("pr", e.project?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("n", e.netDuration)
                    },
                )
            }
        }
        // Nur bei vorhandenen Dokumenten: Monate ohne Anhang behalten ihren Hash
        if (monthAttachments.isNotEmpty()) {
            putJsonArray("attachments") {
                monthAttachments.sortedBy { it.id }.forEach { a ->
                    add(buildJsonObject {
                        put("id", a.id)
                        put("e", a.entryId.toJson())
                        put("l", a.label)
                        put("m", a.mimeType)
                        put("s", a.fileSize)
                    })
                }
            }
        }
        putJsonArray("entries") {
            monthEntries.forEach { e ->
                add(
                    buildJsonObject {
                        put("id", e.id.toJson())
                        put("t", e.type.wireName)
                        put("d", e.date)
                        put("s", e.start?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("e", e.end?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("p", e.pause)
                        put("pr", e.project?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("c", e.code?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("n", e.netDuration)
                        if (e.overnight) put("o", true)
                    },
                )
            }
        }
    }

    val str = Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), relevant)
    var hash = 5381
    for (ch in str) {
        hash = (hash shl 5) + hash + ch.code
    }
    return hash.toString()
}

/** "Stundenzettel_YYYY-MM_Name.pdf" (slug-safe) — Port von buildArchiveFilename. */
fun buildArchiveFilename(year: Int, month: Int, userData: UserData?): String {
    val rawName = (userData?.name ?: "Stundenzettel").trim().ifEmpty { "Stundenzettel" }
    val clean = rawName
        .replace(Regex("\\s+"), "_")
        .replace(Regex("[^a-zA-Z0-9_-]"), "")
        .ifEmpty { "Stundenzettel" }
    return "Stundenzettel_$year-${pad2(month)}_$clean.pdf"
}
