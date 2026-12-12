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
    NOTE("note"), MESSAGE("message"), SCREENSHOT("screenshot"), PHOTO("photo"), VOICE("voice"), WEB("web"), EVENT("event"), OTHER("other");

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
    IMPORT("import", "Import");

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
)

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
)

enum class EntityType(val wire: String) {
    PERSON("person"), ORG("org"), PLACE("place"), PROJECT("project");

    companion object { fun parse(s: String?): EntityType = entries.firstOrNull { it.wire == s } ?: PERSON }
}

/** How sure we are about a derived fact, and what the user did about it. A corrected or rejected fact is never silently undone by re-extraction. */
enum class UserState(val wire: String) {
    AUTO("auto"), CONFIRMED("confirmed"), CORRECTED("corrected"), REJECTED("rejected");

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
)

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
