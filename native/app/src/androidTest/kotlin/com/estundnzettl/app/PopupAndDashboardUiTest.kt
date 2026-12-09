package com.estundnzettl.app

import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.DashboardScreen
import com.estundnzettl.app.ui.DurationWheelDialog
import com.estundnzettl.app.ui.theme.EStundnzettlTheme
import com.estundnzettl.core.calc.deriveAppData
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.UserData
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test

class PopupAndDashboardUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun durationDialogDiscardsOrAppliesWheelSelection() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val i18n = I18n.load(activity, "de")
                activity.setContent {
                    EStundnzettlTheme(i18n = i18n) {
                        var minutes by remember { mutableIntStateOf(480) }
                        var open by remember { mutableStateOf(false) }
                        TextButton(onClick = { open = true }) { Text("$minutes min") }
                        if (open) DurationWheelDialog("Arbeitsdauer", minutes,
                            onConfirm = { minutes = it; open = false }, onDismiss = { open = false })
                    }
                }
            }
            for (save in listOf(false, true)) {
                ui.onNodeWithText("480 min").performClick()
                ui.onNode(isDialog()).assertExists()
                ui.onAllNodes(hasScrollAction())[1].performScrollToIndex(15)
                ui.onNodeWithText(if (save) "Bestätigen" else "Abbrechen").performClick()
                ui.onNodeWithText(if (save) "495 min" else "480 min").assertIsDisplayed()
            }
        }
    }

    @Test fun workedDayCountIsMonthlyNotWeekly() {
        val month = YearMonth.of(2026, 6)
        val profile = UserData(simpleMode = true)
        val locale = getLocale("at")
        val entries = listOf(1, 8).map { day -> Entry(EntryId.of(day.toLong()), date = month.atDay(day).toString(),
            start = "08:00", end = "12:00", netDuration = 240) }
        val data = deriveAppData(entries, profile, month.year, month.monthValue, today = LocalDate.of(2026, 6, 12), locale = locale)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val i18n = I18n.load(activity, "de")
                activity.setContent {
                    EStundnzettlTheme(i18n = i18n) {
                        DashboardScreen(month, data, profile, emptyList(), locale, null, "de",
                            {}, {}, {}, {}, oldestFirst = false, onSetOldestFirst = {})
                    }
                }
            }
            ui.onNodeWithText("2 Tage").assertIsDisplayed()
            for (week in listOf(24, 23)) {
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("KW $week"))
                ui.onNodeWithText("KW $week").assertIsDisplayed()
                ui.onNodeWithText("1 gearbeiteter Tag", useUnmergedTree = true).assertDoesNotExist()
            }
        }
    }
}
