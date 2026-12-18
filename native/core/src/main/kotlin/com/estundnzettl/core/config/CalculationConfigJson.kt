package com.estundnzettl.core.config

import com.estundnzettl.core.model.AutoPauseRule
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.HalfDayConfig
import com.estundnzettl.core.model.HalfDayMode
import com.estundnzettl.core.model.HolidayOnWorkDayMode
import com.estundnzettl.core.model.HolidaySetConfig
import com.estundnzettl.core.model.HolidaySetMode
import com.estundnzettl.core.model.OvertimeAccountConfig
import com.estundnzettl.core.model.OvertimeAccountPayout
import com.estundnzettl.core.model.OvertimeMode
import com.estundnzettl.core.model.PdfDisplayConfig
import com.estundnzettl.core.model.REPORT_FOOTER_MAX_CHARS
import com.estundnzettl.core.model.REPORT_LOGO_MAX_CHARS
import com.estundnzettl.core.model.ReportBranding
import com.estundnzettl.core.model.SickOnWorkDayMode
import com.estundnzettl.core.model.WorkScheduleChange
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.calc.normalizeMonthlyTargetMinutes
import com.estundnzettl.core.calc.parseYearMonthOrNull
import com.estundnzettl.core.model.VacationOpeningBalance
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * JSON-Koerzierung und -Encoding für CalculationConfig und UserData —
 * Port von coerceCalculationConfig aus src/utils/calculationConfig.ts.
 * Die Feld-Präsenz beim Encoding entspricht JSON.stringify der TS-App
 * (optionale Felder wie customHolidays/pdfDisplay fehlen statt null).
 */

private fun stringOrNull(v: JsonElement?): String? =
    (v as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun numberOrNull(v: JsonElement?): Double? {
    val p = v as? JsonPrimitive ?: return null
    if (p.isString || p is JsonNull) return null
    return p.content.toDoubleOrNull()
}

private fun intOrNull(v: JsonElement?): Int? = numberOrNull(v)?.toInt()

private fun booleanOrNull(v: JsonElement?): Boolean? {
    val p = v as? JsonPrimitive ?: return null
    return when (p.content) {
        "true" -> if (!p.isString) true else null
        "false" -> if (!p.isString) false else null
        else -> null
    }
}

private fun isValidAutoPauseRule(v: JsonElement): AutoPauseRule? {
    val obj = v as? JsonObject ?: return null
    val from = numberOrNull(obj["fromMinutes"]) ?: return null
    val pause = numberOrNull(obj["pauseMinutes"]) ?: return null
    if (from < 0 || pause < 0) return null
    return AutoPauseRule(fromMinutes = from.toInt(), pauseMinutes = pause.toInt())
}

private fun coerceHolidaySet(v: JsonElement?, fallback: HolidaySetConfig): HolidaySetConfig {
    val obj = v as? JsonObject ?: return fallback
    val mode = HolidaySetMode.fromWireOrNull(stringOrNull(obj["mode"])) ?: fallback.mode
    val disabled = (obj["disabledHolidayKeys"] as? JsonArray)
        ?.mapNotNull { stringOrNull(it) }
        ?: emptyList()
    val custom = (obj["customHolidays"] as? JsonObject)
        ?.mapNotNull { (k, value) -> stringOrNull(value)?.let { k to it } }
        ?.toMap()
    return HolidaySetConfig(mode = mode, disabledHolidayKeys = disabled, customHolidays = custom)
}

private fun coerceHalfDayMode(v: JsonElement?, fallback: HalfDayConfig): HalfDayConfig {
    val obj = v as? JsonObject ?: return fallback
    val mode = HalfDayMode.fromWireOrNull(stringOrNull(obj["mode"])) ?: fallback.mode
    val custom = (obj["customHalfDays"] as? JsonArray)
        ?.mapNotNull { stringOrNull(it) }
        ?: emptyList()
    return HalfDayConfig(mode = mode, customHalfDays = custom)
}

private val PDF_DISPLAY_KEYS = listOf(
    "showSummary", "showTargetTime", "showBalance", "showOvertimeSplit",
    "showVacationBalance", "showAttachmentsList", "showWorkCodeColumn", "showCustomNote",
    "showOvertimeAccount", "embedAttachments", "showOnCall",
)

private fun coercePdfDisplay(v: JsonElement?, fallback: PdfDisplayConfig?): PdfDisplayConfig? {
    val obj = v as? JsonObject ?: return fallback
    val explicit = PDF_DISPLAY_KEYS.mapNotNull { key ->
        booleanOrNull(obj[key])?.let { key to it }
    }.toMap()
    if (explicit.isEmpty()) return fallback
    // Fehlende Felder werden mit dem Alles-AN-Default ergänzt (wie
    // { ...DEFAULT_PDF_DISPLAY, ...out } in der TS-Vorlage).
    return PdfDisplayConfig(
        showSummary = explicit["showSummary"] ?: true,
        showTargetTime = explicit["showTargetTime"] ?: true,
        showBalance = explicit["showBalance"] ?: true,
        showOvertimeSplit = explicit["showOvertimeSplit"] ?: true,
        showVacationBalance = explicit["showVacationBalance"] ?: true,
        showAttachmentsList = explicit["showAttachmentsList"] ?: true,
        embedAttachments = explicit["embedAttachments"] ?: true,
        showWorkCodeColumn = explicit["showWorkCodeColumn"] ?: true,
        showCustomNote = explicit["showCustomNote"] ?: true,
        showOvertimeAccount = explicit["showOvertimeAccount"] ?: true,
        showOnCall = explicit["showOnCall"] ?: true,
    )
}

private fun decodeVacationOpening(v: JsonElement?): VacationOpeningBalance? {
    val obj = v as? JsonObject ?: return null
    val date = stringOrNull(obj["date"]) ?: return null
    if (date.length != 10 || runCatching { LocalDate.parse(date) }.isFailure) return null
    val halfDays = numberOrNull(obj["remainingHalfDays"]) ?: return null
    if (halfDays !in 0.0..730.0 || halfDays % 1 != 0.0) return null
    return VacationOpeningBalance(date, halfDays.toInt())
}

/** Ungültiger Startmonat wird verworfen; ohne Startmonat rechnet das Konto nicht. */
private fun coerceOvertimeAccount(v: JsonElement?, fallback: OvertimeAccountConfig?): OvertimeAccountConfig? {
    val obj = v as? JsonObject ?: return fallback
    return OvertimeAccountConfig(
        enabled = booleanOrNull(obj["enabled"]) ?: false,
        startMonth = stringOrNull(obj["startMonth"])?.takeIf { parseYearMonthOrNull(it) != null },
        openingBalanceMinutes = intOrNull(obj["openingBalanceMinutes"]) ?: 0,
        payouts = coercePayouts(obj["payouts"]),
    )
}

/** Ungültige Buchungen fallen weg; pro Monat zählt die letzte. */
private fun coercePayouts(v: JsonElement?): List<OvertimeAccountPayout> {
    val arr = v as? JsonArray ?: return emptyList()
    val byMonth = LinkedHashMap<String, Int>()
    for (item in arr) {
        val obj = item as? JsonObject ?: continue
        val month = stringOrNull(obj["month"])?.takeIf { parseYearMonthOrNull(it) != null } ?: continue
        val minutes = intOrNull(obj["minutes"])?.takeIf { it > 0 } ?: continue
        byMonth[month] = minutes
    }
    return byMonth.entries.sortedBy { it.key }.map { OvertimeAccountPayout(it.key, it.value) }
}

/**
 * Validiert (rudimentär), ob ein unbekannter JSON-Wert eine
 * CalculationConfig sein könnte — für SQLite- und Backup-Restores.
 * Fehlende/kaputte Felder werden aus dem Fallback ergänzt.
 */
fun coerceCalculationConfig(value: JsonElement?, fallback: CalculationConfig): CalculationConfig {
    val v = value as? JsonObject ?: return fallback

    val threshold = when {
        numberOrNull(v["overtimeThresholdMinutes"]) != null ->
            numberOrNull(v["overtimeThresholdMinutes"])!!.toInt()
        v["overtimeThresholdMinutes"] is JsonNull -> null
        else -> fallback.overtimeThresholdMinutes
    }

    return CalculationConfig(
        weeklyTargetMinutes = intOrNull(v["weeklyTargetMinutes"]) ?: fallback.weeklyTargetMinutes,
        overtimeMode = OvertimeMode.fromWireOrNull(stringOrNull(v["overtimeMode"])) ?: fallback.overtimeMode,
        overtimeThresholdMinutes = threshold,
        sickOnWorkDayMode = SickOnWorkDayMode.fromWireOrNull(stringOrNull(v["sickOnWorkDayMode"]))
            ?: fallback.sickOnWorkDayMode,
        holidaySet = coerceHolidaySet(v["holidaySet"], fallback.holidaySet),
        halfDayMode = coerceHalfDayMode(v["halfDayMode"], fallback.halfDayMode),
        holidayOnWorkDayMode = HolidayOnWorkDayMode.fromWireOrNull(stringOrNull(v["holidayOnWorkDayMode"]))
            ?: fallback.holidayOnWorkDayMode,
        autoPauseRules = (v["autoPauseRules"] as? JsonArray)
            ?.mapNotNull { isValidAutoPauseRule(it) }
            ?: fallback.autoPauseRules,
        vacationAllowanceDays = intOrNull(v["vacationAllowanceDays"]) ?: fallback.vacationAllowanceDays,
        vacationCarryoverDays = intOrNull(v["vacationCarryoverDays"]) ?: fallback.vacationCarryoverDays,
        vacationOpening = decodeVacationOpening(v["vacationOpening"]),
        pdfDisplay = coercePdfDisplay(v["pdfDisplay"], fallback.pdfDisplay),
        overtimeAccount = coerceOvertimeAccount(v["overtimeAccount"], fallback.overtimeAccount),
        configVersion = 1,
    )
}

/** CalculationConfig → JSON mit identischer Feld-Präsenz wie die TS-App. */
fun CalculationConfig.toJson(): JsonObject = buildJsonObject {
    put("weeklyTargetMinutes", weeklyTargetMinutes)
    put("overtimeMode", overtimeMode.wireName)
    put("overtimeThresholdMinutes", overtimeThresholdMinutes?.let { JsonPrimitive(it) } ?: JsonNull)
    put("sickOnWorkDayMode", sickOnWorkDayMode.wireName)
    put("holidaySet", buildJsonObject {
        put("mode", holidaySet.mode.wireName)
        put("disabledHolidayKeys", buildJsonArray {
            holidaySet.disabledHolidayKeys.forEach { add(JsonPrimitive(it)) }
        })
        holidaySet.customHolidays?.let { custom ->
            put("customHolidays", buildJsonObject {
                custom.forEach { (k, v) -> put(k, v) }
            })
        }
    })
    put("halfDayMode", buildJsonObject {
        put("mode", halfDayMode.mode.wireName)
        put("customHalfDays", buildJsonArray {
            halfDayMode.customHalfDays.forEach { add(JsonPrimitive(it)) }
        })
    })
    put("holidayOnWorkDayMode", holidayOnWorkDayMode.wireName)
    put("autoPauseRules", buildJsonArray {
        autoPauseRules.forEach { rule ->
            add(buildJsonObject {
                put("fromMinutes", rule.fromMinutes)
                put("pauseMinutes", rule.pauseMinutes)
            })
        }
    })
    put("vacationAllowanceDays", vacationAllowanceDays)
    put("vacationCarryoverDays", vacationCarryoverDays)
    vacationOpening?.let { opening ->
        put("vacationOpening", buildJsonObject {
            put("date", opening.date)
            put("remainingHalfDays", opening.remainingHalfDays)
        })
    }
    pdfDisplay?.let { display ->
        put("pdfDisplay", buildJsonObject {
            put("showSummary", display.showSummary)
            put("showTargetTime", display.showTargetTime)
            put("showBalance", display.showBalance)
            put("showOvertimeSplit", display.showOvertimeSplit)
            put("showVacationBalance", display.showVacationBalance)
            put("showAttachmentsList", display.showAttachmentsList)
            put("embedAttachments", display.embedAttachments)
            put("showWorkCodeColumn", display.showWorkCodeColumn)
            put("showCustomNote", display.showCustomNote)
            put("showOvertimeAccount", display.showOvertimeAccount)
            // Preserve existing archive fingerprints for the default layout.
            if (!display.showOnCall) put("showOnCall", false)
        })
    }
    overtimeAccount?.let { account ->
        put("overtimeAccount", buildJsonObject {
            put("enabled", account.enabled)
            account.startMonth?.let { put("startMonth", it) }
            put("openingBalanceMinutes", account.openingBalanceMinutes)
            if (account.payouts.isNotEmpty()) {
                put("payouts", buildJsonArray {
                    account.payouts.forEach { payout ->
                        add(buildJsonObject {
                            put("month", payout.month)
                            put("minutes", payout.minutes)
                        })
                    }
                })
            }
        })
    }
    put("configVersion", configVersion)
}

// ─── UserData ────────────────────────────────────────────────

/** Briefkopf aus dem Profil-JSON; fremde/kaputte Logos werden verworfen. */
private fun decodeReportBranding(v: JsonElement?): ReportBranding? {
    val obj = v as? JsonObject ?: return null
    return ReportBranding(
        enabled = booleanOrNull(obj["enabled"]) ?: false,
        logo = stringOrNull(obj["logo"])
            ?.takeIf { it.startsWith("data:image/") && it.length <= REPORT_LOGO_MAX_CHARS },
        footer = stringOrNull(obj["footer"])?.take(REPORT_FOOTER_MAX_CHARS) ?: "",
    )
}

/** Tolerantes Dekodieren des Settings-Keys "user". */
fun decodeUserData(value: JsonElement?): UserData? {
    val obj = value as? JsonObject ?: return null
    return UserData(
        name = stringOrNull(obj["name"]) ?: "",
        position = stringOrNull(obj["position"]) ?: "",
        photo = stringOrNull(obj["photo"]),
        workDays = (obj["workDays"] as? JsonArray)
            ?.mapNotNull { numberOrNull(it)?.toInt() }
            ?.takeIf { it.size == 7 },
        implicitWorkDaysOrigin = booleanOrNull(obj["implicitWorkDaysOrigin"]) ?: false,
        workScheduleChanges = (obj["workScheduleChanges"] as? JsonArray).orEmpty().mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val date = stringOrNull(row["abDatum"]) ?: return@mapNotNull null
            val values = row["days"] as? JsonArray ?: return@mapNotNull null
            val days = values.map { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.content?.toIntOrNull() ?: return@mapNotNull null }
            runCatching { WorkScheduleChange(date, days, stringOrNull(row["modelId"])) }.getOrNull()
        }.associateBy { it.abDatum }.values.sortedBy { it.abDatum },
        company = stringOrNull(obj["company"]),
        simpleMode = booleanOrNull(obj["simpleMode"]) ?: false,
        monthlyTargetMinutes = normalizeMonthlyTargetMinutes(numberOrNull(obj["monthlyTargetMinutes"])?.toInt()),
        expertMode = booleanOrNull(obj["expertMode"]) ?: false,
        workModelId = stringOrNull(obj["workModelId"]),
        reportBranding = decodeReportBranding(obj["reportBranding"]),
    )
}

/** UserData → JSON (optionale Felder fehlen statt null, wie in der TS-App). */
fun UserData.toJson(): JsonObject = buildJsonObject {
    put("name", name)
    put("position", position)
    put("photo", photo?.let { JsonPrimitive(it) } ?: JsonNull)
    workDays?.let { put("workDays", buildJsonArray { it.forEach { day -> add(JsonPrimitive(day)) } }) }
    if (implicitWorkDaysOrigin) put("implicitWorkDaysOrigin", true)
    if (workScheduleChanges.isNotEmpty()) put("workScheduleChanges", buildJsonArray {
        workScheduleChanges.forEach { change -> add(buildJsonObject {
            put("abDatum", change.abDatum)
            put("days", buildJsonArray { change.days.forEach { add(JsonPrimitive(it)) } })
            change.modelId?.let { put("modelId", it) }
        }) }
    })
    company?.let { put("company", it) }
    put("simpleMode", simpleMode)
    monthlyTargetMinutes?.let { normalizeMonthlyTargetMinutes(it)?.let { value -> put("monthlyTargetMinutes", value) } }
    put("expertMode", expertMode)
    workModelId?.let { put("workModelId", it) }
    reportBranding?.let { branding ->
        put("reportBranding", buildJsonObject {
            put("enabled", branding.enabled)
            branding.logo?.let { put("logo", it) }
            put("footer", branding.footer)
        })
    }
}
