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
        val booked = "#80101 · 2042-04-15 · Arbeit · Testmond Alpha · 08:20–15:55 · 415 min · Pause 40 min · Code 71"
        val other = "#90202 · 2042-04-15 · Arbeit · Teststern 9.4 · 10:05–13:40 · 215 min · Code 83"
        val event = SyncHistoryItem(
            entryId = 80101L, unread = false,
            summary = "Zwei Zeiteinträge überschneiden sich. Vorläufig zählt nur #80101.\n$booked\n$other",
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
                            workCodes = listOf(WorkCode(71, "71 - Sternenstaub")),
                        )
                    }
                }
            }
            ui.onAllNodesWithText("15.04.").assertCountEquals(2)
            ui.onAllNodesWithText("Vorläufig gewertet").assertCountEquals(1)
            ui.onNodeWithText("6h 55m").assertExists()
            ui.onNodeWithText("3h 35m").assertExists()
            ui.onNodeWithText("71 - Sternenstaub").assertExists()
            ui.onNodeWithText("Code 83").assertExists()
            ui.onNodeWithText("Testmond Alpha").assertHasNoClickAction()
            for (hidden in listOf("80101", "90202", "GESAMT", "Dokumente")) {
                ui.onNodeWithText(hidden, substring = true).assertDoesNotExist()
            }
            ui.onNodeWithText("Versionen vergleichen").performScrollTo().performClick()
            val keep = "Gewählte Version übernehmen"
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Testmond Alpha"))
            ui.onNode(hasText("Testmond Alpha") and hasText("Vorläufig gewertet")).assertIsNotSelected()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Teststern 9.4"))
            ui.onNodeWithText("Teststern 9.4").assertIsNotSelected().performClick()
            ui.onNodeWithText(keep).assertIsEnabled()
            ui.runOnIdle { assertTrue(resolved.isEmpty()); enabled.value = false }
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.runOnIdle { enabled.value = true }
            ui.onNodeWithText(keep).assertIsNotEnabled()
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Teststern 9.4"))
            ui.onNodeWithText("Teststern 9.4").performClick()
            ui.onNodeWithText(keep).performClick()
            ui.runOnIdle { assertEquals(listOf(event.entryId to "overlap:pair:b"), resolved) }
            ui.onNodeWithText(keep).assertIsNotEnabled()
        }
    }
}
