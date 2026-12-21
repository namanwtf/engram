package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D428 on the Note screen: the facts table only when there is a fact beyond how the note came in and when; the person's summary over
 * Atom's, with what was found still in the facts; Atom's summary says where it ran; what was captured says who wrote it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NoteBlocksTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private val at = 1_765_000_000_000L

    private fun message(summary: String? = null, atom: AtomDigest? = null) = Item(
        id = "i1", kind = ItemKind.MESSAGE, source = CaptureSource.NOTIFICATION, createdAt = at, updatedAt = at, title = "",
        text = "Are we still on for Friday dinner?", dueAt = null, sensitivity = Sensitivity.PERSONAL, direction = Direction.INCOMING,
        sender = "Riya Sharma", app = null, thread = null, state = "active", type = NoteType.MESSAGE, summary = summary, atom = atom,
    )

    private fun found(kind: String, value: String) = StoredExtraction("x-$value", "i1", kind, value, 0, 1, 0.9f, "atom", null, emptyMap(), UserState.AUTO)

    private fun show(item: Item, found: List<StoredExtraction> = emptyList()) = rule.setContent {
        EngramTheme(dark = false) {
            NoteContent(item.id, ItemLoad.Ready(ItemDetail(item, found, emptyList(), emptyList(), originApp = "WhatsApp")), FakeItemActions(), onBack = {}, onSearch = {}, onGone = {})
        }
    }

    @Test fun thePersonsSummaryWinsAndTheFactsStay() {
        show(message(summary = "Said yes, Toit at 8", atom = AtomDigest("Riya asks about dinner", "Toit at 8 if you say yes", "m")), listOf(found("org", "Toit")))
        rule.onNodeWithText(text(R.string.note_summary_yours)).assertExists()
        rule.onNodeWithText("Said yes, Toit at 8").assertExists()
        rule.onNodeWithText("Toit at 8 if you say yes").assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_summary_atom)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_facts)).assertExists()
        rule.onNodeWithText("Riya Sharma").assertExists()
        rule.onNodeWithText("Toit").assertExists()
        // what was captured, said to be the sender's words
        rule.onNodeWithText(text(R.string.note_captured_sender, "Riya Sharma")).performScrollTo().assertExists()
    }

    @Test fun atomsSummarySaysItIsAtomsAndWhereItRan() {
        show(message(atom = AtomDigest("Riya asks about dinner", "Toit at 8 if you say yes", "m")))
        rule.onNodeWithText(text(R.string.note_summary_atom)).assertExists()
        rule.onNodeWithText("Toit at 8 if you say yes").assertExists()
        rule.onNodeWithText(text(R.string.note_summary_yours)).assertDoesNotExist()
    }

    @Test fun atomsSummaryFromTheCloudSaysSo() {
        show(message(atom = AtomDigest("Riya asks about dinner", "Toit at 8 if you say yes", "m", onDevice = false)))
        rule.onNodeWithText(text(R.string.note_summary_atom_cloud)).assertExists()
        rule.onNodeWithText(text(R.string.note_summary_atom)).assertDoesNotExist()
    }

    @Test fun noTableWhenThereIsNothingBeyondHowItCameInAndWhen() {
        val note = message().copy(kind = ItemKind.NOTE, source = CaptureSource.MANUAL, direction = Direction.SELF, sender = null, type = NoteType.NOTE, text = "Buy milk\nand eggs for Sunday")
        show(note)
        rule.onNodeWithText(text(R.string.note_facts)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_fact_from)).assertDoesNotExist()
        // how it came in stays said, as a pill
        rule.onNodeWithText(text(CaptureSource.MANUAL.labelRes())).assertExists()
        rule.onNodeWithText(text(R.string.note_captured_you)).performScrollTo().assertExists()
    }
}
