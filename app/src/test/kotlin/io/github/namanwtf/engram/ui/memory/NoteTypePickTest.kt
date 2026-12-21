package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D425: the note's type is a pill on the Note screen; a tap opens the choice, and a pick is handed to the store as the person's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NoteTypePickTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val picked = ArrayList<Pair<String, NoteType>>()
    private val actions: ItemActions = object : ItemActions by FakeItemActions() {
        override fun setType(id: String, type: NoteType) { picked += id to type }
    }

    private val change = SemanticsMatcher("taps to change the type") { it.config.getOrNull(SemanticsActions.OnClick)?.label == text(R.string.note_type_change) }

    private fun show(item: Item) = rule.setContent {
        EngramTheme(dark = false) {
            NoteContent(item.id, ItemLoad.Ready(ItemDetail(item, emptyList(), emptyList(), emptyList())), actions, onBack = {}, onSearch = {}, onGone = {})
        }
    }

    @Test fun aPickIsHandedToTheStoreAndTheChoiceCloses() {
        val note = Fakes.voice.copy(type = NoteType.VOICE)
        show(note)
        rule.onNodeWithText(text(R.string.note_type_voice)).assertExists()
        rule.onNode(change).performClick()
        rule.onNodeWithText(text(R.string.note_type_pick_title)).assertExists()
        rule.onNodeWithText(text(R.string.note_type_learned)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(note.id to NoteType.LEARNED), picked)
        rule.onNodeWithText(text(R.string.note_type_pick_title)).assertDoesNotExist()
    }

    @Test fun theTypeItHasIsNotPickedAgain() {
        val note = Fakes.voice.copy(type = NoteType.VOICE)
        show(note)
        rule.onNode(change).performClick()
        rule.onNodeWithText(text(R.string.note_type_learned)).assertExists()
        rule.onNodeWithText(text(R.string.action_cancel)).performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), picked)
        rule.onNodeWithText(text(R.string.note_type_pick_title)).assertDoesNotExist()
    }

    @Test fun aCallOffersNoChoice() {
        val at = Fakes.clock.millis()
        show(Fakes.screenshot.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG, attachments = emptyList(), type = NoteType.CALL,
            call = CallDetails("+91 98765 43210", "Asha", CallType.INCOMING, at, 60)))
        // said (a call's title is "Call" too), never offered
        assertTrue(rule.onAllNodesWithText(text(R.string.note_type_call)).fetchSemanticsNodes().isNotEmpty())
        rule.onNode(change).assertDoesNotExist()
    }

    @Test fun aStayOffersNoChoice() {
        val at = Fakes.clock.millis()
        show(Fakes.screenshot.copy(kind = ItemKind.STAY, source = CaptureSource.PLACES, attachments = emptyList(), type = NoteType.PLACE,
            stay = StayDetails(28.6, 77.2, 20.0, at - 7_200_000, at - 3_600_000)))
        assertTrue(rule.onAllNodesWithText(text(R.string.note_type_place)).fetchSemanticsNodes().isNotEmpty())
        rule.onNode(change).assertDoesNotExist()
    }
}
