package com.estundnzettl.core.config

import com.estundnzettl.core.calc.getDefaultCalculationConfig
import com.estundnzettl.core.locale.austriaLocale
import com.estundnzettl.core.model.AutoPauseRule
import com.estundnzettl.core.model.OvertimeAccountConfig
import com.estundnzettl.core.model.OvertimeAccountPayout
import com.estundnzettl.core.model.OvertimeMode
import com.estundnzettl.core.model.PdfDisplayConfig
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.VacationOpeningBalance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Port der coerceCalculationConfig-Tests aus calculationConfig.test.ts
 * plus Roundtrip-Absicherung des JSON-Encodings.
 */
class CalculationConfigJsonTest {

    private val fallback = getDefaultCalculationConfig(austriaLocale, listOf(0, 510, 510, 510, 510, 270, 0))

    private fun parse(json: String) = Json.parseToJsonElement(json)

    @Test
    fun `Resturlaub uebersteht Backup und fehlt im alten Format`() {
        assertFalse("vacationOpening" in fallback.toJson())
        val config = fallback.copy(vacationOpening = VacationOpeningBalance("2026-09-16", 11))
        assertEquals(config, coerceCalculationConfig(config.toJson(), fallback))
        for (invalid in listOf(
            """{"date":"2026-02-31","remainingHalfDays":10}""",
            """{"date":"2026-09-16","remainingHalfDays":0.5}""",
            """{"date":"2026-09-16","remainingHalfDays":-1}""",
        )) assertNull(coerceCalculationConfig(parse("""{"vacationOpening":$invalid}"""), fallback).vacationOpening)
    }

    @Test
    fun `akzeptiert eine gueltige Config unveraendert`() {
        val valid = getDefaultCalculationConfig(austriaLocale, listOf(0, 480, 480, 480, 480, 480, 0))
        val coerced = coerceCalculationConfig(valid.toJson(), fallback)
        assertEquals(2400, coerced.weeklyTargetMinutes)
        assertEquals(OvertimeMode.SPLIT, coerced.overtimeMode)
        assertEquals(valid, coerced)
    }

    @Test
    fun `gibt fallback zurueck wenn value kein Objekt ist`() {
        assertEquals(fallback, coerceCalculationConfig(null, fallback))
        assertEquals(fallback, coerceCalculationConfig(JsonPrimitive("not-an-object"), fallback))
    }

    @Test
    fun `repariert unvollstaendige Configs mit Fallback-Feldern`() {
        val coerced = coerceCalculationConfig(parse("""{"overtimeMode":"split"}"""), fallback)
        assertEquals(OvertimeMode.SPLIT, coerced.overtimeMode)
        assertEquals(fallback.sickOnWorkDayMode, coerced.sickOnWorkDayMode)
        assertEquals(fallback.vacationAllowanceDays, coerced.vacationAllowanceDays)
    }

    @Test
    fun `filtert ungueltige autoPauseRules`() {
        val coerced = coerceCalculationConfig(parse(
            """{"autoPauseRules":[
                {"fromMinutes":360,"pauseMinutes":30},
                {"foo":"bar"},
                {"fromMinutes":"nope","pauseMinutes":15},
                {"fromMinutes":540,"pauseMinutes":45}
            ]}"""
        ), fallback)
        assertEquals(2, coerced.autoPauseRules.size)
        assertEquals(AutoPauseRule(360, 30), coerced.autoPauseRules[0])
        assertEquals(AutoPauseRule(540, 45), coerced.autoPauseRules[1])
    }

    @Test
    fun `overtimeThresholdMinutes null bleibt null`() {
        val coerced = coerceCalculationConfig(parse("""{"overtimeThresholdMinutes":null}"""), fallback)
        assertNull(coerced.overtimeThresholdMinutes)
    }

    @Test
    fun `pdfDisplay wird mit Alles-AN-Defaults ergaenzt`() {
        val coerced = coerceCalculationConfig(parse("""{"pdfDisplay":{"showBalance":false}}"""), fallback)
        assertEquals(false, coerced.pdfDisplay?.showBalance)
        assertEquals(true, coerced.pdfDisplay?.showSummary)
        assertEquals(true, coerced.pdfDisplay?.showCustomNote)
        assertEquals(true, coerced.pdfDisplay?.embedAttachments)
    }

    @Test
    fun `embedAttachments ueberlebt den JSON-Roundtrip`() {
        val config = fallback.copy(pdfDisplay = PdfDisplayConfig(embedAttachments = false))
        assertEquals(config, coerceCalculationConfig(config.toJson(), fallback))
    }

    @Test
    fun `pdfDisplay ohne boolesche Felder faellt auf fallback zurueck`() {
        val coerced = coerceCalculationConfig(parse("""{"pdfDisplay":{"showBalance":"yes"}}"""), fallback)
        assertEquals(fallback.pdfDisplay, coerced.pdfDisplay)
    }

    @Test
    fun `Config-JSON-Roundtrip ist verlustfrei`() {
        val config = fallback.copy(
            autoPauseRules = listOf(AutoPauseRule(360, 30)),
            pdfDisplay = PdfDisplayConfig(showBalance = false, showWorkCodeColumn = false),
            vacationCarryoverDays = 3,
        )
        val roundtripped = coerceCalculationConfig(config.toJson(), fallback)
        assertEquals(config, roundtripped)
    }

    @Test
    fun `ZA-Konto-JSON-Roundtrip ist verlustfrei`() {
        val config = fallback.copy(
            pdfDisplay = PdfDisplayConfig(showOvertimeAccount = false),
            overtimeAccount = OvertimeAccountConfig(enabled = true, startMonth = "2026-09", openingBalanceMinutes = -150),
        )
        assertEquals(config, coerceCalculationConfig(config.toJson(), fallback))
    }

    @Test
    fun `ZA-Auszahlungen ueberstehen den JSON-Roundtrip`() {
        val config = fallback.copy(
            overtimeAccount = OvertimeAccountConfig(
                enabled = true, startMonth = "2026-09",
                payouts = listOf(OvertimeAccountPayout("2026-09", 420), OvertimeAccountPayout("2026-10", 60)),
            ),
        )
        assertEquals(config, coerceCalculationConfig(config.toJson(), fallback))
    }

    @Test
    fun `ungueltige ZA-Auszahlungen werden verworfen`() {
        val coerced = coerceCalculationConfig(
            parse(
                """{"overtimeAccount":{"enabled":true,"startMonth":"2026-09","payouts":[
                {"month":"2026-11","minutes":30},{"month":"2026-13","minutes":60},
                {"month":"2026-10","minutes":-5},{"month":"2026-10","minutes":120},
                {"month":"2026-11","minutes":90},"kaputt"]}}""",
            ),
            fallback,
        )
        assertEquals(
            listOf(OvertimeAccountPayout("2026-10", 120), OvertimeAccountPayout("2026-11", 90)),
            coerced.overtimeAccount?.payouts,
        )
    }

    @Test
    fun `ZA-Konto ohne Auszahlungen schreibt kein payouts-Feld`() {
        val json = fallback.copy(overtimeAccount = OvertimeAccountConfig(enabled = true)).toJson()
        assertFalse((json["overtimeAccount"] as JsonObject).containsKey("payouts"))
    }

    @Test
    fun `ZA-Konto mit ungueltigem Startmonat verliert nur den Startmonat`() {
        val coerced = coerceCalculationConfig(
            parse("""{"overtimeAccount":{"enabled":true,"startMonth":"2026-13","openingBalanceMinutes":90}}"""),
            fallback,
        )
        assertEquals(OvertimeAccountConfig(enabled = true, startMonth = null, openingBalanceMinutes = 90), coerced.overtimeAccount)
    }

    @Test
    fun `Config ohne ZA-Konto bleibt ohne Konto`() {
        assertNull(coerceCalculationConfig(parse("""{"weeklyTargetMinutes":2310}"""), fallback).overtimeAccount)
        assertFalse(fallback.toJson().containsKey("overtimeAccount"))
    }

    @Test
    fun `Referenz-Fixture-Config wird korrekt dekodiert`() {
        val fixture = Json.parseToJsonElement(
            javaClass.getResourceAsStream("/fixtures/backup-v7-reference.json")!!
                .bufferedReader().readText()
        )
        val configJson = (fixture as kotlinx.serialization.json.JsonObject)["calculationConfig"]
        val coerced = coerceCalculationConfig(configJson, fallback)
        assertEquals(2310, coerced.weeklyTargetMinutes)
        assertEquals(OvertimeMode.SPLIT, coerced.overtimeMode)
        assertEquals(2400, coerced.overtimeThresholdMinutes)
        assertEquals(listOf("12-08"), coerced.holidaySet.disabledHolidayKeys)
        assertEquals(listOf(AutoPauseRule(360, 30)), coerced.autoPauseRules)
        assertEquals(3, coerced.vacationCarryoverDays)
        assertEquals(false, coerced.pdfDisplay?.showBalance)
        assertEquals(false, coerced.pdfDisplay?.showWorkCodeColumn)
        assertEquals(true, coerced.pdfDisplay?.showSummary)
    }

    @Test
    fun `UserData der Referenz-Fixture wird korrekt dekodiert`() {
        val fixture = Json.parseToJsonElement(
            javaClass.getResourceAsStream("/fixtures/backup-v7-reference.json")!!
                .bufferedReader().readText()
        )
        val user = decodeUserData((fixture as kotlinx.serialization.json.JsonObject)["user"])!!
        assertEquals("Märkus \"Test\" Kainer", user.name)
        assertEquals("Monteur / Aufzugsbau", user.position)
        assertNull(user.photo)
        assertEquals(listOf(0, 510, 510, 510, 510, 270, 0), user.workDays)
        assertEquals(false, user.simpleMode)
        assertEquals(true, user.expertMode)
        assertEquals("38.5-classic", user.workModelId)
    }

    @Test
    fun `Monatsziel bleibt beim UserData Roundtrip erhalten und ungueltige Werte entfallen`() {
        val encoded = UserData(simpleMode = true, monthlyTargetMinutes = 1800).toJson()
        assertEquals(1800, decodeUserData(encoded)?.monthlyTargetMinutes)

        val invalid = decodeUserData(parse("""{"simpleMode":true,"monthlyTargetMinutes":0}"""))
        assertNull(invalid?.monthlyTargetMinutes)
        assertNull(UserData(simpleMode = true, monthlyTargetMinutes = -1).toJson()["monthlyTargetMinutes"])
    }
}
