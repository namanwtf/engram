package io.github.namanwtf.engram.ui.settings

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import io.github.namanwtf.engram.core.retention.RetentionCandidate
import io.github.namanwtf.engram.core.retention.RetentionReport
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D427: the trial run's line says what would go, or that nothing would, and when the budget could not be met; never offers a delete. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class OriginalsTrialTest {
    @get:Rule val rule = createComposeRule()

    private fun show(report: RetentionReport) {
        rule.setContent { EngramTheme(dark = false) { OriginalsTrial(report) } }
        rule.waitForIdle()
    }

    @Test fun whatWouldGo() {
        val c = RetentionCandidate("a", 1, 2L * 1024 * 1024, 2, byBudget = false)
        show(RetentionReport(listOf(c, c.copy(itemId = "b", originals = 1)), 10L * 1024 * 1024, budgetUnmet = false, dryRun = true))
        rule.onNodeWithText("Would free 4.0 MB, 3 pictures and recordings").assertIsDisplayed()
        rule.onNodeWithText("Pictures and recordings take 10.0 MB now").assertIsDisplayed()
        rule.onNodeWithText("A trial run: nothing is deleted yet.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("after 3 months, and the oldest first past 2 GB", substring = true).assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("too few", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Delete", substring = true, ignoreCase = false).fetchSemanticsNodes().size)
    }

    @Test fun oneOriginal() {
        show(RetentionReport(listOf(RetentionCandidate("a", 1, 40_000, 1, byBudget = true)), 40_000, budgetUnmet = false, dryRun = true))
        rule.onNodeWithText("Would free 39 KB, 1 picture or recording").assertIsDisplayed()
    }

    @Test fun nothingAndTheBudgetUnmet() {
        show(RetentionReport(emptyList(), 3L * 1024 * 1024, budgetUnmet = true, dryRun = true))
        rule.onNodeWithText("Would free nothing now: every picture and recording is kept").assertIsDisplayed()
        rule.onNodeWithText("too few may go", substring = true).assertIsDisplayed()
    }
}
