package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.PlainTitle
import io.github.namanwtf.engram.core.model.RecognizedText
import io.github.namanwtf.engram.core.model.TypeBy
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.extract.DateAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.core.graph.GraphLayout
import io.github.namanwtf.engram.core.store.NoteEdge
import io.github.namanwtf.engram.ui.memory.AskActions
import io.github.namanwtf.engram.ui.memory.GraphContent
import io.github.namanwtf.engram.ui.memory.MemoryActions
import io.github.namanwtf.engram.ui.memory.MemoryAi
import io.github.namanwtf.engram.ui.memory.MemoryTop
import io.github.namanwtf.engram.ui.memory.MemoryContent
import io.github.namanwtf.engram.ui.memory.NoteContent
import io.github.namanwtf.engram.ui.shell.SinglePaneLayout
import io.github.namanwtf.engram.ui.shell.TwoPaneLayout
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.GraphNode
import io.github.namanwtf.engram.ui.state.GraphView
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.state.RelatedView
import io.github.namanwtf.engram.ui.state.MemoryState
import io.github.namanwtf.engram.ui.state.SearchKey
import io.github.namanwtf.engram.ui.state.SearchPhase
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
import java.time.LocalDate

/**
 * The Memory and Note screens (D419, plan section 5, screens 1 and 2); Memory is the start screen since D420, with the one suggestion at
 * its top. Drawn on the JVM as [ScreensTest] is, light and dark, phone and unfolded, with made-up data ([Fakes], [MemoryFakes]).
 * Unfolded, the list is on the left and the note on the right.
 */
@OptIn(ExperimentalRoborazziApi::class)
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

    private fun shoot(
        name: String, devices: List<ScreensTest.Device> = ScreensTest.Device.entries, fontScale: Float = 1f, tap: String? = null,
        scrollTo: String? = null, content: @Composable (twoPane: Boolean) -> Unit,
    ) {
        if (device !in devices) return
        rule.setContent {
            val density = LocalDensity.current
            EngramTheme(dark = dark) {
                CompositionLocalProvider(LocalPictureLoader provides Fakes.pictures, LocalDensity provides Density(density.density, density.fontScale * fontScale)) {
                    PhoneFrame { content(device == ScreensTest.Device.UNFOLDED) }
                }
            }
        }
        rule.waitForIdle()
        // [scrollTo]: the page is scrolled until the words are on screen, as a person would to read what is lower down
        if (scrollTo != null) {
            rule.onNode(androidx.compose.ui.test.hasText(scrollTo)).performScrollTo()
            rule.waitForIdle()
        }
        // [tap]: what a tap with this label does is opened first, as a person would (a dialog is a window of its own, so the whole
        // screen is taken then, dimmed page and all)
        if (tap != null) {
            rule.onNode(SemanticsMatcher("taps to $tap") { it.config.getOrNull(SemanticsActions.OnClick)?.label == tap }).performClick()
            rule.waitForIdle()
        }
        val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
        if (tap != null) captureScreenRoboImage(file.path, roborazziOptions = options)
        else rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
    }

    /** The Memory list on one pane, or beside [note] on two (nothing open: the plain line of the empty pane). */
    @Composable
    private fun Memory(
        two: Boolean, state: MemoryState, note: ItemDetail?, query: String = "", found: SearchState = SearchState(), ai: MemoryAi = MemoryAi(on = true),
        top: MemoryTop = MemoryTop(),
    ) {
        val list = @Composable { MemoryContent(state, query, found, if (two) note?.item?.id else null, NoMemory, ai, top) }
        if (!two) return SinglePaneLayout(list, bottomBar = null)
        TwoPaneLayout(list, detail = { if (note != null) Note(note, back = false) else io.github.namanwtf.engram.ui.shell.DetailPlaceholder(io.github.namanwtf.engram.ui.shell.Dest.MEMORY) }, bottomBar = null)
    }

    @Composable
    private fun Note(d: ItemDetail, back: Boolean = true) {
        NoteContent(d.item.id, ItemLoad.Ready(d), FakeItemActions(), onBack = if (back) ({}) else null, onSearch = {}, onGone = {}, onDetails = {})
    }

    // a small believable web, laid out by the real engine so the picture matches what ships (#28)
    private val webView: GraphView by lazy {
        val titles = linkedMapOf(
            "a" to "Flat 4B lease", "b" to "Landlord — Mr Rao", "c" to "Deposit receipt",
            "d" to "Move-in: 1 March", "e" to "Kitchen repairs", "f" to "Wifi setup",
        )
        val edges = listOf("a" to "b", "a" to "c", "a" to "d", "d" to "e", "b" to "e", "e" to "f")
        val pos = GraphLayout.layout(titles.keys.toList(), edges).nodes.associateBy { it.id }
        GraphView(
            titles.map { (id, t) -> GraphNode(id, t, pos.getValue(id).x, pos.getValue(id).y) },
            edges.map { NoteEdge(it.first, it.second) },
        )
    }

    @Composable
    private fun Graph(view: GraphView) = GraphContent(view, onBack = {}, onOpenNote = {})

    // ---- Memory -----------------------------------------------------------------------------------------------------------------

    /** Pinned notes first, then the newest; a sensitive note's row shows no code (D411). Unfolded: the opened note beside the list. */
    @Test fun memory() = shoot("memory") { two -> Memory(two, MemoryFakes.state, MemoryFakes.screenshotNote) }

    /** A new memory: one line of what to do, and Add. "Ask Atom" is not shown while Atom's AI is off. */
    @Test fun memoryEmpty() = shoot("memory-empty") { two -> Memory(two, MemoryState(loaded = true), null, ai = MemoryAi(on = false)) }

    // the note web (#28): a handful of linked notes, and the teaching empty state when nothing is linked yet
    @Test fun graph() = shoot("graph", devices = phone) { Graph(webView) }

    @Test fun graphEmpty() = shoot("graph-empty", devices = phone) { Graph(GraphView(emptyList(), emptyList())) }

    /** Typing searches; "Ask Atom" under the field asks Atom the words typed, and its answer stands above the results. */
    @Test fun memorySearch() = shoot("memory-search", devices = phone) {
        val q = "when is dinner with Riya"
        val found = MemoryFakes.found.copy(key = SearchKey(q, emptySet(), SearchRange.ANY), canLoadMore = false)
        Memory(false, MemoryFakes.state, null, query = q, found = found, ai = MemoryAi(on = true, ask = MemoryFakes.answer))
    }

    // ---- the suggestion at the top (D420) ---------------------------------------------------------------------------------------

    /** A source that looks stopped (D122, D417): the one tap that may fix it, first of the three. */
    @Test fun memoryProblem() = shoot("memory-problem", devices = phone) {
        Memory(false, MemoryFakes.state, null, top = MemoryTop(problem = HealthProblem.AccessLost("notification", "notification"), backupCard = true))
    }

    /** "Save your backup words" (D100), as it was on Home. */
    @Test fun memoryBackup() = shoot("memory-backup", devices = phone) { Memory(false, MemoryFakes.state, null, top = MemoryTop(backupCard = true)) }

    /** A new memory with its backup words not yet saved: the card above the line of what to do. */
    @Test fun memoryEmptyBackup() = shoot("memory-empty-backup", devices = phone) {
        Memory(false, MemoryState(loaded = true), null, ai = MemoryAi(on = false), top = MemoryTop(backupCard = true))
    }

    /** A place the phone stays at most days, to name (D415): Home, Work or a name. Unfolded, beside the opened note. */
    @Test fun memoryNamePlace() = shoot("memory-name-place") { two -> Memory(two, MemoryFakes.state, MemoryFakes.screenshotNote, top = MemoryTop(naming = MemoryFakes.place)) }

    /** The largest font size (200 %): the card's buttons stack, so no word is cut. */
    @Test fun memoryLargeFont() = shoot("memory-font-200", devices = phone, fontScale = 2f) { Memory(false, MemoryFakes.state, null, top = MemoryTop(backupCard = true)) }

    // ---- Note -------------------------------------------------------------------------------------------------------------------

    /** A screenshot: its picture, Atom's title and line, the actions (All details opens its capture page, D420), its facts (D428: the app and the time first, then who, when and where), the text read from it, and what it is linked to. */
    @Test fun note() = shoot("note") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.screenshotNote) else Note(MemoryFakes.screenshotNote) }

    /** A pinned voice note Atom has not written of yet: its plain first line as the title, no summary, no facts table, its whole transcript, and "Unpin". */
    @Test fun notePlain() = shoot("note-plain", devices = phone) { Note(MemoryFakes.plainNote) }

    /** A sensitive note: its own page shows its text, as its capture page does (D411); it says so, and has no "Ask Atom about this". */
    @Test fun noteSensitive() = shoot("note-sensitive") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.sensitiveNote) else Note(MemoryFakes.sensitiveNote) }

    /**
     * Its type, a pill first under the title (D425), opens the choice of every type a person may give, the one it has checked: here a
     * typed note the person called Learned.
     */
    @Test fun noteType() = shoot("note-type", tap = RuntimeEnvironment.getApplication().getString(R.string.note_type_change)) { two ->
        if (two) Memory(true, MemoryFakes.state, MemoryFakes.learnedNote) else Note(MemoryFakes.learnedNote)
    }

    /**
     * A message with the person's own summary and Atom's digest (D428): their summary wins; the facts, who first, still show what was
     * found in it, and its open to-do.
     */
    @Test fun noteMessage() = shoot("note-message", devices = phone) { Note(MemoryFakes.messageNote) }

    /**
     * Where it appears (D430), scrolled to: Toit and Indiranagar with how many notes each is in (a tap searches for it), then the
     * newest notes that share one of them, with what they share (a tap opens one).
     */
    @Test fun noteAppears() = shoot("note-appears", devices = phone, scrollTo = "Lease for flat 4B") {
        Note(MemoryFakes.appearsNote)
    }

    /** Where it came from (D426): a web page shared from the browser, opened there by "Open where it came from". */
    @Test fun noteOriginWeb() = shoot("note-origin-web") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.webNote) else Note(MemoryFakes.webNote) }

    /** A call (D431): its own table, who first; then that it stays on this phone. */
    @Test fun noteCall() = shoot("note-call", devices = phone) { Note(MemoryFakes.callNote) }

    /** A missed call (D431): marked in the colour of a warning; no length. */
    @Test fun noteCallMissed() = shoot("note-call-missed", devices = phone) { Note(MemoryFakes.missedCallNote) }

    /** A stay (D431): the place, when, how long, how many stays at it, how sure the phone was. Unfolded, beside the list. */
    @Test fun noteStay() = shoot("note-stay") { two -> if (two) Memory(true, MemoryFakes.state, MemoryFakes.stayNote) else Note(MemoryFakes.stayNote) }

    /** A phone screenshot (D431): its picture cut at the top, so its title and facts are in sight; a tap shows all of it. */
    @Test fun notePicture() = shoot("note-picture", devices = phone) { Note(MemoryFakes.bookingNote) }

    /** Scrolled down: what was read in it, and the web addresses in that, each to open. */
    @Test fun notePictureLinks() = shoot("note-picture-links", devices = phone, scrollTo = "maps.app.goo.gl") { Note(MemoryFakes.bookingNote) }

    /** A shared document deleted from the phone since: "No longer on this phone", and the note still holds what was in it. */
    @Test fun noteOriginGone() = shoot("note-origin-gone", devices = phone) { Note(MemoryFakes.goneNote) }

    private object NoMemory : MemoryActions {
        override val askActions: AskActions = object : AskActions {}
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
        thread = null, state = "active", type = NoteType.MESSAGE,
    ).let { it.copy(autoTitle = PlainTitle.of(it)) }

    private val pinnedFlight = Fakes.flight.copy(pinned = true)

    val state = MemoryState(
        loaded = true, pinned = listOf(pinnedFlight),
        newest = (listOf(otp) + Fakes.feed.filter { it.id != Fakes.flight.id }).sortedByDescending { it.createdAt }, end = false,
    )

    private fun link(id: String, item: Item, entity: String, name: String, type: EntityType) = LinkView(
        Link(id, "item", item.id, "mentions", "entity", entity, 0.9f, item.id, null, "extractor:rules", UserState.AUTO), name, entity, type,
    )

    /** What the rules found in [item] (D428 shows it as the note's facts). */
    private fun found(id: String, item: Item, kind: String, value: String, at: Long? = null, attrs: Map<String, String> = emptyMap()) =
        StoredExtraction(id, item.id, kind, value, 0, value.length, 0.9f, "rules", at, attrs, UserState.AUTO)

    private val shot = Fakes.screenshot.copy(
        type = NoteType.SCREENSHOT,
        recognized = listOf(
            RecognizedText(
                "r-shot", Fakes.screenshot.id, "a-shot", "ocr",
                "Riya Sharma\nAre we still on for Friday dinner? I can book Toit in Indiranagar for 8.\nWednesday 9:41 pm",
                0.93f, "latin", Fakes.screenshot.createdAt,
            ),
        ),
    )

    val screenshotNote = ItemDetail(
        shot,
        listOf(
            found("x1", shot, "date", "Friday", Fakes.today + 20 * HOUR),
            found("x2", shot, "person", "Riya Sharma"),
            found("x3", shot, "place", "Indiranagar"),
        ),
        listOf(link("l1", shot, "e-riya", "Riya Sharma", EntityType.PERSON), link("l2", shot, "e-toit", "Toit", EntityType.ORG), link("l3", shot, "e-indira", "Indiranagar", EntityType.PLACE)),
        emptyList(), atomPackage = "app.atom",
        // its file name said the app (D426); the chat shows no web address, so its way back is the app and the time only
        origin = Origin(shot.id, OriginKind.APP, app = "WhatsApp", at = shot.createdAt), originState = OriginState.NONE, originApp = "WhatsApp",
        entityCounts = mapOf("e-riya" to 9, "e-toit" to 4, "e-indira" to 7),
    )

    private val toitPage = hit(
        "i-web", ItemKind.WEB, CaptureSource.SHARE, Fakes.today + 9 * HOUR + 40 * 60_000,
        "Toit, Indiranagar: table bookings, menu and opening hours https://www.zomato.com/bangalore/toit-indiranagar-bangalore",
        "Toit, Indiranagar", "table bookings, menu and opening hours",
    ).copy(type = NoteType.LINK)

    /** A web page shared from the browser (D426): "Open where it came from" opens it there; Engram has no internet, so it says it cannot check the page is still there. */
    val webNote = ItemDetail(
        toitPage, listOf(found("x4", toitPage, "place", "Indiranagar")), listOf(link("l5", toitPage, "e-toit", "Toit", EntityType.ORG)), emptyList(), atomPackage = "app.atom",
        origin = Origin(toitPage.id, OriginKind.WEB, url = "https://www.zomato.com/bangalore/toit-indiranagar-bangalore", app = "com.android.chrome", at = toitPage.createdAt),
        originState = OriginState.WEB, originApp = "Chrome",
    )

    private val lease = hit(
        "i-lease", ItemKind.NOTE, CaptureSource.SHARE, Fakes.today - 3 * 24 * HOUR + 16 * HOUR,
        "Lease agreement, flat 4B, Indiranagar. Rent Rs 32,000 a month from 1 January 2027. Deposit Rs 1,50,000. Notice period two months.",
        "Lease for flat 4B", "Rs 32,000 a month from 1 January",
    ).copy(type = NoteType.DOCUMENT)

    /** A shared document that was later deleted from the phone (D426): said plainly, nothing to open; the note keeps what was in it. */
    val goneNote = ItemDetail(
        lease,
        listOf(
            found("x5", lease, "amount", "INR 32000"),
            found("x6", lease, "amount", "INR 150000"),
            found("x7", lease, "date", "1 January 2027", java.time.LocalDate.of(2027, 1, 1).atStartOfDay(Fakes.zone).toInstant().toEpochMilli(), mapOf(DateAttrs.PRECISION to "day")),
            found("x8", lease, "place", "Indiranagar"),
        ),
        emptyList(), emptyList(), atomPackage = "app.atom",
        origin = Origin(lease.id, OriginKind.FILE, location = "content://com.android.providers.downloads.documents/document/1042", label = "Lease 4B.pdf", app = "com.google.android.apps.docs", at = lease.createdAt),
        originState = OriginState.GONE, originApp = "Drive",
    )

    // as the model reads them: no Atom for a call or a stay (D142), and the type that made them
    private fun local(id: String, kind: ItemKind, source: CaptureSource, at: Long, call: CallDetails? = null, stay: StayDetails? = null) = Item(
        id = id, kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = "", dueAt = null,
        sensitivity = Sensitivity.PERSONAL, direction = Direction.SELF, sender = null, app = null, thread = null, state = "active",
        call = call, stay = stay, type = if (call != null) NoteType.CALL else NoteType.PLACE,
    )

    /** A call with Riya (D431): who, which way, when and how long, as its own table; that it stays on this phone, and nothing else. */
    val callNote = ItemDetail(
        local("i-call", ItemKind.CALL, CaptureSource.CALL_LOG, Fakes.today + 10 * HOUR + 5 * 60_000,
            call = CallDetails("+91 98450 12345", "Riya Sharma", CallType.OUTGOING, Fakes.today + 10 * HOUR + 5 * 60_000, 6 * 60 + 12L)),
        emptyList(), emptyList(), emptyList(), atomPackage = null,
    )

    /** A missed call from a number not in contacts (D431): marked, in the colour of a warning, and no length. */
    val missedCallNote = ItemDetail(
        local("i-missed", ItemKind.CALL, CaptureSource.CALL_LOG, Fakes.today + 8 * HOUR + 47 * 60_000,
            call = CallDetails("+91 80 4719 2200", null, CallType.MISSED, Fakes.today + 8 * HOUR + 47 * 60_000, 0L)),
        emptyList(), emptyList(), emptyList(), atomPackage = null,
    )

    /** A stay at a named place (D431): the place, when, how long, how many stays there, and how sure the phone was. */
    val stayNote = ItemDetail(
        local("i-stay", ItemKind.STAY, CaptureSource.PLACES, Fakes.today - 1 * 24 * HOUR + 20 * HOUR,
            stay = StayDetails(12.9784, 77.6408, 35.0, Fakes.today - 1 * 24 * HOUR + 20 * HOUR, Fakes.today - 1 * 24 * HOUR + 22 * HOUR + 25 * 60_000,
                placeId = "p-toit", placeName = "Toit", placeLabel = "other")),
        emptyList(), emptyList(), emptyList(), atomPackage = null, visits = 6,
    )

    private val booking = Fakes.screenshot.copy(
        id = "i-booking", type = NoteType.SCREENSHOT, createdAt = Fakes.today + 9 * HOUR + 31 * 60_000,
        attachments = listOf(Attachment("a-tall", "i-booking", "image", "image/png", 240_000, Fakes.today)),
        atom = AtomDigest("Table at Toit, Friday 8 pm", "Booking TX81Q for four", Fakes.ATOM_MODEL),
        recognized = listOf(
            RecognizedText(
                "r-booking", "i-booking", "a-tall", "ocr",
                "Booking confirmed\nToit, Indiranagar. Friday 18 December, 8:00 pm. Table for 4.\nBooking ID TX81Q\n" +
                    "Manage your booking: https://www.zomato.com/bookings/TX81Q\nDirections: https://maps.app.goo.gl/Toit42.",
                0.92f, "latin", Fakes.today + 9 * HOUR + 31 * 60_000,
            ),
        ),
    )

    /** A screenshot of a booking (D431): its picture cut at the top, so its title and facts show; then what was read, and the two web addresses in it to open. */
    val bookingNote = ItemDetail(
        booking, listOf(found("x11", booking, "date", "Friday 18 December, 8:00 pm", Fakes.today + 7 * 24 * HOUR + 20 * HOUR), found("x12", booking, "place", "Indiranagar")),
        listOf(link("l7", booking, "e-toit", "Toit", EntityType.ORG)), emptyList(), atomPackage = "app.atom",
        origin = Origin(booking.id, OriginKind.APP, app = "Zomato", at = booking.createdAt), originState = OriginState.NONE, originApp = "Zomato",
    )

    /**
     * A voice note Atom has not written of yet (D418): its plain first line, cut at a word, is its title; pinned. Nothing was found in
     * it, so no facts table (D428): how it came in and when stay pills; its words are said to be the transcript made on this phone.
     */
    val plainNote = ItemDetail(
        Fakes.voice.copy(atom = null, pinned = true, type = NoteType.VOICE), emptyList(), emptyList(), emptyList(), atomPackage = "app.atom",
        transcript = TranscriptInfo(Fakes.voice.id, "a-voice", "whisper-base", "en", 0.9f, Fakes.voice.createdAt, Fakes.voice.createdAt, UserState.AUTO),
    )

    /** A typed note the person gave the type Learned (D425). */
    val learnedNote = ItemDetail(
        hit("i-learned", ItemKind.NOTE, CaptureSource.MANUAL, Fakes.today + 10 * HOUR, "Toit takes table bookings only for groups of six or more, and only on weekdays.",
            "Toit books tables for six or more", "only on weekdays").copy(type = NoteType.LEARNED, typeBy = TypeBy.PERSON),
        emptyList(), emptyList(), emptyList(), atomPackage = "app.atom",
    )

    private val dinnerAsk = hit(
        "i-msg", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, Fakes.today + 11 * HOUR + 2 * 60_000,
        "Are we still on for Friday dinner? I can book Toit for 8 if you say yes by 5.",
        "Riya asks to confirm Friday dinner", "Toit at 8 if you say yes by 5", sender = "Riya Sharma", app = "com.whatsapp",
    ).copy(type = NoteType.MESSAGE, summary = "Said yes. Toit, Friday at 8: I pay this time.")

    /**
     * A message the person wrote their own summary of, which Atom also read (D428): their summary is shown, not Atom's; what was found
     * in it is still the facts (who first, as a message's), with the open to-do it holds.
     */
    val messageNote = ItemDetail(
        dinnerAsk,
        listOf(found("x9", dinnerAsk, "date", "Friday", Fakes.today + 20 * HOUR), found("x10", dinnerAsk, "org", "Toit")),
        emptyList(),
        listOf(Commitment("c1", dinnerAsk.id, "mine", null, "Say yes to Riya by 5", Fakes.today + 17 * HOUR, "open", 0.8f, UserState.AUTO)),
        atomPackage = "app.atom",
        origin = Origin(dinnerAsk.id, OriginKind.APP, app = "com.whatsapp", at = dinnerAsk.createdAt), originState = OriginState.NONE, originApp = "WhatsApp",
    )

    /** As the model reads it: no Atom to offer for a sensitive note (D116). */
    val sensitiveNote = ItemDetail(
        otp, emptyList(), listOf(link("l4", otp, "e-hdfc", "HDFC Bank", EntityType.ORG)), emptyList(), atomPackage = null,
        // the bank is in three notes; a sensitive note is never offered as a related note, and none is offered here (D430)
        entityCounts = mapOf("e-hdfc" to 3),
    )

    /**
     * The shared Toit page with where it appears (D430): Toit and Indiranagar, each with how many notes it is in, and the newest notes
     * that share one of them, with what they share. The bank's sign-in code is linked to none of them; it would not be offered anyway.
     */
    val appearsNote = webNote.copy(
        links = webNote.links + link("l6", toitPage, "e-indira", "Indiranagar", EntityType.PLACE),
        entityCounts = mapOf("e-toit" to 4, "e-indira" to 7),
        related = listOf(
            RelatedView(dinnerAsk, listOf("Toit")),
            RelatedView(shot, listOf("Toit", "Indiranagar")),
            RelatedView(lease, listOf("Indiranagar")),
        ),
    )

    /** A regular place to name (D415, D424): five nights over more than a week, from 1 December. */
    val place = NamingCandidate(
        "stay-1", 28.61, 77.21, listOf(1, 4, 7, 8, 10).map { LocalDate.of(2026, 12, it) }, 41L * 3600_000 + 40 * 60_000, 5,
    )

    /** A search hit as the memory holds it since D418: its plain first line, and Atom's digest. */
    private fun hit(id: String, kind: ItemKind, source: CaptureSource, at: Long, text: String, title: String, summary: String = "", sender: String? = null, app: String? = null) = Item(
        id = id, kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = text, dueAt = null,
        sensitivity = Sensitivity.PERSONAL, direction = if (sender != null) Direction.INCOMING else Direction.SELF, sender = sender, app = app,
        thread = null, state = "active",
    ).let { it.copy(autoTitle = PlainTitle.of(it), autoSummary = "", atom = AtomDigest(title, summary, Fakes.ATOM_MODEL)) }

    private val riyaAsked = hit(
        "d-n1", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, Fakes.today + 11 * HOUR + 2 * 60_000, "Are we still on for Friday dinner?",
        "Riya: Are we still on for Friday dinner?", sender = "Riya", app = "com.whatsapp",
    )
    private val birthday = hit(
        "d-note", ItemKind.NOTE, CaptureSource.MANUAL, Fakes.today + 8 * HOUR, "Riya's birthday next week: get the book she mentioned",
        "Riya's birthday next week", "get the book she mentioned",
    )

    /** What a search for Riya finds, best first. */
    val found = SearchState(
        key = SearchKey("Riya", emptySet(), SearchRange.ANY), phase = SearchPhase.DONE, canLoadMore = true,
        hits = listOf(
            SearchHit(Fakes.screenshot, 1.0, "[Riya] asked about Friday dinner", emptyList()),
            SearchHit(riyaAsked, 0.9, "[Riya]: Are we still on for Friday dinner?", emptyList()),
            SearchHit(Fakes.promise, 0.8, "I'll send the deck to [Riya] by next Thursday", emptyList()),
            SearchHit(birthday, 0.7, "[Riya]'s birthday next week: get the book she mentioned", emptyList()),
            SearchHit(Fakes.photo, 0.5, "", emptyList()),
        ),
    )

    val answer = AiRun.Done(
        AiOrigin.Ask("when is dinner with Riya"), AiTask.ANSWER,
        AiAnswer("Friday at 8. Riya asked on Wednesday whether you are still on, and offered to book Toit in Indiranagar.", "Gemma 3n", AiWhere.ON_DEVICE, listOf(Fakes.screenshot.id)),
        sources = listOf(Fakes.screenshot), provider = "atom",
    )
}
