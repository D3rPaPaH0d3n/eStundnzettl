package com.estundnzettl.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Rule
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.settings.CalculationSection
import com.estundnzettl.app.ui.theme.EStundnzettlTheme
import com.estundnzettl.core.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class CalculationSettingsUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    private fun page(label: String) = ui.onNodeWithText(label, substring = true).performScrollTo()

    @Test fun topicsHelpAndRecalculationAtLargeFont() {
        val changes = AtomicInteger()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val i18n = I18n.load(activity, "de")
                activity.setContent {
                    var config by remember { mutableStateOf(CalculationConfig(2310, OvertimeMode.SPLIT, 2400,
                        SickOnWorkDayMode.CAP_TO_TARGET, HolidaySetConfig(), HalfDayConfig(),
                        HolidayOnWorkDayMode.ADDITIVE, vacationAllowanceDays = 25,
                        overtimeAccount = OvertimeAccountConfig(enabled = true))) }
                    EStundnzettlTheme(i18n = i18n) {
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
                                CalculationSection(config, "de", onPatch = { config = it(config) },
                                    onRecalculate = { changes.incrementAndGet() }, onMessage = {})
                            }
                        }
                    }
                }
            }
            page("38,5 h").assertIsDisplayed()
            page("Krankenstunden nur bis zur geplanten Zeit").assertIsDisplayed()
            ui.onNodeWithContentDescription("Beispiel zur Krankenregel").performScrollTo().performClick()
            ui.onNodeWithText("Bis zu 5 Krankenstunden", substring = true).assertIsDisplayed()
            ui.onNodeWithText("Schließen").performClick()
            page("Arbeit und Krankenstand am selben Tag").performClick()
            ui.onNode(isDialog()).assertExists()
            ui.onNode(hasText("Krankenstunden nur bis zur geplanten Zeit") and hasAnyAncestor(isDialog())).assertIsSelected()
            ui.onNodeWithText("Schließen").performClick()
            page("Krankenstunden nur bis zur geplanten Zeit").assertIsDisplayed()
            for ((option, outcome) in listOf("Krankenstunden zusätzlich zählen" to "Zettl zählt 9 Stunden",
                "Nur die Arbeitsstunden zählen" to "nur die 3 Arbeitsstunden")) {
                page("Arbeit und Krankenstand am selben Tag").performClick()
                ui.onNodeWithText(option).performClick()
                page(option).assertIsDisplayed()
                ui.onNodeWithContentDescription("Beispiel zur Krankenregel").performScrollTo().performClick()
                ui.onNodeWithText(outcome, substring = true).assertIsDisplayed()
                ui.onNodeWithText("Schließen").performClick()
            }
            page("Übertrag aktiv").assertIsDisplayed()
            page("Automatische Pausen").performClick()
            page("ohne manuelle Pause").assertIsDisplayed()
            ui.onNodeWithText("JAHRESANSPRUCH").assertDoesNotExist()
            page("Urlaub").performClick()
            page("JAHRESANSPRUCH").assertIsDisplayed()
            ui.onNodeWithText("ohne manuelle Pause", substring = true).assertDoesNotExist()
            page("Feiertage & Halbtage").performClick()
            page("Feiertage deiner Region").assertIsDisplayed()
            page("Feiertage & Halbtage").performClick()
            page("Alle Einträge neu berechnen").performClick()
            ui.onNodeWithText("Jetzt neu berechnen").assertIsDisplayed()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            assertNotNull(device.wait(androidx.test.uiautomator.Until.findObject(
                androidx.test.uiautomator.By.text("Jetzt neu berechnen")), 4000))
            device.pressBack()
            ui.onNodeWithText("Jetzt neu berechnen").assertDoesNotExist()
            ui.runOnIdle { assertEquals(0, changes.get()) }
            page("Alle Einträge neu berechnen").performClick()
            ui.onNodeWithText("auch frühere Einträge", substring = true).assertIsDisplayed()
            ui.onNodeWithText("Abbrechen").performClick()
            ui.runOnIdle { assertEquals(0, changes.get()) }
            page("Alle Einträge neu berechnen").performClick()
            ui.onNodeWithText("Jetzt neu berechnen").performClick()
            ui.runOnIdle { assertEquals(1, changes.get()) }
        }
    }
}
