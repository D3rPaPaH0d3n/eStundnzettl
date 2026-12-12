package com.estundnzettl.app.data.sync

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.estundnzettl.app.DemoSession
import com.estundnzettl.app.MainActivity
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

    @Test fun separatingExamplesNeedsExplicitConfirmation() {
        val row = DemoSession().entries.first().toRow()
        val review = DemoReview(row.id, row.reviewKey(), DemoReview.PENDING)
        var result: List<DemoReview>? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val language = I18n.load(activity, "de")
                activity.setContent { EStundnzettlTheme(i18n = language) {
                    DemoReviewDialog(listOf(DemoItem(row, review, true)), { selected, real ->
                        assertFalse(real); result = selected
                    }, mapOf(row.id to review.fingerprint)) {}
                } }
            }
            ui.onNodeWithText("Schon in der Startkopie", substring = true).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Alle offenen getrennt lassen (1)").performScrollTo().performClick()
            ui.runOnIdle { assertNull(result) }
            ui.onNodeWithText("Abbrechen").performClick()
            ui.runOnIdle { assertNull(result) }
            ui.onNodeWithText("Alle offenen getrennt lassen (1)").performScrollTo().performClick()
            ui.onNode(hasText("Getrennt lassen") and hasClickAction() and hasAnyAncestor(isDialog()) and
                hasAnyAncestor(hasAnyDescendant(hasText("außerhalb von Stunden", substring = true)))).performClick()
            ui.runOnIdle { assertEquals(listOf(review), result) }
        }
    }
}
