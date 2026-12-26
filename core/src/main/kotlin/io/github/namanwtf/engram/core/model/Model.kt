package io.github.namanwtf.engram.core.model

import io.github.namanwtf.engram.core.extract.Direction

enum class Sensitivity(val wire: String) {
    GENERAL("general"), PERSONAL("personal"), SENSITIVE("sensitive");

    companion object {
        fun parse(s: String?): Sensitivity = entries.firstOrNull { it.wire == s } ?: PERSONAL
        /** The stricter of two. */
        fun max(a: Sensitivity, b: Sensitivity) = if (a.ordinal >= b.ordinal) a else b
    }
}

enum class ItemKind(val wire: String) {
    NOTE("note"), MESSAGE("message"), SCREENSHOT("screenshot"), PHOTO("photo"), VOICE("voice"), WEB("web"), EVENT("event"), OTHER("other"),
    /**
     * A recorded meeting (D451): a long voice recording whose transcript, write-up and to-dos are made the same way a voice note's
     * are (transcription into [Item.text], then the Atom digest). Its own kind so it reads as a meeting, not a voice note; it is not
     * local-only, so Atom may summarise it.
     */
    MEETING("meeting"),
    /** A call from the phone's call log: who and when only (D140). Local only ([LocalOnly]). */
    CALL("call"),
    /** A stay at a place, from location (D141): where, when it began and ended. Local only ([LocalOnly]). */
    STAY("stay");

    companion object { fun parse(s: String?): ItemKind = entries.firstOrNull { it.wire == s } ?: OTHER }
}

/** Where something came from. Every source is off until the user enables it (see [io.github.namanwtf.engram.core.store.CaptureConsents]). */
enum class CaptureSource(val wire: String, val label: String) {
    MANUAL("manual", "Typed note"),
    SHARE("share", "Share sheet"),
    TILE("tile", "Quick Settings tile"),
    SCREENSHOT("screenshot", "Screenshots"),
    CAMERA("camera", "Camera and photos"),
    VOICE("voice", "Voice notes"),
    NOTIFICATION("notification", "Notifications"),
    CALENDAR("calendar", "Calendar"),
    CLIPBOARD("clipboard", "Clipboard (when you tap paste)"),
    LINK("link", "Other Cosmos apps"),
    IMPORT("import", "Import"),
    /** The phone's call log, read while Engram is open (D140). */
    CALL_LOG("call_log", "Call log"),
    /** Stays at places, from Android's location (D141). */
    PLACES("places", "Places"),
    /**
     * A note the person typed on the Day page about a day (D152): a typed note, under the typed notes' switch (`manual`), kept at a
     * time of that day.
     */
    DAY_PAGE("day_page", "Day page");

    companion object { fun parse(s: String?): CaptureSource = entries.firstOrNull { it.wire == s } ?: MANUAL }
}

/** What the user typed or an app handed over, before it is stored. */
data class NewCapture(
    val source: CaptureSource,
    val kind: ItemKind,
    val text: String,
    val title: String = "",
    val createdAt: Long,
    val sensitivity: Sensitivity? = null,
    val direction: Direction = Direction.SELF,
    val sender: String? = null,
    val app: String? = null,
    /** A conversation key (notification thread, chat id) so replies can be matched to questions. */
    val thread: String? = null,
    val dueAt: Long? = null,
    val people: List<String> = emptyList(),
    val attachments: List<NewAttachment> = emptyList(),
    /** Who or what asked for the capture, for the audit log ("user", "share", a package name). */
    val actor: String = "user",
    /**
     * A stable name of the thing in its source (a calendar instance: calendar, event and start). A capture whose source and key match an
     * item already kept updates that item instead of adding a second one.
     */
    val sourceKey: String? = null,
    /** What a calendar knows about an event; kept as facts of the item so Today and the travel cards can use it. */
    val event: EventDetails? = null,
    /** A call from the call log: kept in the `calls` table next to the item (D140). */
    val call: CallDetails? = null,
    /** A stay at a place: kept in the `stays` table next to the item (D141). */
    val stay: StayDetails? = null,
    /** What the source can say about where the thing lives (D426): a shared file's address, the app for sure. See [OriginRules.of]. */
    val origin: NewOrigin? = null,
    /**
     * The [sourceKey] of the screenshot this note or voice note was written for, from the quiet notification after a screenshot (D320).
     * The words and the sound join that screenshot's item, whether it is kept before or after them; when it is never kept, the note
     * stays an item of its own. Only the app sets it: a share or a link never carries one.
     */
    val attachTo: String? = null,
    /**
     * A fact another app sent through Cosmos Link while Engram was locked (`memory.remember`, D439): the envelope carries it, and filing
     * it remembers the fact ([io.github.namanwtf.engram.core.store.Facts.remember]) instead of keeping a note. Only the Link sets it.
     */
    val fact: NewFact? = null,
    /** A to-do another app sent while Engram was locked (`memory.todo.add`, D441): filed as a to-do, not a note. Only the Link sets it. */
    val todo: NewTodo? = null,
    /** A session another app sent while Engram was locked (`memory.session`, D441): filed as an "AI chat" note. Only the Link sets it. */
    val session: NewSession? = null,
    /** A to-do another app ticked off while Engram was locked (`memory.todo.done`, D441). Only the Link sets it. */
    val todoDone: TodoDone? = null,
    /**
     * The type the note is kept with, in place of the one its source, kind and files give it (D425). Set only by Engram's own code for
     * the notes it makes (a session, D441), never carried by an envelope.
     */
    val type: NoteType? = null,
)

/** Calls: how a call went, as the call log says it. The wire names are stored. */
enum class CallType(val wire: String) {
    INCOMING("incoming"), OUTGOING("outgoing"), MISSED("missed"), REJECTED("rejected"), VOICEMAIL("voicemail");

    val missed: Boolean get() = this == MISSED || this == VOICEMAIL

    companion object { fun parse(s: String?): CallType? = entries.firstOrNull { it.wire == s } }
}

/** Whether the network gave the caller's number (`CallLog.Calls.NUMBER_PRESENTATION`); when it did not, no number is kept. */
enum class CallPresentation(val wire: String) {
    ALLOWED(""), HIDDEN("hidden"), UNKNOWN("unknown"), PAYPHONE("payphone");

    companion object { fun parse(s: String?): CallPresentation? = entries.firstOrNull { it.wire == s } }
}

/**
 * One call as Engram keeps it: who (the number, and a name when the phone knows one) and when, how long, which way. Never audio.
 * [number] is as the call log has it, and empty when [presentation] says the network did not give one (never a placeholder such as
 * "-2"). [nameByUser]: the person said who it was with; a later read of the call log does not change it.
 */
data class CallDetails(
    val number: String, val name: String?, val type: CallType, val startedAt: Long, val durationS: Long,
    val presentation: CallPresentation = CallPresentation.ALLOWED, val nameByUser: Boolean = false,
) {
    val missed: Boolean get() = type.missed
}

/**
 * One stay: the rounded centre of the fixes that made it, how sure Android was ([accuracyM], metres), and when it began and ended. Never
 * the fixes themselves. [placeId] is the named place it falls in, when there is one; [placeName] its name (read with the item).
 * [nearName] and [nearM]: for a stay with no place, the closest named place and how far it is, so an unnamed place can be told apart.
 */
data class StayDetails(
    val lat: Double, val lon: Double, val accuracyM: Double, val arrivedAt: Long, val leftAt: Long,
    val placeId: String? = null, val placeName: String? = null, val placeLabel: String? = null,
    val nearName: String? = null, val nearM: Double? = null,
) {
    val durationMs: Long get() = (leftAt - arrivedAt).coerceAtLeast(0)
}

/**
 * Sources and kinds that stay on this phone (owner decision for calls and places, D142): never given to another app (Cosmos Link: search,
 * get, open, forget, cards), never to an AI provider, never offered to "Open in Atom". They are only in the encrypted export.
 */
object LocalOnly {
    val kinds: Set<ItemKind> = setOf(ItemKind.CALL, ItemKind.STAY)
    val sources: Set<CaptureSource> = setOf(CaptureSource.CALL_LOG, CaptureSource.PLACES)

    fun isLocalOnly(item: Item): Boolean = isLocalOnly(item.kind, item.source)
    fun isLocalOnly(kind: ItemKind, source: CaptureSource): Boolean = kind in kinds || source in sources
    fun isLocalOnlyKind(kindWire: String): Boolean = kinds.any { it.wire == kindWire }

    /** The SQL condition (over `items` columns, no alias) that holds for an item that may leave the phone. */
    val SQL_SHAREABLE: String =
        "(kind NOT IN (${kinds.joinToString(",") { "'${it.wire}'" }}) AND source NOT IN (${sources.joinToString(",") { "'${it.wire}'" }}))"
}

/** One calendar instance as the calendar describes it. Times are epoch ms; [attendees] are names (or addresses when there is no name). */
data class EventDetails(
    val calendarId: String,
    val eventId: Long,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val attendees: List<String> = emptyList(),
)

data class NewAttachment(val kind: String, val mime: String, val bytes: ByteArray)

data class Attachment(val id: String, val itemId: String, val kind: String, val mime: String, val size: Long, val createdAt: Long)

/**
 * Where the text of a voice note came from: the model that wrote it on this phone, the language it heard, and how sure it was (the mean
 * probability of the tokens it chose). [userState] is CORRECTED once the person has edited the text; a later run never overwrites that.
 */
data class TranscriptInfo(
    val itemId: String,
    val attachmentId: String,
    val modelId: String,
    val language: String,
    val confidence: Float,
    val createdAt: Long,
    val updatedAt: Long,
    val userState: UserState,
)

/** What [io.github.namanwtf.engram.core.store.MemoryStore.setTranscript] did. */
enum class TranscriptWrite {
    /** The transcript is the item's text now. */
    STORED,
    /** The person's own text was kept (a corrected transcript, or text written before the first one). */
    KEPT_CORRECTION,
    /** The item or its audio is gone (forgotten while the model ran): nothing was written. */
    GONE,
}

/**
 * Text Engram read from one of an item's files (today: OCR of a picture). Kept apart from the item's own text, shown with where it came
 * from and how sure the reader was ([confidence], the mean CTC probability of the characters kept), and analysed, indexed and forgotten
 * with the item.
 */
data class RecognizedText(
    val id: String, val itemId: String, val attachmentId: String?, val kind: String, val text: String,
    val confidence: Float, val modelId: String, val createdAt: Long,
)

/** The text the extractors, the full-text index and the embedder read for an item: title, body, then any text read from its files. */
object AnalysedText {
    fun of(title: String, text: String, recognized: List<String> = emptyList()): String {
        val parts = buildList { if (title.isNotEmpty()) add(title); if (text.isNotEmpty()) add(text); recognized.filter { it.isNotBlank() }.forEach { add(it) } }
        return parts.joinToString("\n")
    }

    fun of(item: Item): String = of(item.title, item.text, item.recognized.map { it.text })
}

data class Item(
    val id: String,
    val kind: ItemKind,
    val source: CaptureSource,
    val createdAt: Long,
    val updatedAt: Long,
    val title: String,
    val text: String,
    val dueAt: Long?,
    val sensitivity: Sensitivity,
    val direction: Direction,
    val sender: String?,
    val app: String?,
    val thread: String?,
    val state: String,
    val people: List<String> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    /** Text read from the item's pictures (OCR), oldest first. */
    val recognized: List<RecognizedText> = emptyList(),
    /** A title made by rules from what was found (see [io.github.namanwtf.engram.core.extract.GistRules]); shown when [title] is empty. */
    val autoTitle: String = "",
    /** A one-line summary made by rules; shown when the person wrote no [summary]. */
    val autoSummary: String = "",
    /** The person's own summary, or null. Rules never change it. */
    val summary: String? = null,
    /** For a call: who and when (D140). */
    val call: CallDetails? = null,
    /** For a stay: where and when (D141). */
    val stay: StayDetails? = null,
    /** Atom's digest of the item (D390), when one is current: made from the words the item has now, with this build's template. */
    val atom: AtomDigest? = null,
    /** The person pinned it on the Note screen (D419): it comes first on the Memory screen. Nothing else reads it yet. */
    val pinned: Boolean = false,
    /** What kind of memory it is (D425), and who said so. Shown on the Note screen only: never handed to another app or an AI yet. */
    val type: NoteType = NoteType.NOTE,
    val typeBy: TypeBy = TypeBy.CAPTURE,
)

/**
 * What Atom made of a capture (D390): shown in place of the plain title, never of the person's own. [onDevice] false when Atom said
 * its model ran in the cloud, which only a request the person allowed it for may get (D418).
 */
data class AtomDigest(val title: String, val summary: String, val model: String, val onDevice: Boolean = true)

enum class EntityType(val wire: String) {
    PERSON("person"), ORG("org"), PLACE("place"), PROJECT("project");

    companion object { fun parse(s: String?): EntityType = entries.firstOrNull { it.wire == s } ?: PERSON }
}

/** How sure we are about a derived fact, and what the user did about it. A corrected or rejected fact is never silently undone by re-extraction. */
/**
 * Who decided a row. [KEPT] is only on a commitment: a to-do the person wrote by hand on a capture's page (D281), with no fact behind
 * it, which the rules never write over or remove.
 */
enum class UserState(val wire: String) {
    AUTO("auto"), CONFIRMED("confirmed"), CORRECTED("corrected"), REJECTED("rejected"), KEPT("kept");

    companion object { fun parse(s: String?): UserState = entries.firstOrNull { it.wire == s } ?: AUTO }
}

data class Entity(val id: String, val type: EntityType, val name: String, val aliases: List<String>, val userState: UserState, val itemCount: Int)

data class Link(
    val id: String,
    val srcType: String, val srcId: String, val rel: String, val dstType: String, val dstId: String,
    val confidence: Float, val itemId: String?, val extractionId: String?, val how: String, val userState: UserState,
)

data class Commitment(
    val id: String, val itemId: String, val direction: String, val entityId: String?, val what: String,
    val dueAt: Long?, val state: String, val confidence: Float, val userState: UserState,
    /** When it was written down: found in the text, or added by hand on the capture's page (D286). Null where it was not read. */
    val createdAt: Long? = null,
    /**
     * [dueAt] names a day and no time ("by 18 Dec", "tomorrow"): it is that day's local midnight and is shown as the day alone, due
     * until the day is over (D315). Read from the fact the commitment came from; nothing new is stored.
     */
    val dueDayOnly: Boolean = false,
    /** Whose words it is (D351): the rules', Atom's, another app's (D441), or the person's (written by hand, or edited). */
    val origin: CommitmentOrigin = CommitmentOrigin.RULES,
)

/**
 * Who wrote a commitment (D351). [PERSON]: written by hand on a capture's page (then also [UserState.KEPT]) or edited by the person;
 * [ATOM]: written by Atom's on-device model; [RULES]: found by Engram's rules; [APP]: sent by another app over the Link (D441). A row's
 * origin only moves to [PERSON].
 */
enum class CommitmentOrigin(val wire: String) {
    RULES("rules"), ATOM("atom"), PERSON("person"),
    /** Sent by another app over Cosmos Link (`memory.todo.add` or `memory.session`, D441); who sent it is the commitment's author. */
    APP("app");

    companion object { fun parse(s: String?): CommitmentOrigin = entries.firstOrNull { it.wire == s } ?: RULES }
}

data class StoredExtraction(
    val id: String, val itemId: String, val kind: String, val value: String, val start: Int, val end: Int,
    val confidence: Float, val extractor: String, val epochMs: Long?, val attrs: Map<String, String>, val userState: UserState,
)

data class AuditEntry(val id: Long, val ts: Long, val actor: String, val action: String, val dataClass: String, val detail: String, val n: Int, val allowed: Boolean)

data class EventRecord(val seq: Long, val id: String, val ts: Long, val source: String, val kind: String, val sensitivity: Sensitivity, val consent: String, val app: String?, val itemId: String?)

data class CardAction(val id: String, val label: String, val needsConfirm: Boolean)

enum class CardKind(val wire: String) {
    REPLY_OWED("reply_owed"), FOLLOW_UP("follow_up"), TRAVEL("travel"), OTHER("other");

    companion object { fun parse(s: String?): CardKind = entries.firstOrNull { it.wire == s } ?: OTHER }
}

data class Card(
    val id: String,
    val kind: CardKind,
    val title: String,
    val subtitle: String,
    /** Why this card exists, in one plain sentence (shown on the card). */
    val reason: String,
    val sourceRef: String,
    val priority: Int,
    val sensitivity: Sensitivity,
    val expiresAt: Long?,
    val actions: List<CardAction>,
    val state: String = "open",
    val createdAt: Long = 0,
)
