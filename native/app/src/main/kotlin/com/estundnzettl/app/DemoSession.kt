package com.estundnzettl.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.estundnzettl.core.calc.DEMO_USER
import com.estundnzettl.core.calc.DEMO_WORK_CODES
import com.estundnzettl.core.calc.SaveEntryResult
import com.estundnzettl.core.calc.deriveAppData
import com.estundnzettl.core.calc.generateDemoEntries
import com.estundnzettl.core.calc.getDefaultCalculationConfig
import com.estundnzettl.core.calc.getDefaultTimesForDate
import com.estundnzettl.core.calc.prepareEntryToSave
import com.estundnzettl.core.calc.validateWorkCodeDraft
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import java.time.LocalDate
import java.time.YearMonth

/** Ephemeral guest state, deliberately not Serializable or backed by SavedStateHandle.
 * No real profile, IDs, timer, attachments, database, accounts or export callbacks enter here. */
class DemoSession internal constructor(today: LocalDate = LocalDate.now()) {
    val user = DEMO_USER
    val locale = getLocale("at")
    val config = getDefaultCalculationConfig(locale, user.workDays).copy(vacationCarryoverDays = 3)
    var entries by mutableStateOf(generateDemoEntries(today))
        private set
    var codes by mutableStateOf(DEMO_WORK_CODES)
        private set
    var month by mutableStateOf(YearMonth.from(today))
    var oldestFirst by mutableStateOf(false)
    var form by mutableStateOf<FormUiState?>(null)
    private var nextId = -1L

    fun dashboard() = deriveAppData(
        entries = entries.filter { it.date.startsWith("$month-") }, userData = user,
        viewYear = month.year, viewMonth1Based = month.monthValue, allEntries = entries,
        today = LocalDate.now(), locale = locale, config = config,
    )

    fun add(date: LocalDate) {
        val (start, end) = getDefaultTimesForDate(entries, date.toString())
        form = FormUiState(formDate = date.toString(), startTime = start, endTime = end)
    }

    fun edit(entry: Entry) {
        val original = entries.find { it.id == entry.id } ?: return
        form = editForm(original) { 1 }
    }

    fun delete(entry: Entry) { entries = entries.filterNot { it.id == entry.id } }
    fun update(transform: (FormUiState) -> FormUiState) { form = form?.let(transform) }
    fun addCode(number: String, name: String) = validateWorkCodeDraft(number, name, codes).also { result ->
        result.code?.let { codes = (codes + it).sortedBy { code -> code.id } }
    }

    fun save(): String? {
        val input = form ?: return null
        return when (val result = prepareEntryToSave(
            form = input.asInput(), entries = entries, userData = user, workCodes = codes,
            newEntryId = nextId--, locale = locale, config = config,
        )) {
            SaveEntryResult.RequiresProMode -> "toasts.entry.requiresProMode"
            is SaveEntryResult.StartEqualsEnd -> "toasts.entry.startEqualsEnd"
            is SaveEntryResult.InvalidPause -> "entryForm.invalidPause"
            SaveEntryResult.InvalidOnCallRange -> "toasts.entry.invalidOnCallRange"
            SaveEntryResult.OnCallOverlap -> "toasts.entry.onCallOverlap"
            is SaveEntryResult.Overlap -> "toasts.entry.overlap"
            is SaveEntryResult.Success -> {
                entries = withUpsertedEntry(entries, result.entry)
                month = YearMonth.from(LocalDate.parse(result.entry.date))
                form = null
                null
            }
        }
    }
}
