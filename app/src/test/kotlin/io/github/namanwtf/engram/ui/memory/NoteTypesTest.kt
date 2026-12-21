package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.RecognizedText
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.common.PictureLoader
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.ItemActions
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
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D431 on the Note screen: a call and a stay are their own table (a missed call marked), with only that it stays on this phone below;
 * a picture is cut so the page stays in sight and a tap shows all of it; the web addresses read in it open as a way back does (never a
 * sensitive note's); a link note is a card with its site and title, which takes the place of the way-back row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteTypesTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
    private fun plural(id: Int, n: Int) = ApplicationProvider.getApplicationContext<Application>().resources.getQuantityString(id, n, n)

    private val at = 1_765_000_000_000L
    private val opened = ArrayList<Origin>()
    private val actions: ItemActions = object : ItemActions by FakeItemActions() {
        override fun openOrigin(o: Origin) { opened += o }
    }

    private fun item(
        kind: ItemKind = ItemKind.NOTE, source: CaptureSource = CaptureSource.MANUAL, type: NoteType = NoteType.NOTE, text: String = "",
        sensitivity: Sensitivity = Sensitivity.PERSONAL,
    ) = Item(
        id = "i1", kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = text, dueAt = null,
        sensitivity = sensitivity, direction = Direction.SELF, sender = null, app = null, thread = null, state = "active", type = type,
    )

    private fun show(d: ItemDetail, tall: Boolean = false) = rule.setContent {
        EngramTheme(dark = false) {
            val pictures = PictureLoader { _, _ -> if (tall) Fakes.picture(0, 360, 800) else Fakes.picture(0) }
            CompositionLocalProvider(LocalPictureLoader provides pictures) {
                NoteContent(d.item.id, ItemLoad.Ready(d), actions, onBack = {}, onSearch = {}, onGone = {})
            }
        }
    }

    private fun detail(item: Item, origin: Origin? = null, state: OriginState? = null, app: String? = null, visits: Int? = null) =
        ItemDetail(item, emptyList(), emptyList(), emptyList(), origin = origin, originState = state, originApp = app, visits = visits)

    private fun clickLabelled(label: String) = SemanticsMatcher("taps to $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

    // ---- a call and a stay --------------------------------------------------------------------------------------------------------

    private fun call(c: CallDetails, sensitivity: Sensitivity = Sensitivity.PERSONAL) =
        item(ItemKind.CALL, CaptureSource.CALL_LOG, sensitivity = sensitivity).copy(call = c)

    @Test fun aCallIsItsOwnTableAndBelowItOnlyThatItStaysOnThisPhone() {
        show(detail(call(CallDetails("+91 98450 12345", "Riya Sharma", CallType.OUTGOING, at, 372))))
        rule.onNodeWithText(text(R.string.call_details)).assertExists()
        rule.onNodeWithText(text(R.string.note_facts)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_fact_which_way)).assertExists()
        rule.onNodeWithText(text(R.string.call_outgoing)).assertExists()
        rule.onNodeWithText(text(R.string.note_fact_how_long)).assertExists()
        rule.onNodeWithText("+91 98450 12345").assertExists()
        // the capture page's lines are not said again
        rule.onNodeWithText(text(R.string.call_type, text(R.string.call_outgoing))).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.call_who, "Riya Sharma")).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.call_local_only)).performScrollTo().assertExists()
        // a call is never linked or opened elsewhere: no way back, no web address, no card
        rule.onNodeWithText(text(R.string.note_picture_links)).assertDoesNotExist()
    }

    @Test fun aMissedCallSaysSoAndHasNoLength() {
        show(detail(call(CallDetails("+91 80 4719 2200", null, CallType.MISSED, at, 0))))
        rule.onNodeWithText(text(R.string.call_missed)).assertExists()
        rule.onNodeWithText(text(R.string.note_fact_how_long)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_fact_number)).assertDoesNotExist()
    }

    private val toit = StayDetails(12.97, 77.64, 35.0, at, at + 2 * 3_600_000L, placeId = "p1", placeName = "Toit")

    @Test fun aStaySaysThePlaceAndHowManyStaysThereAre() {
        show(detail(item(ItemKind.STAY, CaptureSource.PLACES).copy(stay = toit), visits = 6))
        rule.onNodeWithText(text(R.string.stay_details)).assertExists()
        assertTrue(rule.onAllNodes(hasText("Toit")).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText(plural(R.plurals.note_fact_visits_value, 6)).assertExists()
        // the capture page's lines are not said again below the table
        rule.onNodeWithText(text(R.string.stay_place, "Toit")).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.stay_local_only)).performScrollTo().assertExists()
    }

    @Test fun anUnnamedPlaceSaysTheNearestNamedOneAndHasNoCount() {
        show(detail(item(ItemKind.STAY, CaptureSource.PLACES).copy(stay = toit.copy(placeId = null, placeName = null, nearName = "Toit", nearM = 300.0)), visits = 6))
        rule.onNodeWithText(text(R.string.note_fact_visits)).assertDoesNotExist()
        assertTrue(rule.onAllNodes(hasText("Toit", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aSensitiveStayHasNoCountOfTheOtherStays() {
        show(detail(item(ItemKind.STAY, CaptureSource.PLACES, sensitivity = Sensitivity.SENSITIVE).copy(stay = toit), visits = 6))
        rule.onNodeWithText(text(R.string.note_fact_visits)).assertDoesNotExist()
        rule.onNodeWithText(plural(R.plurals.note_fact_visits_value, 6)).assertDoesNotExist()
    }

    // ---- a picture ---------------------------------------------------------------------------------------------------------------

    private fun shot(read: String, sensitivity: Sensitivity = Sensitivity.PERSONAL) =
        item(ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT, NoteType.SCREENSHOT, sensitivity = sensitivity).copy(
            attachments = listOf(Attachment("a1", "i1", "image", "image/png", 1, at)),
            recognized = listOf(RecognizedText("r1", "i1", "a1", "ocr", read, 0.9f, "latin", at)),
        )

    @Test fun aTallPictureIsCutSoThePageStaysInSightAndATapShowsAllOfIt() {
        show(detail(shot("Booking confirmed")), tall = true)
        rule.waitForIdle()
        val picture = rule.onNodeWithContentDescription(text(R.string.item_picture))
        val cut = picture.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(NoteTokens.PictureMaxHeight, cut)
        picture.assertHasClickAction()
        rule.onNode(clickLabelled(text(R.string.note_picture_whole))).performClick()
        rule.waitForIdle()
        val whole = picture.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue(whole > 400.dp, "the whole picture: $whole")
        // and a tap makes it small again
        rule.onNode(clickLabelled(text(R.string.note_picture_less))).performClick()
        rule.waitForIdle()
        assertEquals(NoteTokens.PictureMaxHeight, picture.getUnclippedBoundsInRoot().let { it.bottom - it.top })
    }

    @Test fun theWebAddressesReadInAPictureOpenAsAWayBackDoes() {
        show(detail(shot("Manage: https://www.zomato.com/b/TX81Q.\nMap https://maps.app.goo.gl/Toit42 and again https://www.zomato.com/b/TX81Q, ftp://x.org mailto:a@b.c")))
        rule.onNodeWithText(text(R.string.note_picture_links)).performScrollTo().assertExists()
        rule.onNode(clickLabelled(text(R.string.note_picture_link_open, "maps.app.goo.gl"))).performScrollTo().assertExists()
        rule.onNode(clickLabelled(text(R.string.note_picture_link_open, "zomato.com"))).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(Origin("i1", OriginKind.WEB, url = "https://www.zomato.com/b/TX81Q", at = at, how = OriginHow.SCREEN)), opened)
        // each once, and only what Engram opens (D426)
        assertEquals(1, rule.onAllNodesWithText("https://www.zomato.com/b/TX81Q").fetchSemanticsNodes().size)
        rule.onNodeWithText("ftp://x.org").assertDoesNotExist()
    }

    @Test fun aSensitivePicturesAddressesAreNotOffered() {
        val d = detail(shot("Sign in: https://bank.example.com/login?token=91AB", Sensitivity.SENSITIVE))
        assertEquals(emptyList(), NotePictureLinks.of(d))
        // nor a call's or a stay's, whatever their words hold
        assertEquals(emptyList(), NotePictureLinks.of(detail(shot("https://bank.example.com/x").copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG))))
        show(d)
        rule.onNodeWithText(text(R.string.note_picture_links)).assertDoesNotExist()
        rule.onNode(clickLabelled(text(R.string.note_picture_link_open, "bank.example.com"))).assertDoesNotExist()
    }

    @Test fun theAddressItsWayBackOpensIsNotOfferedTwice() {
        val url = "https://www.zomato.com/b/TX81Q"
        val d = detail(shot("Manage: $url"), Origin("i1", OriginKind.WEB, url = url, at = at, how = OriginHow.SCREEN), OriginState.WEB)
        assertEquals(emptyList(), NotePictureLinks.of(d))
        show(d)
        rule.onNodeWithText(text(R.string.note_picture_links)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_web_screen, "zomato.com")).performScrollTo().assertExists()
    }

    /**
     * The review's case (D431): a sensitive screenshot whose way back was read off its screen, with a second address in it, offers
     * neither to another app: no address rows, no card (even when the person made it a Link), no way-back row. The words stay readable.
     */
    @Test fun aSensitiveScreenshotOffersNoAddressReadOffItsScreen() {
        val token = "https://bank.example.com/login?token=91AB"
        val read = "Sign in: $token\nHelp: https://help.example.com/otp"
        for (how in listOf(OriginHow.SCREEN, OriginHow.BACKFILL)) for (type in listOf(NoteType.SCREENSHOT, NoteType.LINK)) {
            val d = detail(shot(read, Sensitivity.SENSITIVE).copy(type = type), Origin("i1", OriginKind.WEB, url = token, at = at, how = how), OriginState.WEB)
            assertEquals(emptyList(), NotePictureLinks.of(d), "$how $type")
            assertNull(NoteLinkCards.of(d), "$how $type")
        }
        val d = detail(shot(read, Sensitivity.SENSITIVE).copy(type = NoteType.LINK), Origin("i1", OriginKind.WEB, url = token, at = at, how = OriginHow.SCREEN), OriginState.WEB)
        show(d)
        rule.onNodeWithText(text(R.string.note_picture_links)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_web_screen, "bank.example.com")).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.note_origin_label)).assertDoesNotExist()
        rule.onNode(clickLabelled(text(R.string.note_origin_open))).assertDoesNotExist()
        rule.onNode(clickLabelled(text(R.string.note_picture_link_open, "help.example.com"))).assertDoesNotExist()
        assertTrue(rule.onAllNodes(hasClickAction() and hasText("bank.example.com", substring = true)).fetchSemanticsNodes().isEmpty())
        // the person can still read it
        rule.onNode(hasText(token, substring = true)).performScrollTo().assertExists()
        rule.waitForIdle()
        assertEquals(emptyList(), opened)
    }

    @Test fun theSameScreenshotNotSensitiveOffersAllOfIt() {
        val token = "https://bank.example.com/login?token=91AB"
        val o = Origin("i1", OriginKind.WEB, url = token, at = at, how = OriginHow.SCREEN)
        val d = detail(shot("Sign in: $token\nHelp: https://help.example.com/otp"), o, OriginState.WEB)
        assertEquals(listOf("https://help.example.com/otp"), NotePictureLinks.of(d).map { it.url })
        assertEquals(o, NoteLinkCards.of(d.copy(item = d.item.copy(type = NoteType.LINK)))?.origin)
        show(d)
        rule.onNodeWithText(text(R.string.note_origin_web_screen, "bank.example.com")).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.note_picture_links)).performScrollTo().assertExists()
    }

    @Test fun atMostFiveAddressesAreOffered() {
        val read = (1..8).joinToString(" ") { "https://site$it.example.com/" }
        assertEquals((1..5).map { "site$it.example.com" }, NotePictureLinks.of(detail(shot(read))).map { it.host })
    }

    // ---- a link ------------------------------------------------------------------------------------------------------------------

    private val url = "https://www.zomato.com/bangalore/toit-indiranagar-bangalore"
    private fun page(sensitivity: Sensitivity = Sensitivity.PERSONAL, text: String = "Toit, Indiranagar: table bookings $url") =
        item(ItemKind.WEB, CaptureSource.SHARE, NoteType.LINK, text = text, sensitivity = sensitivity)

    @Test fun aLinkIsACardWithItsSiteAndTitleThatOpensIt() {
        val o = Origin("i1", OriginKind.WEB, url = url, app = "com.android.chrome", at = at)
        show(detail(page(), o, OriginState.WEB, app = "Chrome"))
        rule.onNode(hasText("zomato.com") and hasText(url) and hasClickAction()).assertExists()
        // the card says what the way back said; there is no second row for it
        assertEquals(1, rule.onAllNodesWithText(text(R.string.note_origin_web, "zomato.com"), substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithText(text(R.string.note_origin_open)).assertDoesNotExist()
        assertEquals(1, rule.onAllNodes(clickLabelled(text(R.string.note_origin_open))).fetchSemanticsNodes().size)
        rule.onNode(clickLabelled(text(R.string.note_origin_open))).performClick()
        rule.waitForIdle()
        assertEquals(listOf(o), opened)
    }

    @Test fun aLinkWithNoWayBackIsACardOfTheAddressInIt() {
        val card = NoteLinkCards.of(detail(page()))!!
        assertEquals(url, card.url)
        assertEquals("zomato.com", card.host)
        assertEquals(Origin("i1", OriginKind.WEB, url = url, at = at), card.origin)
    }

    @Test fun aSensitiveLinkIsACardOnlyOfAWayBackASourceSaid() {
        assertNull(NoteLinkCards.of(detail(page(Sensitivity.SENSITIVE))))
        val o = Origin("i1", OriginKind.WEB, url = url, at = at)
        assertEquals(o, NoteLinkCards.of(detail(page(Sensitivity.SENSITIVE), o, OriginState.WEB))?.origin)
        // but never one read off a screen (D431)
        assertNull(NoteLinkCards.of(detail(page(Sensitivity.SENSITIVE), o.copy(how = OriginHow.SCREEN), OriginState.WEB)))
    }

    @Test fun onlyALinkNoteThatOpensIsACard() {
        // another type of note, an address Engram does not open, a way back it cannot reach: the way-back row as it was
        assertNull(NoteLinkCards.of(detail(page().copy(type = NoteType.NOTE))))
        assertNull(NoteLinkCards.of(detail(page(text = "ftp://x.org/a"))))
        val o = Origin("i1", OriginKind.WEB, url = url, at = at)
        assertNull(NoteLinkCards.of(detail(page(), o, OriginState.UNREACHABLE)))
        val app = Origin("i1", OriginKind.APP, app = "com.whatsapp", at = at)
        assertNull(NoteLinkCards.of(detail(page(text = "nothing to open"), app, OriginState.NONE)))
    }

    @Test fun aLinkSharedFromAnAppIsACardOfItsAddressAndStillSaysTheApp() {
        val app = Origin("i1", OriginKind.APP, app = "com.whatsapp", at = at)
        assertEquals(url, NoteLinkCards.of(detail(page(), app, OriginState.NONE))?.url)
        show(detail(page(), app, OriginState.NONE, app = "WhatsApp"))
        rule.onNode(hasText("zomato.com") and hasClickAction()).assertExists()
        // the way back is the app it came from: still its own row
        assertTrue(rule.onAllNodes(hasText(text(R.string.note_origin_label)) or hasText(text(R.string.note_origin_open))).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aCallOrAStayIsNeverACard() {
        assertNull(NoteLinkCards.of(detail(call(CallDetails("1", null, CallType.MISSED, at, 0)).copy(type = NoteType.LINK, text = url))))
    }
}
