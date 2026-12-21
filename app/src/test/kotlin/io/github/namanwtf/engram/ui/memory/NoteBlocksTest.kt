package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.ui.theme.NoteTokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/**
 * D428 on the Note screen: the facts table only when there is a fact beyond how the note came in and when; the person's summary over
 * Atom's, with what was found still in the facts; Atom's summary says where it ran; what was captured says who wrote it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // text is measured as on a phone, so a value wraps and is cut where it would be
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

    private fun show(item: Item, found: List<StoredExtraction> = emptyList(), transcript: TranscriptInfo? = null) = rule.setContent {
        EngramTheme(dark = false) {
            NoteContent(
                item.id, ItemLoad.Ready(ItemDetail(item, found, emptyList(), emptyList(), transcript = transcript, originApp = "WhatsApp")),
                FakeItemActions(), onBack = {}, onSearch = {}, onGone = {},
            )
        }
    }

    private fun typed(text: String = "Buy milk\nand eggs for Sunday") =
        message().copy(kind = ItemKind.NOTE, source = CaptureSource.MANUAL, direction = Direction.SELF, sender = null, type = NoteType.NOTE, text = text)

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
        show(typed())
        rule.onNodeWithText(text(R.string.note_facts)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_fact_from)).assertDoesNotExist()
        // how it came in stays said, as a pill
        rule.onNodeWithText(text(CaptureSource.MANUAL.labelRes())).assertExists()
        rule.onAllNodesWithText(Format.dateTime(at), useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText(text(R.string.note_captured_you)).performScrollTo().assertExists()
    }

    @Test fun withATableHowItCameInAndWhenAreRowsNotPillsToo() {
        show(message(), listOf(found("org", "Toit")))
        rule.onNodeWithText(text(R.string.note_facts)).assertExists()
        // the From row says it with the app; no pill says it alone
        rule.onNodeWithText(text(R.string.note_fact_source_app, text(CaptureSource.NOTIFICATION.labelRes()), "WhatsApp")).assertExists()
        rule.onNodeWithText(text(CaptureSource.NOTIFICATION.labelRes())).assertDoesNotExist()
        // the time it was saved once: the Saved row's, not a pill's as well
        rule.onAllNodesWithText(Format.dateTime(at), useUnmergedTree = true).assertCountEquals(1)
    }

    /** A sensitive note never loses the person's own words: their summary is shown; it still has no facts table. */
    @Test fun aSensitiveNoteKeepsThePersonsSummary() {
        show(message(summary = "Bank code, used for the Croma order").copy(sensitivity = Sensitivity.SENSITIVE), listOf(found("org", "HDFC Bank")))
        rule.onNodeWithText(text(R.string.note_summary_yours)).assertExists()
        rule.onNodeWithText("Bank code, used for the Croma order").assertExists()
        rule.onNodeWithText(text(R.string.note_facts)).assertDoesNotExist()
    }

    @Test fun atomsSummaryTheSameAsTheTitleIsNotSaidTwice() {
        show(message(atom = AtomDigest("Dinner on Friday", " dinner on friday ", "m")))
        rule.onNodeWithText("Dinner on Friday").assertExists()
        rule.onNodeWithText(text(R.string.note_summary_atom)).assertDoesNotExist()
        rule.onNodeWithText("dinner on friday", substring = true).assertDoesNotExist()
    }

    @Test fun anAmountIsWrittenAsMoney() {
        show(typed(), listOf(found("amount", "USD 12.50")))
        rule.onNodeWithText(text(R.string.note_fact_amount)).assertExists()
        rule.onNodeWithText("$12.50").assertExists()
        rule.onNodeWithText("USD 12.50").assertDoesNotExist()
    }

    /** A long value is cut at [NoteTokens.MaxFactLines] lines, so what was captured stays near the top. */
    @Test fun aFactIsTwoLinesAtMost() {
        val long = List(40) { "Someone With A Long Name $it" }.joinToString(" ")
        show(typed(), listOf(found("person", long)))
        val line = with(rule.density) { NoteTokens.FactLine.toPx() }
        val h = rule.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue(h > 1.5f * line && h < 2.5f * line, "two lines ($line px each), was $h px")
    }

    /** A voice note the person retyped (here a journal) still says its words are a transcript, not "You wrote". */
    @Test fun aRetypedVoiceNoteStillSaysItIsATranscript() {
        val voice = typed("Call the plumber\nabout the kitchen tap").copy(kind = ItemKind.VOICE, source = CaptureSource.VOICE, type = NoteType.JOURNAL)
        show(voice, transcript = TranscriptInfo("i1", "a1", "whisper-base", "en", 0.9f, at, at, UserState.AUTO))
        rule.onNodeWithText(text(R.string.note_captured_transcript)).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.note_captured_you)).assertDoesNotExist()
    }
}
