package com.estundnzettl.app.data.sync

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.estundnzettl.app.DemoSession
import com.estundnzettl.app.MainActivity
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.data.db.DemoItem
import com.estundnzettl.app.data.db.DemoReview
import com.estundnzettl.app.data.db.reviewKey
import com.estundnzettl.app.data.toRow
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.DemoReviewDialog
import com.estundnzettl.app.ui.DemoScreen
import com.estundnzettl.app.ui.theme.EStundnzettlTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun guestDashboardHasExplicitExitEvenInForm() {
        val guest = DemoSession(); var left = false
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val language = I18n.load(activity, "de")
                activity.setContent { EStundnzettlTheme(i18n = language) { DemoScreen(guest, "de") { left = true } } }
            }
            ui.onNodeWithText("Demo beenden").assertIsDisplayed()
            ui.onNodeWithContentDescription("Demo-Eintrag anlegen").performClick()
            ui.runOnIdle { assertNotNull(guest.form) }
            ui.onNodeWithText("Demo beenden").performClick()
            ui.runOnIdle { assertTrue(left) }
        }
    }

    @Test fun normalStartupCreatesNoExamplesAndASecondExplicitSessionStartsFresh() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: MainViewModel
            scenario.onActivity { model = ViewModelProvider(it)[MainViewModel::class.java] }
            ui.waitUntil(20_000) { !model.state.value.loading }
            ui.onNodeWithText("mögliche Demoeinträge", substring = true).assertDoesNotExist()
            ui.onNodeWithText("Getrennte Altbuchungen").assertDoesNotExist()
            ui.runOnIdle {
                assertNull(model.state.value.demo)
                val original = model.rawAllEntries().toList()
                model.openDemo()
                val guest = checkNotNull(model.state.value.demo)
                val count = guest.entries.size
                assertTrue(count > 0)
                guest.delete(guest.entries.first()); assertEquals(count - 1, guest.entries.size)
                model.leaveDemo(); assertNull(model.state.value.demo)
                assertEquals(original, model.rawAllEntries())
                model.openDemo(); assertNotSame(guest, model.state.value.demo)
                model.leaveDemo(); assertEquals(original, model.rawAllEntries())
            }
        }
    }

    @Test fun optionalRecoveryNeedsConfirmationOnlyWhenReinstatingAnEntry() {
        val row = DemoSession().entries.first().toRow()
        val review = DemoReview(row.id, row.reviewKey(), DemoReview.SEPARATE)
        var result: List<DemoReview>? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val language = I18n.load(activity, "de")
                activity.setContent { EStundnzettlTheme(i18n = language) {
                    DemoReviewDialog(listOf(DemoItem(row, review, true)), { selected, real ->
                        assertTrue(real); result = selected
                    }, mapOf(row.id to review.fingerprint)) {}
                } }
            }
            ui.onNodeWithText("Schon in der Startkopie", substring = true).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Alle offenen", substring = true).assertDoesNotExist()
            ui.onNodeWithText("Wieder trennen").assertDoesNotExist()
            ui.onNodeWithText("Als echt werten").performScrollTo().performClick()
            ui.runOnIdle { assertNull(result) }
            ui.onNodeWithText("Abbrechen").performClick()
            ui.runOnIdle { assertNull(result) }
            ui.onNodeWithText("Als echt werten").performScrollTo().performClick()
            ui.onNode(hasText("Als echt werten") and hasClickAction() and hasAnyAncestor(isDialog()) and
                hasAnyAncestor(hasAnyDescendant(hasText("regulären Buchungen", substring = true)))).performClick()
            ui.runOnIdle { assertEquals(listOf(review), result) }
        }
    }
}
