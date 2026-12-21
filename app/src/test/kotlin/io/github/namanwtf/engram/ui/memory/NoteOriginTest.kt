package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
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
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.ui.common.Format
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

/**
 * D426: the Note screen's "Where it came from" row. Only a place to open is tappable (and the tap hands the origin to the model, which
 * opens it by ACTION_VIEW); a local source that is gone says so plainly and opens nothing; a web address says Engram cannot check it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NoteOriginTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private val opened = ArrayList<Origin>()
    private val actions: ItemActions = object : ItemActions by FakeItemActions() {
        override fun openOrigin(o: Origin) { opened += o }
    }

    private val note = Fakes.flight
    private val url = "https://www.zomato.com/bangalore/toit-indiranagar-bangalore"

    private fun show(item: Item, o: Origin?, state: OriginState?, app: String? = null) = rule.setContent {
        EngramTheme(dark = false) {
            NoteContent(
                item.id, ItemLoad.Ready(ItemDetail(item, emptyList(), emptyList(), emptyList(), origin = o, originState = state, originApp = app)),
                actions, onBack = {}, onSearch = {}, onGone = {},
            )
        }
    }

    @Test fun aWebAddressOpensAndSaysItCannotBeChecked() {
        val o = Origin(note.id, OriginKind.WEB, url = url, app = "com.android.chrome", at = note.createdAt)
        show(note, o, OriginState.WEB, app = "Chrome")
        rule.onNodeWithText(text(R.string.note_origin_web, "zomato.com")).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_from_app, "Chrome")).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_open)).performScrollTo().assertHasClickAction().performClick()
        rule.waitForIdle()
        assertEquals(listOf(o), opened)
    }

    @Test fun anAddressReadFromTheScreenSaysSo() {
        val o = Origin(note.id, OriginKind.WEB, url = url, at = note.createdAt, how = OriginHow.SCREEN)
        show(note, o, OriginState.WEB)
        rule.onNodeWithText(text(R.string.note_origin_web_screen, "zomato.com")).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertHasClickAction()
    }

    @Test fun anAddressThatIsNotAWebOneIsNotOffered() {
        show(note, Origin(note.id, OriginKind.WEB, url = "javascript:alert(1)", at = note.createdAt), OriginState.WEB)
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_label)).assertHasNoClickAction()
    }

    @Test fun aFileThatIsThereOpens() {
        val o = Origin(note.id, OriginKind.FILE, location = "content://docs.example/document/7", label = "Lease 4B.pdf", at = note.createdAt)
        show(note, o, OriginState.PRESENT)
        rule.onNodeWithText(text(R.string.note_origin_file, "Lease 4B.pdf")).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_open)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(o), opened)
    }

    @Test fun anEventEngramMayNotLookAtIsStillOffered() {
        val o = Origin(note.id, OriginKind.CALENDAR, location = "42", at = note.createdAt)
        show(note, o, OriginState.UNKNOWN)
        rule.onNodeWithText(text(R.string.note_origin_calendar)).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertHasClickAction()
    }

    @Test fun aFileThatIsGoneSaysSoAndOpensNothing() {
        val o = Origin(note.id, OriginKind.FILE, location = "content://docs.example/document/7", label = "Lease 4B.pdf", at = note.createdAt)
        show(note, o, OriginState.GONE)
        rule.onNodeWithText(text(R.string.note_origin_gone)).performScrollTo().assertHasNoClickAction().performClick()
        rule.onNodeWithText(text(R.string.note_origin_gone_file, "Lease 4B.pdf")).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
        rule.waitForIdle()
        assertEquals(emptyList(), opened)
    }

    @Test fun anEventThatIsGoneSaysSo() {
        show(note, Origin(note.id, OriginKind.CALENDAR, location = "42", at = note.createdAt), OriginState.GONE)
        rule.onNodeWithText(text(R.string.note_origin_gone)).assertHasNoClickAction()
        rule.onNodeWithText(text(R.string.note_origin_gone_event)).assertExists()
    }

    @Test fun aFileEngramMayNoLongerOpenSaysSoAndOpensNothing() {
        val o = Origin(note.id, OriginKind.FILE, location = "content://docs.example/document/7", at = note.createdAt)
        show(note, o, OriginState.UNREACHABLE)
        rule.onNodeWithText(text(R.string.note_origin_unreachable_unnamed)).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_label)).assertHasNoClickAction()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
    }

    @Test fun onlyTheAppAndTheTimeAreSaidAndOpenNothing() {
        show(note, Origin(note.id, OriginKind.APP, app = "WhatsApp", at = note.createdAt), OriginState.NONE, app = "WhatsApp")
        rule.onNodeWithText(text(R.string.note_origin_app, "WhatsApp", Format.dateTime(note.createdAt))).assertExists()
        rule.onNodeWithText(text(R.string.note_origin_label)).assertHasNoClickAction()
    }

    @Test fun noAppIsSaidAsNotTold() {
        show(note, Origin(note.id, OriginKind.APP, at = note.createdAt), OriginState.NONE)
        rule.onNodeWithText(text(R.string.note_origin_app_unknown, Format.dateTime(note.createdAt))).assertExists()
    }

    @Test fun noOriginNoRow() {
        show(note, null, null)
        rule.onNodeWithText(text(R.string.note_origin_label)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
    }

    @Test fun aCallShowsNoRowEvenWithAnOrigin() {
        val at = Fakes.clock.millis()
        val call = Fakes.screenshot.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG, attachments = emptyList(), type = NoteType.CALL,
            call = CallDetails("+91 98765 43210", "Asha", CallType.INCOMING, at, 60))
        show(call, Origin(call.id, OriginKind.WEB, url = url, at = at), OriginState.WEB)
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_label)).assertDoesNotExist()
    }
}
