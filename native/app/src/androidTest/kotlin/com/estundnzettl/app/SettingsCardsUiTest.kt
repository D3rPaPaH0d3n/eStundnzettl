package com.estundnzettl.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.settings.SettingsScreen
import com.estundnzettl.app.ui.theme.EStundnzettlTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsCardsUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun helpIsIndependentAndTheCodeManagerExpandsInline() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val viewModel = ViewModelProvider(activity)[MainViewModel::class.java]
                val strings = I18n.load(activity, "de")
                activity.setContent {
                    EStundnzettlTheme(themeSetting = "dark", i18n = strings) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            SettingsScreen(viewModel, onExportBackup = {}, onImportBackup = {})
                        }
                    }
                }
            }
            fun at(text: String) = ui.onNodeWithText(text).performScrollTo()
            fun checkHelp(info: String, excerpt: String, hidden: String) {
                ui.onNodeWithContentDescription(info).performScrollTo().performClick()
                ui.onNodeWithText(excerpt, substring = true).assertIsDisplayed()
                ui.onNodeWithText("Schließen").performClick()
                ui.onNodeWithText(hidden).assertDoesNotExist()
            }
            checkHelp("Infos zur Aufzeichnungsart", "Deine Einträge und dein Arbeitszeitmodell", "Easy – Arbeitszeiten eintragen")
            checkHelp("Infos zu Tätigkeitscodes", "eine freie Nummer", "Tätigkeitscode anlegen")
            ui.onNodeWithText("Verwalten").assertDoesNotExist()
            at("Tätigkeitscodes").performClick()
            at("Tätigkeitscode anlegen").assertIsDisplayed()
            ui.onNode(isDialog()).assertDoesNotExist()
            at("Preset laden").performClick()
            ui.onNode(isDialog()).assertExists()
            ui.onNodeWithText("Abbrechen").performClick()
            at("Tätigkeitscodes").performClick()
            ui.onNodeWithText("Tätigkeitscode anlegen").assertDoesNotExist()
            for (title in listOf("Backup & Export", "Automatisches PDF-Archiv", "Stundenabgleich")) {
                ui.onNode(hasText(title) and hasText("Aus")).performScrollTo().assertIsDisplayed()
            }
            at("PDF-Versand").assertIsDisplayed()
            ui.onNodeWithText("App jedes Mal wählen").assertExists()
        }
    }
}
