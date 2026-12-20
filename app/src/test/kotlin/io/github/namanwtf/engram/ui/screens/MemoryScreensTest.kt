package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.PlainTitle
import io.github.namanwtf.engram.core.model.RecognizedText
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.home.HomeActions
import io.github.namanwtf.engram.ui.home.HomeAi
import io.github.namanwtf.engram.ui.memory.MemoryActions
import io.github.namanwtf.engram.ui.memory.MemoryContent
import io.github.namanwtf.engram.ui.memory.NoteContent
import io.github.namanwtf.engram.ui.shell.SinglePaneLayout
import io.github.namanwtf.engram.ui.shell.TwoPaneLayout
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.state.MemoryState
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.SearchKey
import io.github.namanwtf.engram.ui.state.SearchRange
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Memory and Note screens (D419, plan section 5, screens 1 and 2), built beside Home: drawn on the JVM as [ScreensTest] is, light
 * and dark, phone and unfolded, with made-up data ([Fakes], [MemoryFakes]). Unfolded, the list is on the left and the note on the right.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class MemoryScreensTest(private val device: ScreensTest.Device, private val dark: Boolean) {
    init {
        RuntimeEnvironment.setQualifiers(device.size + (if (dark) "-night" else "-notnight") + "-hdpi")
        Format.clock = Fakes.clock
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Fakes.zone))
    }

    @get:Rule val rule = createComposeRule()

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")
    private val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.6))
    private val phone = listOf(ScreensTest.Device.PHONE)

    private fun shoot(name: String, devices: List<ScreensTest.Device> = ScreensTest.Device.entries, content: @Composable (twoPane: Boolean) -> Unit) {
        if (device !in devices) return
        rule.setContent {
            EngramTheme(dark = dark) {
                CompositionLocalProvider(LocalPictureLoader provides Fakes.pictures) {
                    PhoneFrame { content(device == ScreensTest.Device.UNFOLDED) }
                }
            }
        }
        rule.waitForIdle()
        val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
    }

    /** The Memory list on one pane, or beside [note] on two (nothing open: the plain line of the empty pane). */
    @Composable
    private fun Memory(two: Boolean, state: MemoryState, note: ItemDetail?, query: String = "", found: SearchState = SearchState(), ai: HomeAi = HomeAi(on = true)) {
        val list = @Composable { MemoryContent(state, query, found, if (two) note?.item?.id else null, NoMemory, ai, onBack = {}) }
        if (!two) return SinglePaneLayout(list, fab = null)
        TwoPaneLayout(list, detail = { if (note != null) Note(note, back = false) else io.github.namanwtf.engram.ui.shell.DetailPlaceholder(io.github.namanwtf.engram.ui.shell.Dest.MEMORY) }, fab = null)
    }

    @Composable
    private fun Note(d: ItemDetail, back: Boolean = true) {
        NoteContent(d.item.id, ItemLoad.Ready(d), FakeItemActions(), onBack = if (back) ({}) else null, onSearch = {}, onGone = {})
    }

    // ---- Memory -----------------------------------------------------------------------------------------------------------------

    /** Pinned notes first, then the newest; a sensitive note's row shows no code (D411). Unfolded: the opened note beside the list. */
    @Test fun memory() = shoot("memory") { two -> Memory(two, MemoryFakes.state, MemoryFakes.screenshotNote) }

    /** A new memory: one line of what to do, and Add. "Ask Atom" is not shown while Atom's AI is off. */
    @Test fun memoryEmpty() = shoot("memory-empty") { two -> Memory(two, MemoryState(loaded = true), null, ai = HomeAi(on = false)) }

    /** Typing searches; "Ask Atom" under the field asks Atom the words typed, and its answer stands above the results. */
    @Test fun memorySearch() = shoot("memory-search", devices = phone) {
        val q = "when is dinner with Riya"
        val found = DayFakes.found.copy(key = SearchKey(q, emptySet(), SearchRange.ANY), canLoadMore = false)
        Memory(false, MemoryFakes.state, null, query = q, found = found, ai = HomeAi(on = true, ask = MemoryFakes.answer))
    }

    // ---- Note -------------------------------------------------------------------------------------------------------------------

    /** A screenshot: its picture, Atom's title and line, the actions, the text read from it, and what it is linked to. */
    @Test fun note() = shoot("note") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.screenshotNote) else Note(MemoryFakes.screenshotNote) }

    /** A pinned voice note Atom has not written of yet: its plain first line as the title, no summary, its whole text, and "Unpin". */
    @Test fun notePlain() = shoot("note-plain", devices = phone) { Note(MemoryFakes.plainNote) }

    /** A sensitive note: its own page shows its text, as its capture page does (D411); it says so, and has no "Ask Atom about this". */
    @Test fun noteSensitive() = shoot("note-sensitive") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.sensitiveNote) else Note(MemoryFakes.sensitiveNote) }

    private object NoMemory : MemoryActions {
        override val askActions: HomeActions = object : HomeActions {
            override fun query(q: String) = Unit
            override fun tab(t: HomeTab) = Unit
            override fun filter(f: FeedFilter) = Unit
            override fun openItem(id: String) = Unit
            override fun cardAction(card: Card, action: CardAction) = Unit
            override fun promiseDone(p: PromiseEntry) = Unit
            override fun loadMore() = Unit
            override fun searchMore() = Unit
            override fun retry() = Unit
            override fun openBackup() = Unit
            override fun dismissBackupCard() = Unit
            override fun settings() = Unit
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> = ScreensTest.Device.entries.flatMap { d -> listOf(false, true).map { arrayOf<Any>(d, it) } }
    }
}

/** The notes of the Memory screenshots: [Fakes]' captures, one pinned, and a sensitive one with a one-time code. */
object MemoryFakes {
    private const val HOUR = 3_600_000L

    /** A bank's one-time code, marked sensitive: Atom never had it, so its title is the plain one, which hides the code (D411). */
    val otp: Item = Item(
        id = "i-otp", kind = ItemKind.MESSAGE, source = CaptureSource.NOTIFICATION, createdAt = Fakes.today + 8 * HOUR + 2 * 60_000,
        updatedAt = Fakes.today + 8 * HOUR, title = "", text = "482913 is your OTP for a payment of Rs 4,999 at Croma. Do not share it with anyone. - HDFC Bank",
        dueAt = null, sensitivity = Sensitivity.SENSITIVE, direction = Direction.INCOMING, sender = "HDFC Bank", app = "com.google.android.apps.messaging",
        thread = null, state = "active",
    ).let { it.copy(autoTitle = PlainTitle.of(it)) }

    private val pinnedFlight = Fakes.flight.copy(pinned = true)

    val state = MemoryState(
        loaded = true, pinned = listOf(pinnedFlight),
        newest = (listOf(otp) + Fakes.feed.filter { it.id != Fakes.flight.id }).sortedByDescending { it.createdAt }, end = false,
    )

    private fun link(id: String, item: Item, entity: String, name: String, type: EntityType) = LinkView(
        Link(id, "item", item.id, "mentions", "entity", entity, 0.9f, item.id, null, "extractor:rules", UserState.AUTO), name, entity, type,
    )

    private val shot = Fakes.screenshot.copy(
        recognized = listOf(
            RecognizedText(
                "r-shot", Fakes.screenshot.id, "a-shot", "ocr",
                "Riya Sharma\nAre we still on for Friday dinner? I can book Toit in Indiranagar for 8.\nWednesday 9:41 pm",
                0.93f, "latin", Fakes.screenshot.createdAt,
            ),
        ),
    )

    val screenshotNote = ItemDetail(
        shot, emptyList(),
        listOf(link("l1", shot, "e-riya", "Riya Sharma", EntityType.PERSON), link("l2", shot, "e-toit", "Toit", EntityType.ORG), link("l3", shot, "e-indira", "Indiranagar", EntityType.PLACE)),
        emptyList(), atomPackage = "app.atom",
    )

    /** A voice note Atom has not written of yet (D418): its plain first line, cut at a word, is its title; pinned. */
    val plainNote = ItemDetail(Fakes.voice.copy(atom = null, pinned = true), emptyList(), emptyList(), emptyList(), atomPackage = "app.atom")

    /** As the model reads it: no Atom to offer for a sensitive note (D116). */
    val sensitiveNote = ItemDetail(otp, emptyList(), listOf(link("l4", otp, "e-hdfc", "HDFC Bank", EntityType.ORG)), emptyList(), atomPackage = null)

    val answer = AiRun.Done(
        AiOrigin.Ask("when is dinner with Riya"), AiTask.ANSWER,
        AiAnswer("Friday at 8. Riya asked on Wednesday whether you are still on, and offered to book Toit in Indiranagar.", "Gemma 3n", AiWhere.ON_DEVICE, listOf(Fakes.screenshot.id)),
        sources = listOf(Fakes.screenshot), provider = "atom",
    )
}
