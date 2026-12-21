package io.github.namanwtf.engram.ui.item

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D140, D141, kept by D431: the capture page still shows a call's or a stay's whole card (the Note screen shows its table instead and
 * only the line that it stays on this phone).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CallStayCardTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun show(item: Item) = rule.setContent {
        EngramTheme(dark = false) {
            ItemDetailContent(item.id, ItemLoad.Ready(ItemDetail(item, emptyList(), emptyList(), emptyList())), FakeItemActions(), onBack = {}, onSearch = {}, onGone = {})
        }
    }

    private val at = Fakes.clock.millis()

    @Test fun theCapturePageShowsACallsWholeCard() {
        show(Fakes.screenshot.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG, attachments = emptyList(), recognized = emptyList(),
            call = CallDetails("+91 98765 43210", "Asha", CallType.INCOMING, at, 60)))
        rule.onNodeWithText(text(R.string.call_who, "Asha")).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.call_number, "+91 98765 43210")).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.call_type, text(R.string.call_incoming))).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.call_local_only)).performScrollTo().assertExists()
    }

    @Test fun theCapturePageShowsAStaysWholeCard() {
        show(Fakes.screenshot.copy(kind = ItemKind.STAY, source = CaptureSource.PLACES, attachments = emptyList(), recognized = emptyList(),
            stay = StayDetails(12.97, 77.64, 35.0, at - 3_600_000L, at, placeId = "p1", placeName = "Toit")))
        rule.onNodeWithText(text(R.string.stay_place, "Toit")).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.stay_local_only)).performScrollTo().assertExists()
    }
}
