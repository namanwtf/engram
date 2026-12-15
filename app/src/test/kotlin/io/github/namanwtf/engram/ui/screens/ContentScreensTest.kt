package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.brief.Brief
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefLine
import io.github.namanwtf.engram.core.brief.Fix
import io.github.namanwtf.engram.core.brief.LineKind
import io.github.namanwtf.engram.core.brief.LineRef
import io.github.namanwtf.engram.core.brief.Why
import io.github.namanwtf.engram.core.brief.WhyKind
import io.github.namanwtf.engram.core.day.Day
import io.github.namanwtf.engram.core.day.DayEntry
import io.github.namanwtf.engram.core.day.DayPerson
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.day.DayWindow
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.ui.brief.BriefContent
import io.github.namanwtf.engram.ui.brief.BriefNav
import io.github.namanwtf.engram.ui.capture.CaptureSheetContent
import io.github.namanwtf.engram.ui.capture.VoiceRecordContent
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.day.DayContent
import io.github.namanwtf.engram.ui.home.HomeActions
import io.github.namanwtf.engram.ui.home.HomeAi
import io.github.namanwtf.engram.ui.home.HomeContent
import io.github.namanwtf.engram.ui.item.ItemDetailContent
import io.github.namanwtf.engram.ui.shell.SinglePaneLayout
import io.github.namanwtf.engram.ui.shell.TwoPaneLayout
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.BriefLoad
import io.github.namanwtf.engram.ui.state.BriefRow
import io.github.namanwtf.engram.ui.state.CaptureMode
import io.github.namanwtf.engram.ui.state.DayActions
import io.github.namanwtf.engram.ui.state.DayLoad
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.PromiseEntry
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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.time.LocalDate

/**
 * The screenshots of the content pages in the miuix look (D218): the Day page, the brief, search results, recording a voice note. As
 * [ScreensTest]: drawn on the JVM, light and dark, phone and unfolded, with made-up data ([DayFakes] and [Fakes]).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class ContentScreensTest(private val device: ScreensTest.Device, private val dark: Boolean) {
    init {
        RuntimeEnvironment.setQualifiers(device.size + (if (dark) "-night" else "-notnight") + "-hdpi")
        Format.clock = Fakes.clock
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Fakes.zone))
    }

    @get:Rule val rule = createComposeRule()

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")
    private val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.6))
    private val phone = listOf(ScreensTest.Device.PHONE)

    private fun shoot(name: String, devices: List<ScreensTest.Device> = ScreensTest.Device.entries, fontScale: Float = 1f, content: @Composable (twoPane: Boolean) -> Unit) {
        if (device !in devices) return
        rule.setContent {
            val density = LocalDensity.current
            EngramTheme(dark = dark) {
                CompositionLocalProvider(LocalPictureLoader provides Fakes.pictures, LocalDensity provides Density(density.density, density.fontScale * fontScale)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.statusBarsPadding()) { content(device == ScreensTest.Device.UNFOLDED) }
                    }
                }
            }
        }
        rule.waitForIdle()
        val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
    }

    @Composable
    private fun Item(d: ItemDetail) {
        ItemDetailContent(d.item.id, ItemLoad.Ready(d), FakeItemActions(), onBack = {}, onOpenPerson = {}, onGone = {}, onOpenDay = {})
    }

    @Composable
    private fun DayPage(load: DayLoad, selected: String? = null) {
        DayContent(DayFakes.date, load, NoDay, selected, onPerson = { _, _ -> }, onBack = {}, onMove = {}, onOpenItem = {}, onOpenPerson = {})
    }

    // ---- the Day page -------------------------------------------------------------------------------------------------------------

    /** Unfolded: the day beside the screenshot opened from it. */
    @Test fun day() = shoot("day") { two ->
        if (two) TwoPaneLayout(list = { DayPage(DayFakes.ready, DayFakes.shot.id) }, detail = { Item(ItemDetail(DayFakes.shot, emptyList(), emptyList(), emptyList())) }, fab = null)
        else SinglePaneLayout({ DayPage(DayFakes.ready) }, fab = null)
    }

    /** Filtered to one person: their pill is on, the line says so, with the way back to everyone and to their page. */
    @Test fun dayPerson() = shoot("day-person", devices = phone) { DayPage(DayFakes.riyaOnly) }

    @Test fun dayEmpty() = shoot("day-empty", devices = phone) { DayPage(DayFakes.empty) }

    // the largest font size: every row's words wrap and its pills flow onto a line of their own
    @Test fun dayLargeFont() = shoot("day-font-200", devices = phone, fontScale = 2f) { DayPage(DayFakes.ready) }

    // ---- the brief --------------------------------------------------------------------------------------------------------------

    @Test fun briefMorning() = shoot("brief-morning") {
        BriefContent(BriefKind.MORNING, DayFakes.date, DayFakes.morning, onFix = { _, _ -> }, onRetry = {}, nav = NoBrief, onBack = {})
    }

    @Test fun briefNight() = shoot("brief-night", devices = phone) {
        BriefContent(BriefKind.NIGHT, DayFakes.date, DayFakes.night, onFix = { _, _ -> }, onRetry = {}, nav = NoBrief, onBack = {})
    }

    /** Never silent (D164): with nothing due, the headline says so. */
    @Test fun briefNothingDue() = shoot("brief-nothing-due", devices = phone) {
        BriefContent(BriefKind.MORNING, DayFakes.date, DayFakes.quietMorning, onFix = { _, _ -> }, onRetry = {}, nav = NoBrief, onBack = {})
    }

    // ---- search ---------------------------------------------------------------------------------------------------------------

    /** Unfolded: the results beside the screenshot opened from them. */
    @Test fun search() = shoot("search") { two ->
        val list = @Composable {
            HomeContent(HomeState(loaded = true, feed = Fakes.feed), HomeTab.FOR_YOU, FeedFilter.ALL, "Riya", DayFakes.found, false, if (two) Fakes.screenshot.id else null, NoHome)
        }
        if (two) TwoPaneLayout(list, detail = { Item(ItemDetail(Fakes.screenshot, emptyList(), emptyList(), emptyList())) }, fab = null)
        else SinglePaneLayout(list, fab = null)
    }

    /** Ask (D115) on: the answer as plain text in a white card above the results, its sources as pills; saved, so "Saved" cannot be tapped (D230). */
    @Test fun searchAsk() = shoot("search-ask", devices = phone) {
        val ask = AiRun.Done(
            AiOrigin.Ask("when is dinner with Riya"), AiTask.ANSWER,
            AiAnswer("Friday evening. Riya asked on Wednesday whether you are still on for Friday dinner; you have not replied yet.", "Gemma", AiWhere.ON_DEVICE, listOf(Fakes.screenshot.id)),
            sources = listOf(Fakes.screenshot), provider = "atom", saved = true,
        )
        HomeContent(
            HomeState(loaded = true), HomeTab.FOR_YOU, FeedFilter.ALL, "when is dinner with Riya",
            DayFakes.found.copy(key = SearchKey("when is dinner with Riya", emptySet(), SearchRange.ANY), hits = DayFakes.found.hits.take(1), canLoadMore = false),
            false, null, NoHome, ai = HomeAi(on = true, ask = ask),
        )
    }

    // ---- the capture sheet, recording ---------------------------------------------------------------------------------------

    @Test fun captureVoice() = shoot("capture-voice", devices = phone) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MiuixTheme.colorScheme.background) {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
                    CaptureSheetContent(
                        mode = CaptureMode.VOICE, text = "", onText = {}, picture = null, pictureFailed = false, saving = false, recording = true,
                        onChoose = {}, onPickAgain = {}, onSave = {}, onCancel = {},
                        voiceRow = { VoiceRecordContent(RecorderState.Recording(elapsedMs = 83_000, level = 0.4f), saving = false, onToggle = {}, onDiscard = {}, onStop = {}) },
                    )
                }
            }
        }
    }

    private object NoDay : DayActions {
        override fun addNote(date: LocalDate, text: String) = Unit
        override fun notMine(itemId: String) = Unit
        override fun notMine(stay: DayEntry.Stay) = Unit
        override fun edit(item: Item, title: String, summary: String, text: String) = Unit
        override fun renameCall(itemId: String, name: String) = Unit
        override fun namePlace(stay: DayEntry.Stay, name: String, label: PlaceLabel) = Unit
        override fun deleteHour(from: Long, to: Long, calls: Boolean, places: Boolean) = Unit
        override fun retry() = Unit
    }

    private object NoBrief : BriefNav {
        override fun openItem(id: String) = Unit
        override fun openDay(date: LocalDate) = Unit
        override fun openPage(page: String) = Unit
        override fun openSettings() = Unit
        override fun switchTo(kind: BriefKind) = Unit
        override fun openLoops() = Unit
    }

    private object NoHome : HomeActions {
        override fun query(q: String) = Unit
        override fun tab(t: HomeTab) = Unit
        override fun filter(f: FeedFilter) = Unit
        override fun openItem(id: String) = Unit
        override fun openPerson(id: String) = Unit
        override fun cardAction(card: Card, action: CardAction) = Unit
        override fun promiseDone(p: PromiseEntry) = Unit
        override fun loadMore() = Unit
        override fun searchMore() = Unit
        override fun retry() = Unit
        override fun openBackup() = Unit
        override fun dismissBackupCard() = Unit
        override fun settings() = Unit
        override fun lock() = Unit
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> = ScreensTest.Device.entries.flatMap { d -> listOf(false, true).map { arrayOf<Any>(d, it) } }
    }
}

/** A made-up day (Friday 11 December 2026, 11:30 in Asia/Kolkata, as [Fakes.clock]) and its briefs. */
object DayFakes {
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    val date: LocalDate = LocalDate.of(2026, 12, 11)
    private val window = DayWindow(date, Fakes.zone)
    private val t0 = window.from

    private fun item(
        id: String, kind: ItemKind, source: CaptureSource, at: Long, text: String, title: String, summary: String = "",
        attachments: List<Attachment> = emptyList(), sender: String? = null, app: String? = null,
    ) = Item(
        id = id, kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = text, dueAt = null,
        sensitivity = Sensitivity.PERSONAL, direction = if (sender != null) Direction.INCOMING else Direction.SELF, sender = sender, app = app,
        thread = null, state = "active", attachments = attachments, autoTitle = title, autoSummary = summary,
    )

    val meeting = item("d-meet", ItemKind.EVENT, CaptureSource.CALENDAR, t0 + 10 * HOUR, "Design review", "Design review")
    val shot = item(
        "d-shot", ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT, t0 + 10 * HOUR + 55 * MIN, "", "Train to Mysore, Sat 07:15", "Coach C2, seat 41",
        attachments = listOf(Attachment("a-dshot", "d-shot", "image", "image/png", 90_000, t0 + 10 * HOUR + 55 * MIN)),
    )
    private val messages = listOf(
        item("d-n1", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, t0 + 11 * HOUR + 2 * MIN, "Are we still on for Friday dinner?", "Riya: Are we still on for Friday dinner?", sender = "Riya", app = "com.whatsapp"),
        item("d-n2", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, t0 + 11 * HOUR + 5 * MIN, "Sent the January plan", "Arjun: Sent the January plan", sender = "Arjun", app = "com.whatsapp"),
        item("d-n3", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, t0 + 11 * HOUR + 9 * MIN, "Lunch at 1?", "Mom: Lunch at 1?", sender = "Mom", app = "com.whatsapp"),
    )
    val note = item("d-note", ItemKind.NOTE, CaptureSource.MANUAL, t0 + 8 * HOUR, "Riya's birthday next week: get the book she mentioned", "Riya's birthday next week", "get the book she mentioned")

    private val entries = listOf(
        DayEntry.Stay("d-home", t0, t0 + 9 * HOUR + 10 * MIN, StayDetails(12.97, 77.59, 20.0, t0 - 9 * HOUR, t0 + 9 * HOUR + 10 * MIN, placeName = "Home"), startsBefore = true, endsAfter = false),
        DayEntry.Gap(t0 + 9 * HOUR + 10 * MIN, t0 + 9 * HOUR + 35 * MIN, moving = true),
        DayEntry.Stay("d-work", t0 + 9 * HOUR + 35 * MIN, t0 + 11 * HOUR + 30 * MIN, StayDetails(12.93, 77.62, 15.0, t0 + 9 * HOUR + 35 * MIN, t0 + 11 * HOUR + 30 * MIN, placeName = "Work"), startsBefore = false, endsAfter = false),
        DayEntry.Meeting(meeting, t0 + 10 * HOUR, t0 + 10 * HOUR + 30 * MIN, allDay = false, location = "Room 4B", attendees = listOf("Riya", "Arjun"), people = setOf("riya", "arjun")),
        DayEntry.Call("d-call1", t0 + 10 * HOUR + 42 * MIN, CallDetails("+91 98450 12345", "Asha", CallType.MISSED, t0 + 10 * HOUR + 42 * MIN, 0), setOf("asha")),
        DayEntry.Capture(shot, emptySet()),
        DayEntry.Notifications("com.whatsapp", t0 + 11 * HOUR, t0 + 11 * HOUR + 2 * MIN, messages, listOf("Riya", "Arjun", "Mom"), setOf("riya", "arjun", "mom")),
        DayEntry.Call("d-call2", t0 + 11 * HOUR + 12 * MIN, CallDetails("+91 99000 54321", "Riya", CallType.INCOMING, t0 + 11 * HOUR + 12 * MIN, 260), setOf("riya")),
        DayEntry.Promise(
            Commitment("d-k1", "d-n1", "mine", "e-riya", "send the deck", t0 + 6 * 24 * HOUR + 18 * HOUR, "open", 0.9f, UserState.AUTO),
            t0 + 11 * HOUR + 15 * MIN, made = true, due = false, toName = "Riya", people = setOf("riya"),
        ),
        DayEntry.Reminder(Fakes.voice, t0 + 18 * HOUR, emptySet()),
    )
    private val people = listOf(
        DayPerson("riya", "Riya", "e-riya", 4), DayPerson("arjun", "Arjun", "e-arjun", 2), DayPerson("asha", "Asha", null, 1), DayPerson("mom", "Mom", null, 1),
    )
    private val summary = DaySummary(listOf("Home", "Work"), 0, listOf("Riya", "Arjun"), 0, calls = 2, missedCalls = 1, promises = 1, kept = 5)
    private val day = Day(window, entries, listOf(note), people, summary)
    private val apps = mapOf("com.whatsapp" to "WhatsApp")

    val ready = DayLoad.Ready(day, day, apps)
    val riyaOnly = DayLoad.Ready(day.copy(entries = entries.filter { "riya" in it.people }, notes = emptyList(), person = "riya"), day, apps)
    private val nothing = Day(DayWindow(date.minusDays(3), Fakes.zone), emptyList(), emptyList(), emptyList(), DaySummary(emptyList(), 0, emptyList(), 0, 0, 0, 0, 0))
    val empty = DayLoad.Ready(nothing, nothing, emptyMap())

    // ---- briefs ---------------------------------------------------------------------------------------------------------

    private fun row(kind: LineKind, key: String, text: String, why: String, whyKind: WhyKind, ref: LineRef? = null, fixes: List<Fix> = emptyList()) =
        BriefRow(BriefLine(kind, key, text, Why(whyKind), ref = ref, fixes = fixes), text, why)

    private val morningRows = listOf(
        row(LineKind.EVENT, "e1", "10:00 Design review", "In your calendar", WhyKind.CALENDAR, LineRef.Item(meeting.id)),
        row(LineKind.EVENT, "e2", "16:30 Dentist, Indiranagar", "In your calendar", WhyKind.CALENDAR),
        row(LineKind.REMINDER, "r1", "Reminder at 18:00: Call the plumber about the kitchen tap", "You asked to be reminded", WhyKind.REMINDER_SET, LineRef.Item(Fakes.voice.id)),
        row(LineKind.PROMISE_DUE, "p1", "Due today: send the deck, for Riya", "Due today", WhyKind.DUE_TODAY, LineRef.Promise("k1", Fakes.promise.id), listOf(Fix.DONE, Fix.SNOOZE)),
        row(LineKind.LOOP, "l1", "Reply to Riya: Are we still on for Friday dinner?", "Riya matters to you · asked 2 days ago", WhyKind.RANKED, LineRef.Loop("loop-1", Fakes.screenshot.id), listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.SNOOZE)),
        row(LineKind.LOOP, "l2", "Call back Asha", "Missed call at 10:42 yesterday", WhyKind.RANKED, LineRef.Loop("loop-2", "d-call1"), listOf(Fix.DONE, Fix.NOT_A_LOOP)),
        row(LineKind.BACKUP, "b", "No backup made yet", "A backup folder is chosen and nothing was written yet", WhyKind.CALENDAR, LineRef.Page("backup")),
    )
    val morning = BriefLoad.Ready(Brief(BriefKind.MORNING, date, Fakes.clock.millis(), morningRows.map { it.line }, moreLoops = 3), morningRows)
    val quietMorning = BriefLoad.Ready(Brief(BriefKind.MORNING, date, Fakes.clock.millis(), morningRows.take(2).map { it.line }), morningRows.take(2))

    private val nightRows = listOf(
        row(LineKind.DAY, "d", "At Home and Work. Met Riya and Arjun. 2 calls, 1 missed. 1 promise.", "What Engram kept today", WhyKind.CALENDAR),
        row(LineKind.LOOP_OPENED, "o1", "Reply to Riya: Are we still on for Friday dinner?", "Started today: is it right?", WhyKind.CALENDAR, LineRef.Loop("loop-1", "d-n1"), listOf(Fix.DONE, Fix.NOT_A_LOOP)),
        row(LineKind.PROMISE_MADE, "m1", "You promised: send the deck", "Started today: is it right?", WhyKind.CALENDAR, LineRef.Promise("d-k1", "d-n1"), listOf(Fix.DONE, Fix.NOT_A_LOOP)),
        row(LineKind.OLD_SCREENSHOTS, "s", "12 old screenshots can go", "Old screenshots nothing keeps: not from an important person, no reminder", WhyKind.CALENDAR, LineRef.Page("screenshots")),
        row(LineKind.TOMORROW_EVENT, "t1", "Tomorrow 07:15 Train to Mysore", "In your calendar", WhyKind.CALENDAR, LineRef.Item(shot.id)),
    )
    val night = BriefLoad.Ready(Brief(BriefKind.NIGHT, date, Fakes.clock.millis(), nightRows.map { it.line }), nightRows)

    // ---- search -----------------------------------------------------------------------------------------------------------

    val found = SearchState(
        key = SearchKey("Riya", emptySet(), SearchRange.ANY), phase = SearchPhase.DONE, canLoadMore = true,
        hits = listOf(
            SearchHit(Fakes.screenshot, 1.0, "[Riya] asked about Friday dinner", emptyList()),
            SearchHit(messages[0], 0.9, "[Riya]: Are we still on for Friday dinner?", emptyList()),
            SearchHit(Fakes.promise, 0.8, "I'll send the deck to [Riya] by next Thursday", emptyList()),
            SearchHit(note, 0.7, "[Riya]'s birthday next week: get the book she mentioned", emptyList()),
            SearchHit(Fakes.photo, 0.5, "", emptyList()),
        ),
    )
}
