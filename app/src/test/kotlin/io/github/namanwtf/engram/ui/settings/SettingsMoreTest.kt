package io.github.namanwtf.engram.ui.settings

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.screens.SettingsFakes
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Settings stays short (D434): five rows (What Engram keeps, Backup, Lock and security, Forget, More); everything else is on More,
 * one tap down; and an app's request that waits for an answer brings Apps and AIs to the top, so it is never hidden.
 */
@RunWith(RobolectricTestRunner::class)
// a tall window, so every row of a page is laid out at once
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h2000dp")
class SettingsMoreTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun title(p: SettingsPage) = app.getString(p.titleRes)
    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    private val main = listOf(SettingsPage.SOURCES, SettingsPage.BACKUP, SettingsPage.PRIVACY, SettingsPage.FORGET, SettingsPage.MORE)

    @Test fun theListHasFiveRowsAndMoreHoldsTheRest() {
        assertEquals(main, SettingsGroups.flatMap { it.second })
        assertEquals(
            listOf(
                SettingsPage.LINK, SettingsPage.ACTIVITY, SettingsPage.AI_READING, SettingsPage.CALLS_PLACES, SettingsPage.APPEARANCE,
                SettingsPage.RETENTION, SettingsPage.RUNNING, SettingsPage.ABOUT,
            ),
            MorePages,
        )
        // every page is reachable: on the list, on More, or one level down from a page (Models, Forget by date)
        val reachable = main + MorePages + listOf(SettingsPage.MODELS, SettingsPage.FORGET_DATES)
        assertEquals(SettingsPage.entries.toSet(), reachable.toSet())
        assertEquals(main.toSet(), SettingsPage.entries.filter { it.listed }.toSet())
    }

    @Test fun theListShowsItsRowsAndNotWhatIsOnMore() {
        var opened: SettingsPage? = null
        rule.setContent { EngramTheme(dark = false) { SettingsList(null, { opened = it }, null) } }
        for (p in main) rule.onNodeWithText(title(p)).assertIsDisplayed()
        for (p in MorePages) assertEquals(0, count(title(p)), p.name)
        rule.onNodeWithText(title(SettingsPage.MORE)).performClick()
        assertEquals(SettingsPage.MORE, opened)
    }

    @Test fun aWaitingRequestBringsAppsAndAisToTheTop() {
        var opened: SettingsPage? = null
        var waiting by mutableIntStateOf(2)
        rule.setContent { EngramTheme(dark = false) { SettingsList(null, { opened = it }, null, waiting = waiting) } }
        rule.onNodeWithText("2 requests are waiting for you").assertIsDisplayed()
        rule.onNodeWithText(title(SettingsPage.LINK)).performClick()
        assertEquals(SettingsPage.LINK, opened)
        waiting = 1
        rule.waitForIdle()
        rule.onNodeWithText("1 request is waiting for you").assertIsDisplayed()
        assertEquals(1, count(title(SettingsPage.LINK)))
        // nothing waits: no such row, and Apps and AIs is only on More
        waiting = 0
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("waiting for you", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, count(title(SettingsPage.LINK)))
    }

    @Test fun moreOpensEachOfItsPages() {
        val opened = mutableListOf<SettingsPage>()
        rule.setContent { EngramTheme(dark = false) { MorePage({ opened += it }, onBack = null) } }
        for (p in MorePages) rule.onNodeWithText(title(p)).performClick()
        assertEquals(MorePages, opened)
    }

    @Test fun oldPicturesShowsTheTrialRunOnceCounted() {
        rule.setContent { EngramTheme(dark = false) { RetentionContent(SettingsFakes.shotsOriginals.originals, onBack = null) } }
        rule.onNodeWithText("Would free 379.4 MB, 186 pictures and recordings").assertIsDisplayed()
        rule.onNodeWithText("Pictures and recordings take 820.0 MB now").assertIsDisplayed()
        assertEquals(0, count(app.getString(R.string.retention_counting)))
    }

    @Test fun oldPicturesSaysItIsCountingUntilTheReportComes() {
        rule.setContent { EngramTheme(dark = false) { RetentionContent(report = null, onBack = null) } }
        assertEquals(true, count(app.getString(R.string.retention_title)) >= 1)
        rule.onNodeWithText(app.getString(R.string.retention_counting)).assertIsDisplayed()
    }
}
