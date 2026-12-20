package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.ui.item.ItemDetailContent
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.shell.Dest
import io.github.namanwtf.engram.ui.shell.Detail
import io.github.namanwtf.engram.ui.shell.NavState
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * D420: Memory opens notes, so the capture page (marking a note sensitive, its to-dos, the voice player, Edit, the corrections) is
 * reached from the note's "All details". Drawn as the shell draws the two (`DetailContent`): the note, and over it its capture page;
 * back returns to the note.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NoteDetailsBridgeTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun detail(item: Item) = ItemDetail(item, emptyList(), emptyList(), emptyList())

    @Composable
    private fun Shell(nav: NavState, item: Item) {
        EngramTheme(dark = false) {
            when (val top = nav.top) {
                is Detail.Note -> NoteContent(top.id, ItemLoad.Ready(detail(item)), FakeItemActions(), onBack = { nav.back() }, onSearch = {}, onGone = {}, onDetails = { nav.openDetails(top.id) })
                is Detail.Item -> ItemDetailContent(top.id, ItemLoad.Ready(detail(item)), FakeItemActions(), onBack = { nav.back() }, onSearch = {}, onGone = {}, whyOpenInitially = true)
                else -> Unit
            }
        }
    }

    private fun reachesTheCapturePageAndBack(item: Item) {
        val nav = NavState(Dest.MEMORY, listOf(Detail.Note(item.id)))
        rule.setContent { Shell(nav, item) }
        rule.onNodeWithText(text(R.string.note_all_details)).performClick()
        rule.waitForIdle()
        assertEquals(listOf<Detail>(Detail.Note(item.id), Detail.Item(item.id)), nav.stack.toList())
        // what only the capture page has: the to-dos and, under "Why Engram noticed this", the note's privacy
        rule.onNodeWithText(text(R.string.item_todo_add), substring = true).assertExists()
        rule.onNodeWithText(text(R.string.meta_privacy)).performScrollTo().assertExists()
        rule.runOnIdle { nav.back() }
        rule.onNodeWithText(text(R.string.note_all_details)).assertExists()
        assertEquals(Detail.Note(item.id), nav.top)
    }

    @Test fun aNoteOpensItsCapturePageAndBackReturnsToIt() = reachesTheCapturePageAndBack(Fakes.screenshot)

    /** A sensitive note too: its capture page is where it can be marked otherwise. */
    @Test fun aSensitiveNoteAlsoReachesItsCapturePage() = reachesTheCapturePageAndBack(Fakes.promise.copy(sensitivity = Sensitivity.SENSITIVE))
}
