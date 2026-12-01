package com.estundnzettl.core.calc

import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.PauseInterval
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode

/**
 * Speicher-Logik des Eintragsformulars — Port von handleSaveEntry aus
 * src/hooks/actions/useEntryActions.ts. Validierung (Start==Ende,
 * Überlappung), netDuration-Ermittlung, storedType-Ableitung und der
 * gemischte Krank-Tag sind hier zentralisiert und UI-frei testbar.
 */

data class EntryFormInput(
    /** Formular-Typ inkl. Pseudo-Typ "drive". */
    val entryType: String,
    val formDate: String,
    val startTime: String,
    val endTime: String,
    val pauseDuration: Int,
    val project: String,
    val code: Int,
    val specialManualMode: Boolean = false,
    val editingEntry: Entry? = null,
    /** Nächtigung — gilt nur für Arbeit, nicht für Fahrzeit oder Sondertypen. */
    val overnight: Boolean = false,
    val pauseIntervals: List<PauseInterval> = emptyList(),
)

sealed class SaveEntryResult {
    /** Validierung ok — `entry` speichern, ggf. `lastCodeToSave` persistieren. */
    data class Success(val entry: Entry, val lastCodeToSave: Int?) : SaveEntryResult()

    object RequiresProMode : SaveEntryResult()

    /** Start- und Endzeit identisch. */
    object StartEqualsEnd : SaveEntryResult()

    /** Zeitraum überlappt mit einem bestehenden Eintrag, auch über Mitternacht. */
    object Overlap : SaveEntryResult()

    object InvalidPause : SaveEntryResult()
}

fun prepareEntryToSave(
    form: EntryFormInput,
    entries: List<Entry>,
    userData: UserData?,
    workCodes: List<WorkCode>,
    newEntryId: Long,
    locale: AppLocale? = null,
    config: CalculationConfig? = null,
): SaveEntryResult {
    if (userData?.simpleMode == true && (
            form.entryType != "work" || form.code == WorkCodes.DRIVE || form.code == WorkCodes.ARRIVAL ||
                form.editingEntry?.isOrdinaryWork() == false
        )) return SaveEntryResult.RequiresProMode
    val isDrive = form.entryType == "drive"
    val isSpecial = form.entryType == "vacation" || form.entryType == "sick" ||
        form.entryType == "time_comp"
    val isManualSpecial = isSpecial && form.specialManualMode
    val hasTimeInputs = form.entryType == "work" || isDrive || isManualSpecial

    val takesPause = form.entryType == "work" && form.code != WorkCodes.DRIVE
    val intervals = if (takesPause && form.code != WorkCodes.ARRIVAL) form.pauseIntervals else emptyList()
    val usedPause = when {
        !takesPause -> 0
        intervals.isEmpty() -> form.pauseDuration
        else -> intervalPauseMinutes(form.startTime, form.endTime, intervals) ?: return SaveEntryResult.InvalidPause
    }
    var net: Int

    if (hasTimeInputs) {
        if (parseTime(form.startTime) == parseTime(form.endTime)) {
            return SaveEntryResult.StartEqualsEnd
        }
        val hasOverlap = entries.any { existing ->
            if (form.editingEntry != null && existing.id == form.editingEntry.id) return@any false
            val exStart = existing.start ?: return@any false
            val exEnd = existing.end ?: return@any false
            shiftsOverlap(form.formDate, form.startTime, form.endTime, existing.date, exStart, exEnd)
        }
        if (hasOverlap) return SaveEntryResult.Overlap

        net = calculateEntryNetDuration(
            entryType = form.entryType,
            startTime = form.startTime,
            endTime = form.endTime,
            pauseDuration = usedPause,
            formDate = form.formDate,
            userData = userData,
            code = form.code,
            specialManualMode = isManualSpecial,
            locale = locale,
            config = config,
        )
    } else {
        net = calculateEntryNetDuration(
            entryType = form.entryType,
            startTime = form.startTime,
            endTime = form.endTime,
            pauseDuration = usedPause,
            formDate = form.formDate,
            userData = userData,
            code = form.code,
            locale = locale,
            config = config,
        )
    }
    // A project-only edit after switching from Pro must not undo an old automatic pause.
    val previous = form.editingEntry
    if (userData?.simpleMode == true && previous != null && previous.start == form.startTime &&
        previous.end == form.endTime && previous.pause == form.pauseDuration) net = previous.netDuration
    if (net < 0) net = 0

    // Labels bewusst wie in der TS-App (dort ebenfalls nicht lokalisiert).
    val label = when {
        isManualSpecial || !hasTimeInputs -> when (form.entryType) {
            "vacation" -> "Urlaub"
            "sick" -> "Krank"
            "day_off" -> "Frei"
            else -> "Zeitausgleich"
        }
        else -> {
            val usedCode = if (isDrive) WorkCodes.DRIVE else form.code
            workCodes.firstOrNull { it.id == usedCode }?.label
                ?: if (isDrive) "Fahrzeit" else "Arbeit"
        }
    }

    // Gemischter Krank-Tag: netDuration nur bis Rest-Sollzeit
    if (form.entryType == "sick" && !isManualSpecial) {
        val existingWork = entries
            .filter { ex ->
                ex.date == form.formDate && ex.type == EntryType.WORK &&
                    ex.code != WorkCodes.DRIVE &&
                    (form.editingEntry == null || ex.id != form.editingEntry.id)
            }
            .sumOf { it.netDuration }

        if (existingWork > 0) {
            val dayTarget = scheduledTarget(form.formDate, userData, locale, config)
            net = adjustSickDuration(net, existingWork, dayTarget, locale, config)
        }
    }

    val storedType = if (isDrive) EntryType.WORK else EntryType.fromWire(form.entryType)
    val usedCode = if (isDrive) WorkCodes.DRIVE else form.code
    // Im Manual-Modus für Krank/Urlaub/ZA persistieren wir Start/Ende,
    // damit der Edit-Pfad sie wieder erkennen kann.
    val persistTimes = storedType == EntryType.WORK || isManualSpecial

    val entry = Entry(
        id = form.editingEntry?.id ?: EntryId.of(newEntryId),
        type = storedType,
        date = form.formDate,
        start = if (persistTimes) form.startTime else null,
        end = if (persistTimes) form.endTime else null,
        pause = usedPause,
        pauseIntervals = intervals,
        project = if (storedType == EntryType.WORK) form.project else label,
        code = when {
            userData?.simpleMode == true -> previous?.code // Do not assign a hidden Pro activity.
            storedType == EntryType.WORK -> usedCode
            else -> null
        },
        netDuration = net,
        overnight = (if (userData?.simpleMode == true) form.editingEntry?.overnight == true else form.overnight) && storedType == EntryType.WORK && !isDrive,
    )

    val lastCodeToSave = if (
        userData?.simpleMode != true && storedType == EntryType.WORK && usedCode != 0 &&
        usedCode != WorkCodes.DRIVE && usedCode != WorkCodes.ARRIVAL
    ) usedCode else null

    return SaveEntryResult.Success(entry, lastCodeToSave)
}

/**
 * Default-Zeiten für ein Datum: Ende des letzten Work-Eintrags des Tages
 * (Start == Ende, nahtloses Anschließen) oder 06:00–16:30.
 * Port von getDefaultTimesForDate.
 */
fun getDefaultTimesForDate(entries: List<Entry>, date: String): Pair<String, String> {
    val lastEnd = entries
        .filter { it.date == date && it.type == EntryType.WORK && !it.end.isNullOrEmpty() }
        .sortedBy { it.end }
        .lastOrNull()?.end

    return if (lastEnd != null) lastEnd to lastEnd else "06:00" to "16:30"
}
