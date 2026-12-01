package com.estundnzettl.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.estundnzettl.app.ui.WeekendDatePickerDialog
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.core.calc.formatHalfDays
import com.estundnzettl.core.calc.parseVacationOpeningHalfDays
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.VacationOpeningBalance
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun VacationOpeningEditor(
    config: CalculationConfig,
    language: String,
    onPatch: ((CalculationConfig) -> CalculationConfig) -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val opening = config.vacationOpening
    val locale = if (language == "en") Locale.ENGLISH else Locale.GERMAN
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    var editing by rememberSaveable { mutableStateOf(false) }
    var date by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    val days = parseVacationOpeningHalfDays(input)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsFieldLabel(t.t("settings.calc.vacationOpening.title"))
        if (!editing) {
            if (opening != null) Text(t.t("settings.calc.vacationOpening.summary",
                "days" to formatHalfDays(opening.remainingHalfDays, language),
                "date" to LocalDate.parse(opening.date).format(formatter)))
            ActionButton(t.t(if (opening == null) "settings.calc.vacationOpening.set" else "settings.calc.vacationOpening.edit"), colors.accent) {
                date = opening?.date ?: LocalDate.now().toString()
                input = opening?.let { formatHalfDays(it.remainingHalfDays, language) } ?: ""
                editing = true
            }
        } else {
            val selected = LocalDate.parse(date)
            SelectRow(t.t("settings.calc.vacationOpening.date"), selected.format(formatter)) { pickDate = true }
            if (pickDate) WeekendDatePickerDialog(selected, locale, onConfirm = {
                date = it.toString(); pickDate = false
            }, onDismiss = { pickDate = false })
            OutlinedTextField(
                value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(t.t("settings.calc.vacationOpening.days")) },
                supportingText = { Text(t.t(if (input.isNotEmpty() && days == null)
                    "settings.calc.vacationOpening.invalid" else "settings.calc.vacationOpening.hint")) },
                singleLine = true, isError = input.isNotEmpty() && days == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            ActionButton(t.t("common.save"), colors.accent, enabled = days != null) {
                if (days != null) {
                    onPatch { it.copy(vacationOpening = VacationOpeningBalance(date, days)) }
                    editing = false
                }
            }
            if (opening != null) ActionButton(t.t("settings.calc.vacationOpening.reset"), colors.textSecondary) {
                onPatch { it.copy(vacationOpening = null) }; editing = false
            }
            ActionButton(t.t("common.cancel"), colors.textSecondary) { editing = false }
        }
    }
}
