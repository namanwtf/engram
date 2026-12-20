package io.github.namanwtf.engram.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.people.LoopKind
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.PlainTitle
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.matters.ReasonKind
import io.github.namanwtf.engram.core.matters.Score
import io.github.namanwtf.engram.ui.common.PictureLoader
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.state.NotifyPrompt
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.KindTile
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.RankKey
import io.github.namanwtf.engram.ui.state.Ranked
import io.github.namanwtf.engram.voice.TranscribeProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Made-up memories for the screenshots: the same every run. The clock is fixed ([clock]: Friday 11 December 2026, 11:30 in India), and
 * every date in the text agrees with it (the flight on Monday 14 December is three days away).
 */
object Fakes {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    val today: Long = LocalDate.of(2026, 12, 11).atStartOfDay(zone).toInstant().toEpochMilli()
    val clock: Clock = Clock.fixed(Instant.ofEpochMilli(today + 11 * HOUR + 30 * 60_000), zone)

    /**
     * A capture as the memory holds it since D418: the plain first line of its text as stored, no summary of the rules', and, when
     * [byAtom], Atom's digest with [title] and [summary]; without it, the capture waits for Atom and shows its first line only.
     */
    private fun item(
        id: String, kind: ItemKind, source: CaptureSource, at: Long, text: String, title: String, summary: String,
        attachments: List<Attachment> = emptyList(), sender: String? = null, app: String? = null, direction: Direction = Direction.SELF,
        byAtom: Boolean = true,
    ) = Item(
        id = id, kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = text, dueAt = null,
        sensitivity = Sensitivity.PERSONAL, direction = direction, sender = sender, app = app, thread = null, state = "active",
        attachments = attachments,
    ).let { it.copy(autoTitle = PlainTitle.of(it), autoSummary = "", atom = if (byAtom) AtomDigest(title, summary, ATOM_MODEL) else null) }

    /** The model Atom names in the screenshots. */
    const val ATOM_MODEL = "Gemma 3n"

    val flight = item(
        "i-flight", ItemKind.NOTE, CaptureSource.SHARE, today + 9 * HOUR + 12 * 60_000,
        "Your IndiGo flight 6E 2134 from Bengaluru to Delhi on Mon 14 Dec at 9:40 is confirmed. PNR ABX12K.",
        "Flight to Delhi · Mon 9:40", "PNR ABX12K, from Bengaluru",
    )
    val screenshot = item(
        "i-shot", ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT, today - 2 * DAY + 20 * HOUR + 3 * 60_000,
        "", "Riya asked about Friday", "\"Are we still on for Friday dinner?\"",
        attachments = listOf(Attachment("a-shot", "i-shot", "image", "image/png", 120_000, today - 2 * DAY)),
    )
    val voice = item(
        "i-voice", ItemKind.VOICE, CaptureSource.VOICE, today - DAY + 18 * HOUR + 40 * 60_000,
        "Call the plumber about the kitchen tap before the weekend, and ask if he can come on Saturday morning.",
        "Call the plumber about the kitchen tap", "before the weekend, Saturday morning",
        attachments = listOf(Attachment("a-voice", "i-voice", "audio", "audio/ogg", 40_000, today - DAY)),
    )
    val hindi = item(
        "i-hindi", ItemKind.NOTE, CaptureSource.MANUAL, today + 7 * HOUR + 50 * 60_000,
        "कल सुबह दस बजे डॉक्टर से मिलना है", "", "", byAtom = false,
    )
    val promise = item(
        "i-promise", ItemKind.MESSAGE, CaptureSource.NOTIFICATION, today - 2 * DAY + 16 * HOUR,
        "I'll send the deck to Riya by next Thursday", "", "",
        app = "com.whatsapp", direction = Direction.OUTGOING, byAtom = false,
    )
    val photo = item(
        "i-photo", ItemKind.PHOTO, CaptureSource.CAMERA, today - 2 * DAY + 11 * HOUR,
        "Whiteboard from the planning call", "Whiteboard from the planning call", "Launch steps for January",
        attachments = listOf(Attachment("a-photo", "i-photo", "image", "image/jpeg", 300_000, today - 2 * DAY)),
    )

    /** A table booked, kept as a screenshot: For you shows it as an event with its picture (D272). Not in [feed]. */
    val dinner = item(
        "i-dinner", ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT, today + 10 * HOUR + 5 * 60_000,
        "", "Table for 4 at Toit", "Sat 12 Dec, 8:00 pm · Indiranagar · booking TB-4471",
        attachments = listOf(Attachment("a-dinner", "i-dinner", "image", "image/png", 140_000, today)),
    )
    val dinnerDate = DateEntry(dinner, today + DAY + 20 * HOUR, dinner.createdAt)

    /** Newest first, as the memory lists them. */
    val feed = listOf(flight, screenshot, voice, hindi, promise, photo).sortedByDescending { it.createdAt }

    /** The kind tiles over Captures (D330), with counts of a memory a few months old: the two with pictures show the newest one. */
    val tiles = listOf(
        KindTile(FeedFilter.SCREENSHOTS, 108, "a-shot"), KindTile(FeedFilter.PICTURES, 12, "a-photo"), KindTile(FeedFilter.VOICE, 9, null),
        KindTile(FeedFilter.NOTES, 40, null), KindTile(FeedFilter.SHARED, 31, null),
    )

    val replyCard = Card(
        "c-reply", CardKind.REPLY_OWED, "Riya asked about Friday", "\"Are we still on for Friday dinner?\"",
        "She asked a question two days ago and you have not answered.", "i-shot", 80, Sensitivity.PERSONAL, null,
        listOf(
            CardAction("open", "Open", false), CardAction("draft", "Draft a reply", false), CardAction("done", "I replied", false),
            CardAction("snooze", "Tomorrow", false), CardAction("dismiss", "Dismiss", false),
        ),
    )
    val travelCard = Card(
        "c-travel", CardKind.TRAVEL, "Flight to Delhi on Monday", "6E 2134 · 9:40 · PNR ABX12K",
        "A booking you shared is three days away.", "i-flight", 70, Sensitivity.PERSONAL, null,
        listOf(CardAction("open", "Open", false), CardAction("add_to_calendar", "Add to calendar", true), CardAction("dismiss", "Dismiss", false)),
    )
    val cards = listOf(replyCard, travelCard)
    val dates = listOf(DateEntry(hindi, today + DAY + 10 * HOUR, hindi.createdAt))
    val promises = listOf(
        PromiseEntry(Commitment("k1", promise.id, "mine", "e-riya", "send the deck", today + 6 * DAY + 18 * HOUR, "open", 0.9f, UserState.AUTO), promise, "Riya"),
        // written by hand on the capture's page (D281): "Added <day>" under it (D286)
        PromiseEntry(Commitment("k2", promise.id, "mine", null, "add the January numbers first", null, "open", 1f, UserState.KEPT, today - DAY + 21 * HOUR), promise, null),
    )

    /** What TASKS lists of the loops no card stands for (D340): a missed call not returned, and a question the owner asked. */
    val loops = listOf(
        OpenLoop(
            "call:i-call", LoopKind.MISSED_CALL, null, "Mom", "i-call", "Mom", today + 8 * HOUR + 15 * 60_000, count = 2,
            localOnly = true, source = CaptureSource.CALL_LOG,
        ),
        OpenLoop("asked:i-voice:1", LoopKind.I_ASKED, "e-arjun", "Arjun", voice.id, "the plumber's number", today - DAY + 18 * HOUR + 40 * 60_000),
    )

    /**
     * The ranking of each thing on For you, as the app always has one (D170): its why line goes in the row's "more" menu, and the row
     * keeps its own line (the question asked, when it is due).
     */
    val ranked: Map<String, Ranked> = mapOf(
        RankKey.card(replyCard) to ranked(screenshot, Reason(ReasonKind.FROM_PERSON, "Riya"), Reason(ReasonKind.REPLY_OWED, at = screenshot.createdAt)),
        RankKey.card(travelCard) to ranked(flight, Reason(ReasonKind.COMING_UP, at = today + 3 * DAY + 9 * HOUR)),
        RankKey.date(dates[0]) to ranked(hindi, Reason(ReasonKind.COMING_UP, at = today + DAY + 10 * HOUR)),
        RankKey.promise(promises[0]) to ranked(promise, Reason(ReasonKind.ABOUT_PERSON, "Riya"), Reason(ReasonKind.PROMISED, at = promise.createdAt)),
    )

    private fun ranked(item: Item, vararg why: Reason) =
        Ranked(Candidate("fake", item.id, item.title, createdAt = item.createdAt), Score(1.0, why.toList()))

    val flightFacts = listOf(
        StoredExtraction("x1", flight.id, "booking", "Flight 6E 2134 BLR to DEL", 0, 40, 0.9f, "rules", today + 3 * DAY + 9 * HOUR + 40 * 60_000, mapOf("type" to "flight", "to" to "Delhi"), UserState.AUTO),
        StoredExtraction("x2", flight.id, "place", "Delhi", 50, 55, 0.8f, "rules", null, emptyMap(), UserState.AUTO),
    )

    /**
     * The to-dos of the message about the deck (D281): the promise the rules found in it (with its date), one found with a day only
     * (D315), one the person wrote by hand, one ticked off, and what Riya said she would do (under "Why Engram noticed this", not a
     * to-do).
     */
    val promiseTodos = listOf(
        Commitment("k1", promise.id, "mine", "e-riya", "Send the deck to Riya", today + 6 * DAY + 18 * HOUR, "open", 0.9f, UserState.AUTO),
        // due on a day with no time (D315): the line says the day alone
        Commitment("k5", promise.id, "mine", null, "Book the meeting room", today + 5 * DAY, "open", 0.8f, UserState.AUTO, dueDayOnly = true),
        Commitment("k2", promise.id, "mine", null, "Add the January numbers first", null, "open", 1f, UserState.KEPT),
        Commitment("k3", promise.id, "mine", null, "Ask Asha for the new logo", null, "done", 1f, UserState.KEPT),
        Commitment("k4", promise.id, "theirs", "e-riya", "share the client list", null, "open", 0.8f, UserState.AUTO),
    )
    val promiseFacts = listOf(
        StoredExtraction("x3", promise.id, "date", "next Thursday", 30, 43, 0.8f, "rules", today + 6 * DAY + 18 * HOUR, emptyMap(), UserState.AUTO),
        StoredExtraction("x4", promise.id, "person", "Riya", 22, 26, 0.9f, "rules", null, emptyMap(), UserState.AUTO),
    )

    /** A picture drawn here: a soft gradient with a few "lines of text", like a screenshot or a whiteboard. */
    fun picture(seed: Int, w: Int = 480, h: Int = 360): ImageBitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val (a, z) = if (seed == 0) 0xFFDCE7FF.toInt() to 0xFFF6F0FF.toInt() else 0xFFFFF1DC.toInt() to 0xFFE8F6EE.toInt()
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, z, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0x553C4A6B
        for (i in 0 until 5) {
            val top = 50f + i * 52f
            c.drawRoundRect(40f, top, w - 40f - (i % 3) * 70f, top + 20f, 10f, 10f, p)
        }
        return b.asImageBitmap()
    }

    /** The flight booking as a screenshot of it, for the pictures of For you: its trip card shows the picture (D272). */
    val flightShot = flight.copy(
        kind = ItemKind.SCREENSHOT, source = CaptureSource.SCREENSHOT,
        attachments = listOf(Attachment("a-flight", "i-flight", "image", "image/png", 150_000, today)),
    )

    /** For you's newest captures (D271): [feed] with the flight as a screenshot, and the dinner booking. */
    val latest = (feed.map { if (it.id == flight.id) flightShot else it } + dinner).sortedByDescending { it.createdAt }


    val pictures = PictureLoader { id, _ -> if (id == "a-shot") picture(0) else picture(1) }
}

/** Does nothing: the screenshots only draw. */
class FakeItemActions : ItemActions {
    override val reading: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    override val transcribing: StateFlow<Map<String, TranscribeProgress>> = MutableStateFlow(emptyMap())
    override fun retry() = Unit
    override fun readTextNow(id: String) = Unit
    override fun transcribeNow(id: String) = Unit
    override fun correctTranscript(id: String, text: String) = Unit
    override suspend fun audio(attachmentId: String): ByteArray? = null
    override suspend fun picture(attachmentId: String, maxPx: Int): ImageBitmap? = Fakes.pictures.load(attachmentId, maxPx)
    override fun confirmExtraction(e: StoredExtraction) = Unit
    override fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>) = Unit
    override fun restoreExtraction(e: StoredExtraction) = Unit
    override fun rejectLink(l: Link) = Unit
    override fun setCommitmentState(id: String, state: String) = Unit
    override fun renameEntity(entityId: String, name: String) = Unit
    override fun setSensitivity(id: String, s: Sensitivity) = Unit
    override fun clearDue(id: String) = Unit
    override fun saveEdit(item: Item, title: String, summary: String, text: String) = Unit
    override fun forget(id: String, then: () -> Unit) = Unit
    override fun remind(item: Item, at: Long) = Unit
    override fun cancelReminder(item: Item) = Unit
    override fun addToCalendar(title: String, startMs: Long?) = Unit
    override fun openLink(url: String) = Unit
    override fun share(text: String) = Unit
    override val notifyPrompt: StateFlow<NotifyPrompt?> = MutableStateFlow(null)
    override fun notifyContinue() = Unit
    override fun notifyDismiss() = Unit
}
