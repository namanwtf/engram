package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.ui.capture.CapturePillContent
import io.github.namanwtf.engram.ui.capture.PillScrim
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.home.HomeActions
import io.github.namanwtf.engram.ui.home.HomeContent
import io.github.namanwtf.engram.ui.item.ItemDetailContent
import io.github.namanwtf.engram.ui.state.AuthProblem
import io.github.namanwtf.engram.ui.lock.LockContent
import io.github.namanwtf.engram.ui.onboarding.FirstRunContent
import io.github.namanwtf.engram.ui.settings.BackupActions
import io.github.namanwtf.engram.ui.settings.BackupContent
import io.github.namanwtf.engram.ui.privacy.ExportContent
import io.github.namanwtf.engram.ui.state.ExportStage
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.shell.DetailPlaceholder
import io.github.namanwtf.engram.ui.shell.Dest
import io.github.namanwtf.engram.ui.shell.SinglePaneLayout
import io.github.namanwtf.engram.ui.shell.TwoPaneLayout
import io.github.namanwtf.engram.ui.state.BackupView
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.OldShotsHint
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.theme.EngramTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The screenshots in docs/screens, drawn on the JVM (Robolectric's native graphics, Roborazzi). Each screen in light and dark, on a
 * phone and on an unfolded phone. Run with `./gradlew :app:testDebugUnitTest -Pscreenshots --tests '*ScreensTest*'` (see
 * docs/screens/README.md). The data is made up ([Fakes]); the screens are the real ones, through their stateless parts.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class ScreensTest(private val device: Device, private val dark: Boolean) {
    enum class Device(val size: String) {
        PHONE("w411dp-h891dp"),
        UNFOLDED("w841dp-h701dp"),
    }

    init {
        // before the rule starts its activity
        RuntimeEnvironment.setQualifiers(device.size + (if (dark) "-night" else "-notnight") + "-hdpi")
        // a fixed clock and time zone: "Today" and every date in the pictures are the same on every run
        Format.clock = Fakes.clock
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Fakes.zone))
    }

    @get:Rule val rule = createComposeRule()

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")

    /** [fontScale]: the phone's font size, 1 the default (2 is the largest Android offers, 200 %). */
    private fun shoot(
        name: String, devices: List<Device> = Device.entries, fontScale: Float = 1f, before: () -> Unit = {}, content: @Composable (twoPane: Boolean) -> Unit,
    ) {
        if (device !in devices) return
        run {
            rule.setContent {
                val density = LocalDensity.current
                EngramTheme(dark = dark) {
                    CompositionLocalProvider(LocalPictureLoader provides Fakes.pictures, LocalDensity provides Density(density.density, density.fontScale * fontScale)) {
                        PhoneFrame { content(device == Device.UNFOLDED) }
                    }
                }
            }
            rule.waitForIdle()
            before()
            rule.waitForIdle()
            val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
            rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
        }
    }

    private val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.6))

    private val noHome = object : HomeActions {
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

    private val full = HomeState(
        loaded = true, cards = Fakes.cards, dates = listOf(Fakes.dinnerDate) + Fakes.dates, promises = Fakes.promises, loops = Fakes.loops, feed = Fakes.feed,
        feedEnd = true, tiles = Fakes.tiles, ranked = Fakes.ranked, latest = Fakes.latest,
        sources = mapOf(Fakes.flight.id to Fakes.flightShot), oldShots = OldShotsHint(23, Fakes.oldShotThumbs),
    )

    @Composable
    private fun Home(
        state: HomeState, tab: HomeTab, backupCard: Boolean, twoPane: Boolean, open: ItemDetail? = null, filter: FeedFilter = FeedFilter.ALL,
    ) {
        val list = @Composable {
            HomeContent(state, tab, filter, "", SearchState(), backupCard, open?.item?.id, noHome)
        }
        // "Add" is in Home's own floating bar (D202)
        if (twoPane) TwoPaneLayout(list, detail = { if (open == null) DetailPlaceholder(Dest.HOME) else Item(open) }, fab = null)
        else SinglePaneLayout(list, fab = null)
    }

    @Composable
    private fun Item(d: ItemDetail, whyOpen: Boolean = false) {
        ItemDetailContent(d.item.id, ItemLoad.Ready(d), FakeItemActions(), onBack = {}, onSearch = {}, onGone = {}, whyOpenInitially = whyOpen)
    }

    private val flightDetail = ItemDetail(Fakes.flight, Fakes.flightFacts, emptyList(), emptyList())
    private val flightShotDetail = ItemDetail(Fakes.flightShot, Fakes.flightFacts, emptyList(), emptyList())
    private val todosDetail = ItemDetail(Fakes.promise, Fakes.promiseFacts, emptyList(), Fakes.promiseTodos)
    private val pictureDetail = ItemDetail(Fakes.screenshot, emptyList(), emptyList(), emptyList())
    private val voiceDetail = ItemDetail(
        Fakes.voice, emptyList(), emptyList(), emptyList(),
        transcript = TranscriptInfo(Fakes.voice.id, "a-voice", "whisper-base", "en", 0.86f, Fakes.today, Fakes.today, UserState.AUTO),
        transcribeJob = "done",
    )

    @Test fun firstRun() = shoot("first-run") {
        FirstRunContent(busy = false, failed = false, noScreenLock = false, onStart = {}, onRestore = {})
    }

    // the suggestion is the old screenshots (D273): the backup words are taken care of here
    @Test fun homeForYou() = shoot("home") { two -> Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = two, open = if (two) flightShotDetail else null) }

    // For you further down: the end of TASKS and the newest captures in two columns, with "See all" (D271)
    @Test fun homeCaptures() = shoot("home-captures", devices = listOf(Device.PHONE), before = {
        // to the end of the list, where "See all" is
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(RuntimeEnvironment.getApplication().getString(R.string.home_see_all)))
            .performTouchInput { swipeUp() }
    }) { Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = false) }

    // TASKS in full: the cards and promises, then a missed call not returned and a question asked, which no card stands for (D340)
    @Test fun homeTasks() = shoot("home-tasks", devices = listOf(Device.PHONE), before = {
        // TASKS' last row clear of the floating bar
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Call back Mom"))
            .performTouchInput { swipeUp(startY = bottom * 0.7f, endY = bottom * 0.35f) }
    }) { Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = false) }

    // the Captures tab (D330): the kind tiles over the grid by day. Unfolded with nothing opened yet: the second pane says so
    // (item-picture-unfolded shows it with a picture open)
    @Test fun capturesTab() = shoot("captures-tab") { two -> Home(full, HomeTab.CAPTURES, backupCard = false, twoPane = two) }

    // the Screenshots tile tapped: only screenshots under it, and the tile ringed as the one that is on
    @Test fun capturesTabScreenshots() = shoot("captures-tab-screenshots", devices = listOf(Device.PHONE)) {
        val shots = full.copy(feed = Fakes.latest.filter { it.kind == ItemKind.SCREENSHOT })
        Home(shots, HomeTab.CAPTURES, backupCard = false, twoPane = false, filter = FeedFilter.SCREENSHOTS)
    }

    // a memory with no pictures yet: every tile shows its kind's glyph; the Voice tile is on
    @Test fun capturesTabVoice() = shoot("captures-tab-voice", devices = listOf(Device.PHONE)) {
        val words = full.copy(feed = listOf(Fakes.voice), tiles = Fakes.tiles.filter { it.thumbId == null })
        Home(words, HomeTab.CAPTURES, backupCard = false, twoPane = false, filter = FeedFilter.VOICE)
    }

    // the largest font size (200 %): the bar's switch gets a row of its own and the buttons of a card stack, so no word is cut
    // at 200 % the suggestion is the backup words, so a suggestion card's stacked buttons are seen too
    @Test fun homeLargeFont() = shoot("home-font-200", devices = listOf(Device.PHONE), fontScale = 2f) { Home(full, HomeTab.FOR_YOU, backupCard = true, twoPane = false) }

    @Test fun capturesTabLargeFont() = shoot("captures-tab-font-200", devices = listOf(Device.PHONE), fontScale = 2f) {
        Home(full, HomeTab.CAPTURES, backupCard = false, twoPane = false)
    }

    @Test fun homeEmpty() = shoot("home-empty") { two -> Home(HomeState(loaded = true, empty = true), HomeTab.FOR_YOU, backupCard = false, twoPane = two) }

    // the capture pill (D290) over a dimmed Home: a note with the small "Picture" pill above it; a picture with its words; recording
    // while "+" is held (D291)
    @Test fun capturePill() = shoot("capture-pill") { two ->
        Box(Modifier.fillMaxSize()) {
            Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = two)
            PillScrim(onDismiss = {}) {
                CapturePillContent(
                    text = "Call the plumber about the kitchen tap", onText = {}, rec = null, held = false, canSave = true, onSave = {},
                    onMicTap = {}, onMicHoldStart = {}, onMicHoldEnd = {}, onDiscard = {}, onPicture = {}, focus = false,
                )
            }
        }
    }

    @Test fun capturePillPicture() = shoot("capture-pill-picture", devices = listOf(Device.PHONE)) {
        Box(Modifier.fillMaxSize()) {
            Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = false)
            PillScrim(onDismiss = {}) {
                CapturePillContent(
                    text = "Receipt for the new chair, keep for the warranty", onText = {}, rec = null, held = false, canSave = true, onSave = {},
                    onMicTap = {}, onMicHoldStart = {}, onMicHoldEnd = {}, onDiscard = {}, thumb = Fakes.picture(1), onThumb = {}, onPicture = {},
                    focus = false, micEnabled = false,
                )
            }
        }
    }

    @Test fun capturePillRecording() = shoot("capture-pill-recording", devices = listOf(Device.PHONE)) {
        Box(Modifier.fillMaxSize()) {
            Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = false)
            PillScrim(onDismiss = {}) {
                CapturePillContent(
                    text = "", onText = {}, rec = RecorderState.Recording(elapsedMs = 83_000, level = 0.4f), held = true, canSave = false, onSave = {},
                    onMicTap = {}, onMicHoldStart = {}, onMicHoldEnd = {}, onDiscard = {}, focus = false,
                )
            }
        }
    }

    // from "Add a note" on the notification after a screenshot (D320): the screenshot it is for on the left, not a picture to change
    @Test fun capturePillScreenshot() = shoot("capture-pill-screenshot", devices = listOf(Device.PHONE)) {
        Box(Modifier.fillMaxSize()) {
            Home(full, HomeTab.FOR_YOU, backupCard = false, twoPane = false)
            PillScrim(onDismiss = {}) {
                CapturePillContent(
                    text = "Ask Asha if this fare can be refunded", onText = {}, rec = null, held = false, canSave = true, onSave = {},
                    onMicTap = {}, onMicHoldStart = {}, onMicHoldEnd = {}, onDiscard = {}, thumb = Fakes.picture(0, 180, 360),
                    thumbLabel = "The screenshot this note is for", focus = false,
                )
            }
        }
    }

    @Test fun itemPicture() = shoot("item-picture") { two ->
        if (two) Home(full, HomeTab.CAPTURES, backupCard = false, twoPane = true, open = pictureDetail) else Item(pictureDetail)
    }

    @Test fun itemVoice() = shoot("item-voice") { two ->
        if (two) Home(full, HomeTab.CAPTURES, backupCard = false, twoPane = true, open = voiceDetail) else Item(voiceDetail)
    }

    @Test fun itemBooking() = shoot("item-booking", devices = listOf(Device.PHONE)) { Item(flightDetail) }

    // Atom's digest (D395): its title and summary in place of the rules', with "✦ Summary by Atom · on this phone" under it, and one
    // of Atom's to-dos
    @Test fun itemAtomSummary() = shoot("item-atom-summary", devices = listOf(Device.PHONE)) {
        val atom = Fakes.flight.copy(
            atom = AtomDigest("Flight to Delhi on Monday", "IndiGo 6E 2134 leaves Bengaluru at 9:40 on Mon 14 Dec for Delhi. Booking code ABX12K.", "Gemma 3n"),
        )
        val todo = Commitment(
            "c-atom", atom.id, "mine", null, "Pack the laptop charger", null, "open", 0.7f, UserState.AUTO, origin = CommitmentOrigin.ATOM,
        )
        Item(ItemDetail(atom, Fakes.flightFacts, emptyList(), listOf(todo)))
    }

    // TO-DOS (D281): the found promise with its date, one written by hand, one ticked off, and "+ Add a to-do"
    @Test fun itemTodos() = shoot("item-todos", devices = listOf(Device.PHONE)) { Item(todosDetail) }

    // "Why Engram noticed this" open at its end (D341): "Mentions Riya" searches for her; its "more" button holds what her page offered
    @Test fun itemWhyPerson() = shoot("item-why-person", devices = listOf(Device.PHONE), before = {
        rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.links_mentions, "Riya")).performScrollTo()
    }) {
        val riya = LinkView(
            Link("l-riya", "item", Fakes.promise.id, "mentions", "entity", "e-riya", 0.9f, Fakes.promise.id, "x4", "extractor:rules", UserState.AUTO),
            "Riya", "e-riya", EntityType.PERSON,
        )
        Item(todosDetail.copy(links = listOf(riya)), whyOpen = true)
    }

    @Test fun settings() = shoot("settings") { two ->
        if (two) TwoPaneLayout(list = { SettingsList(SettingsPage.BACKUP, {}, {}) }, detail = { Backup(BackupView.Hidden) }, fab = null)
        else SettingsList(null, {}, {})
    }

    @Test fun backupWords() = shoot("backup-words") { two ->
        val shown = BackupView.Shown(WORDS)
        if (two) TwoPaneLayout(list = { SettingsList(SettingsPage.BACKUP, {}, {}) }, detail = { Backup(shown) }, fab = null)
        else Backup(shown)
    }

    /** A memory set up with 0.1.0: Engram did not keep its words; type them to keep them, or make new ones. */
    @Test fun backupFrom010() = shoot("backup-from-0.1.0", devices = listOf(Device.PHONE)) { Backup(BackupView.None) }

    @Test fun lock() = shoot("lock") {
        LockContent(noScreenLock = false, asking = false, busy = false, waiting = 2, failed = false, authProblem = AuthProblem.NONE,
            onUnlock = {}, onContinueWithoutLock = {}, onUseWords = {})
    }

    @Composable
    private fun Backup(view: BackupView) {
        BackupContent(view, noScreenLock = false, onBack = {}, actions = object : BackupActions {}) {
            ExportContent(ExportStage.Idle, loaded = true, empty = false, restoreAsking = false, onExport = {}, onCancel = {}, onDismiss = {}, onRestore = {})
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> = Device.entries.flatMap { d -> listOf(false, true).map { arrayOf<Any>(d, it) } }

        // made-up words in the shape of real ones (17 proquints); not a real memory's
        val WORDS = listOf(
            "lusab", "babad", "gutih", "tonoj", "zufam", "jikod", "fosun", "dapiv", "hulom",
            "rovak", "siruz", "mobit", "nadig", "kujof", "pivas", "zatul", "bomig",
        )
    }
}
