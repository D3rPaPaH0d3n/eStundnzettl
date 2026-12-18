package com.estundnzettl.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Entry IDs are numeric for new app data (see [generateEntryId] semantics of
 * the TS app), but legacy backups from the localStorage era may carry string
 * IDs. The sealed type keeps both shapes intact so attachment links from
 * imported backups never break — the same invariant as `EntryId = number |
 * string` in the TS codebase.
 */
sealed class EntryId {
    data class Numeric(val value: Long) : EntryId() {
        override fun toString(): String = value.toString()
    }

    data class Text(val value: String) : EntryId() {
        override fun toString(): String = value
    }

    companion object {
        fun of(value: Long): EntryId = Numeric(value)
        fun of(value: String): EntryId = Text(value)
    }
}

@Serializable
enum class EntryType(val wireName: String) {
    @SerialName("work") WORK("work"),
    @SerialName("vacation") VACATION("vacation"),
    @SerialName("sick") SICK("sick"),
    @SerialName("public_holiday") PUBLIC_HOLIDAY("public_holiday"),
    @SerialName("time_comp") TIME_COMP("time_comp"),
    /**
     * Bewusst nicht gearbeitet, etwa weil die Wochenstunden schon erfüllt
     * sind: 0 Stunden, kein Zeitausgleich — nur, damit der Tag nicht als
     * vergessen gilt und im Bericht als "Frei" steht.
     */
    @SerialName("day_off") DAY_OFF("day_off"),
    @SerialName("on_call") ON_CALL("on_call");

    companion object {
        /** Unknown/empty values fall back to WORK, matching `row.type || "work"`. */
        fun fromWire(value: String?): EntryType =
            entries.firstOrNull { it.wireName == value } ?: WORK
    }
}

@Serializable
data class PauseInterval(val start: String, val end: String)

data class Entry(
    val id: EntryId,
    val type: EntryType = EntryType.WORK,
    /** YYYY-MM-DD */
    val date: String,
    /** HH:MM */
    val start: String? = null,
    /** HH:MM */
    val end: String? = null,
    /** minutes */
    val pause: Int = 0,
    val project: String? = null,
    val code: Int? = null,
    /** minutes */
    val netDuration: Int = 0,
    /** Auswärts übernachtet — reine Markierung für Bericht und Spesen, rechnet nichts. */
    val overnight: Boolean = false,
    /** When recorded, pause is the sum of these intervals, not a second deduction. */
    val pauseIntervals: List<PauseInterval> = emptyList(),
    /** Exclusive end is [endDate] + [end]. Only on-call periods have an explicit end date. */
    val endDate: String? = null,
)

data class WorkCode(val id: Int, val label: String)

data class WorkCodePreset(
    val id: String,
    val name: String,
    val description: String,
    val codes: List<WorkCode>,
)

data class UserData(
    val name: String = "",
    val position: String = "",
    val photo: String? = null,
    /** 7 elements, index 0=Sunday, values in minutes. */
    val workDays: List<Int>? = null,
    /** shown in PDF header, optional profile field */
    val company: String? = null,
    /** nur Aufzeichnung, keine Soll/Ist-Berechnung */
    val simpleMode: Boolean = false,
    /** Optionales wiederkehrendes Monatsziel in Minuten, nur im einfachen Modus aktiv. */
    val monthlyTargetMinutes: Int? = null,
    /** Hausmasta-Modus: erweiterte Einstellungen sichtbar */
    val expertMode: Boolean = false,
    /** Onboarding work-model preset (e.g. "38.5-classic") */
    val workModelId: String? = null,
    /** Optionaler Firmen-Briefkopf fürs PDF (Logo + Fußzeile), Default aus. */
    val reportBranding: ReportBranding? = null,
    val workScheduleChanges: List<WorkScheduleChange> = emptyList(),
    /** Frozen locale fallback. Preserve the legacy PDF fingerprint (null workDays) for that baseline. */
    val implicitWorkDaysOrigin: Boolean = false,
)

/**
 * Firmen-Briefkopf für den PDF-Bericht. Greift nur bei [enabled] und
 * vorhandenem Inhalt — sonst bleibt das PDF unverändert.
 */
data class ReportBranding(
    val enabled: Boolean = false,
    /** Firmenlogo als Data-URL (PNG mit Transparenz oder JPEG). */
    val logo: String? = null,
    /** Fußzeile, bis zu [REPORT_FOOTER_MAX_LINES] Zeilen (Adresse, FN/UID, Kontakt). */
    val footer: String = "",
)

const val REPORT_FOOTER_MAX_LINES = 3
const val REPORT_FOOTER_MAX_CHARS = 300
/** Obergrenze für die Logo-Data-URL (~1 MB Bild) — schützt vor Riesen-Backups. */
const val REPORT_LOGO_MAX_CHARS = 1_500_000

data class WorkModel(
    val id: String,
    val label: String,
    val description: String,
    /** 7 elements, index 0=Sunday */
    val days: List<Int>,
)

data class Attachment(
    val id: String,
    /** Must match [Entry.id] exactly as imported/stored for legacy link safety. */
    val entryId: EntryId,
    val label: String,
    val fileName: String,
    val mimeType: String,
    val storagePath: String,
    val fileSize: Long,
    /** ISO string */
    val createdAt: String,
)
