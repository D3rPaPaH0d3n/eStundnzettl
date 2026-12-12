package com.estundnzettl.app.data.sync

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.estundnzettl.app.MainActivity
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.EntrySyncHistoryDialog
import com.estundnzettl.app.ui.theme.EStundnzettlTheme
import com.estundnzettl.core.model.WorkCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EntrySyncHistoryCardsUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun overlapCardsShowOneProvisionalBookingButNeverPreselectOrApplyAChoice() {
        val booked = "#1700000000002 · 2026-09-08 · Arbeit · Projekt Gemeinde · 07:00–17:15 · 585 min · Pause 30 min · Code 6"
        val other = "#1788935354791321 · 2026-09-08 · Arbeit · Dion 3.1 · 11:00–16:30 · 330 min · Code 22"
        val event = SyncHistoryItem(
            entryId = 1700000000002L, unread = false,
            summary = "Zwei Zeiteinträge überschneiden sich. Vorläufig zählt nur #1700000000002.\n$booked\n$other",
            alternatives = linkedMapOf("overlap:pair:b" to other, "overlap:pair:a" to booked),
        )
        val inspect = mutableStateOf<Long?>(null)
        val enabled = mutableStateOf(true)
        val resolved = mutableListOf<Pair<Long, String>>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val i18n = I18n.load(activity, "de")
                activity.setContent {
                    EStundnzettlTheme(i18n = i18n) {
                        EntrySyncHistoryDialog(
                            items = listOf(event), inspectEntry = inspect.value, canResolve = enabled.value, syncStatus = "idle",
                            onInspect = { inspect.value = it }, onShowAll = { inspect.value = null },
                            onResolve = { id, version -> resolved += id to version }, onDismiss = {},
                            workCodes = listOf(WorkCode(6, "06 - Steuerung")),
                        )
                    }
                }
            }
            ui.onAllNodesWithText("08.09.").assertCountEquals(2)
            ui.onAllNodesWithText("Vorläufig gewertet").assertCountEquals(1)
            ui.onNodeWithText("9h 45m").assertExists()
            ui.onNodeWithText("5h 30m").assertExists()
            ui.onNodeWithText("06 - Steuerung").assertExists()
            ui.onNodeWithText("Code 22").assertExists()
            ui.onNodeWithText("Projekt Gemeinde").assertHasNoClickAction()
            for (hidden in listOf("1700000000002", "1788935354791321", "GESAMT", "Dokumente")) {
                ui.onNodeWithText(hidden, substring = true).assertDoesNotExist()
            }
            ui.onNodeWithText("Versionen vergleichen").performScrollTo().performClick()
            val keep = "Gewählte Version übernehmen"
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Projekt Gemeinde"))
            ui.onNode(hasText("Projekt Gemeinde") and hasText("Vorläufig gewertet")).assertIsNotSelected()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Dion 3.1"))
            ui.onNodeWithText("Dion 3.1").assertIsNotSelected().performClick()
            ui.onNodeWithText(keep).assertIsEnabled()
            ui.runOnIdle { assertTrue(resolved.isEmpty()); enabled.value = false }
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.runOnIdle { enabled.value = true }
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Dion 3.1"))
            ui.onNodeWithText("Dion 3.1").performClick()
            ui.onNodeWithText(keep).performClick()
            ui.runOnIdle { assertEquals(listOf(event.entryId to "overlap:pair:b"), resolved) }
            ui.onNodeWithText(keep).assertIsNotEnabled()
        }
    }
}
