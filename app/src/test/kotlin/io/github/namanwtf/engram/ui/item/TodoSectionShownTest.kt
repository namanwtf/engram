package io.github.namanwtf.engram.ui.item

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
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

/** D284: a call or a stay has no TO-DOS card (it stays out of tasks, as it stays out of Link and the AI); every other capture has one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TodoSectionShownTest {
    @get:Rule val rule = createComposeRule()

    private val add get() = ApplicationProvider.getApplicationContext<Application>().getString(R.string.item_todo_add)

    private fun show(item: Item) = rule.setContent {
        EngramTheme(dark = false) {
            ItemDetailContent(item.id, ItemLoad.Ready(ItemDetail(item, emptyList(), emptyList(), emptyList())), FakeItemActions(), onBack = {}, onOpenPerson = {}, onGone = {}, onOpenDay = {})
        }
    }

    @Test fun aCallHasNoToDos() {
        val at = Fakes.clock.millis()
        show(Fakes.screenshot.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG, attachments = emptyList(), call = CallDetails("+91 98765 43210", "Asha", CallType.INCOMING, at, 60)))
        rule.onNodeWithText(add, substring = true).assertDoesNotExist()
    }

    @Test fun aNoteHasToDos() {
        show(Fakes.screenshot.copy(kind = ItemKind.NOTE, source = CaptureSource.MANUAL, attachments = emptyList()))
        rule.onNodeWithText(add, substring = true).assertExists()
    }
}
