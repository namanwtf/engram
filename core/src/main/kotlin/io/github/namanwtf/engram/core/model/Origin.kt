package io.github.namanwtf.engram.core.model

/**
 * Where the thing a note was made from lives (D426, plan section 1, "a link back"), so it can be opened again there. One per note at
 * most, and only for a note that came from outside Engram: a share, a screenshot, a notification, a calendar event, another app over
 * Cosmos Link. A note typed, recorded or written on a day page lives in Engram itself and has none; calls and stays never have one.
 * Nothing here is a fetch: a web address is opened by the app the person uses for links (Engram has no network permission).
 */
data class Origin(
    val itemId: String,
    val kind: OriginKind,
    /** [OriginKind.WEB]: the http or https address. */
    val url: String? = null,
    /** The app it came from, as Engram was told: a package name, or the app's name in a screenshot's file name. Null: not told. */
    val app: String? = null,
    /**
     * [OriginKind.FILE]: the content address the file was shared from; [OriginKind.CALENDAR]: the calendar's event id;
     * [OriginKind.GALLERY]: kept for a photo or video of the person's own gallery (step 5, PR 4), never written here.
     */
    val location: String? = null,
    /** [OriginKind.FILE]: the file's name, as its app gave it. */
    val label: String? = null,
    /** When it was taken from there. */
    val at: Long,
    val how: OriginHow = OriginHow.CAPTURE,
)

/** What kind of way back an [Origin] is. The wire values are stored and exported: never rename one. */
enum class OriginKind(val wire: String) {
    /** A web address (a post or page shared from an app, or read from a screenshot). Engram cannot check from here whether it is still there. */
    WEB("web"),
    /** A file another app shared from where it keeps it. Engram can check on this phone whether it is still there. */
    FILE("file"),
    /** An event of the phone's calendar. Engram can check on this phone whether it is still there. */
    CALENDAR("calendar"),
    /** Only the app (when told) and the time: nothing to open. */
    APP("app"),
    /** Reserved for the person's own photos and videos (PR 4, which needs the gallery permission): never written in this build. */
    GALLERY("gallery");

    companion object {
        fun parse(s: String?): OriginKind? = entries.firstOrNull { it.wire == s }
        /** The kinds this build writes and restores. */
        val written: Set<OriginKind> = setOf(WEB, FILE, CALENDAR, APP)
    }
}

/** How an [Origin] was learned. */
enum class OriginHow(val wire: String) {
    /** Told by the source at capture. */
    CAPTURE("capture"),
    /** A web address read from the screenshot's own text (the address bar), after it was read. */
    SCREEN("screen"),
    /** Worked out afterwards for a note kept before origins existed, from what the note holds. */
    BACKFILL("backfill");

    companion object { fun parse(s: String?): OriginHow? = entries.firstOrNull { it.wire == s } }
}

/** What a capture's source can say about where it came from that the note itself does not hold (the app fills it in; D426). */
data class NewOrigin(
    /** A file's content address (content:// only) and its name, when a file was shared. */
    val fileUri: String? = null,
    val fileName: String? = null,
    /** The app it came from, when the source knows it for sure (a sender that shared its identity, a screenshot's file name, a Link caller). */
    val app: String? = null,
)

/**
 * The rules that make an [Origin] (D426), as plain functions so the app, the store, the backfill and a restore agree. Every value is
 * checked here; anything else is not kept.
 */
object OriginRules {
    const val MAX_URL = 2048
    const val MAX_NAME = 255
    private val WEB = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
    /** An address bar's text: a host with a dot and a path ("youtube.com/watch?v=…"), alone or after "www.". */
    private val BAR = Regex("""^(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,24}/\S*$""", RegexOption.IGNORE_CASE)
    private val TRAILING = ".,;:!?)]}\u2026"
    private val NAME_OK = Regex("""[\p{L}\p{N} ._+-]{1,100}""")

    /** The first http or https address in [text], without the punctuation that ends a sentence; null when there is none or it is too long. */
    fun webAddress(text: String): String? {
        val m = WEB.find(text) ?: return null
        val url = m.value.trimEnd { it in TRAILING }
        return url.takeIf { isWeb(it) }
    }

    /** True for an address Engram may hand to the app for links: http or https, a host, no spaces, not too long. */
    fun isWeb(url: String?): Boolean {
        if (url == null || url.length > MAX_URL || url.any { it.isWhitespace() || it.isISOControl() }) return false
        val lower = url.lowercase()
        val rest = when {
            lower.startsWith("https://") -> url.substring(8)
            lower.startsWith("http://") -> url.substring(7)
            else -> return false
        }
        return rest.isNotEmpty() && rest[0] != '/' && rest[0] != '@'
    }

    /**
     * Whether [o] is a web address Engram read off a screen rather than one a source said (D431): read from a picture's text when it
     * was read ([OriginHow.SCREEN]), or worked out from a screenshot's read text for a note kept before ways back existed
     * ([OriginHow.BACKFILL] on a screenshot).
     */
    fun readOffScreen(item: Item, o: Origin): Boolean =
        o.kind == OriginKind.WEB && (o.how == OriginHow.SCREEN || (o.how == OriginHow.BACKFILL && item.source == CaptureSource.SCREENSHOT))

    /**
     * The way back of [item] that may be offered to open in another app, or null (D431). A sensitive note never offers a web address
     * read off a screen: one on a sign-in or a bank's screen may carry a token. The person still sees it in the text read from the
     * picture; it is just never one tap from another app. Every surface that offers to open a note's way back, or an address read in
     * it, asks this: the link card, the "Open where it came from" row and the addresses read in the picture.
     */
    fun offerable(item: Item, o: Origin?): Origin? =
        o?.takeUnless { item.sensitivity == Sensitivity.SENSITIVE && readOffScreen(item, it) }

    /**
     * Every http or https address in [text] (D431), in the order they come, each once, without the punctuation that ends a sentence,
     * at most [max]; only those [isWeb] accepts. For the addresses a picture's read text shows, as rows to open in the browser.
     */
    fun webAddresses(text: String, max: Int = 5): List<String> =
        WEB.findAll(text).map { it.value.trimEnd { c -> c in TRAILING } }.filter { isWeb(it) }.distinct().take(max).toList()

    /**
     * The address a screenshot shows (best effort; D426): the first http or https address in its read text, else an address bar's text
     * ("youtube.com/watch?v=…") on one of its first three lines, given https. Null when it shows none, which is most screenshots.
     */
    fun screenAddress(readText: String): String? {
        webAddress(readText)?.let { return it }
        for (line in readText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(3)) {
            if (BAR.matches(line)) return ("https://" + line.trimEnd { it in TRAILING }).takeIf { isWeb(it) }
        }
        return null
    }

    /**
     * The app a screenshot was taken in, from its file name where the phone writes it there: Samsung ends the name with the app's name
     * ("Screenshot_20261209-200312_Chrome.jpg"), Xiaomi and others with its package ("Screenshot_2026-12-09-20-03-12-123_com.android.chrome.jpg").
     * Null for a name without one (a Pixel's), or anything that does not look like a name.
     */
    fun appFromScreenshotName(fileName: String?): String? {
        val base = fileName?.substringBeforeLast('.')?.trim() ?: return null
        val parts = base.split('_')
        if (parts.size < 3 || !parts[0].lowercase().startsWith("screenshot")) return null
        val app = parts.last().trim()
        if (!NAME_OK.matches(app) || app.none { it.isLetter() }) return null
        return app
    }

    /** A content address Engram may keep for a shared file: content:// with an authority, not too long. */
    fun isFileUri(uri: String?): Boolean =
        uri != null && uri.length <= MAX_URL && uri.lowercase().startsWith("content://") && uri.length > 10 && uri[10] != '/' &&
            uri.none { it.isWhitespace() || it.isISOControl() }

    /** The phone's gallery (MediaStore): a shared photo or video from there is the person's own, kept by reference in PR 4, not here. */
    fun isGallery(uri: String): Boolean = uri.lowercase().startsWith("content://media/")

    /**
     * An app's name (a package or a label) or a file's name as kept: at most [MAX_NAME] characters, not blank, no control characters.
     * Nothing narrower: a label may hold spaces and any script; it is only ever shown as text, cleaned of direction marks.
     */
    fun isAppName(app: String?): Boolean = app != null && app.length <= MAX_NAME && app.isNotBlank() && app.none { it.isISOControl() }

    fun isEventId(id: String?): Boolean = id != null && id.length in 1..19 && id.all { it in '0'..'9' }

    /** The sources whose notes came from outside Engram and get an origin. */
    val sources: Set<CaptureSource> = setOf(CaptureSource.SHARE, CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.LINK)

    /**
     * The origin of a capture as it is kept (D426), or null for a note that lives in Engram (typed, recorded, a day page) or a call or a
     * stay. In order: a calendar event; a shared file (not one of the gallery's); a web address in what was shared; else the app (when
     * told) and the time. A screenshot's address is read later, from its text ([screenAddress]).
     */
    fun of(itemId: String, c: NewCapture): Origin? {
        if (c.source !in sources || LocalOnly.isLocalOnly(c.kind, c.source)) return null
        val told = c.origin
        val app = (told?.app ?: if (c.source == CaptureSource.NOTIFICATION) c.app else null)?.trim()?.take(MAX_NAME)?.takeIf { isAppName(it) }
        val at = c.createdAt
        val event = c.event
        if (c.source == CaptureSource.CALENDAR && event != null && isEventId(event.eventId.toString())) {
            return Origin(itemId, OriginKind.CALENDAR, location = event.eventId.toString(), at = at)
        }
        val uri = told?.fileUri
        if (c.source == CaptureSource.SHARE && uri != null && isFileUri(uri) && !isGallery(uri)) {
            return Origin(itemId, OriginKind.FILE, app = app, location = uri, label = told.fileName?.trim()?.take(MAX_NAME)?.takeIf { isAppName(it) }, at = at)
        }
        if (c.source == CaptureSource.SHARE || c.source == CaptureSource.LINK) {
            webAddress(c.text)?.let { return Origin(itemId, OriginKind.WEB, url = it, app = app, at = at) }
        }
        return Origin(itemId, OriginKind.APP, app = app, at = at)
    }

    /** True when [o] holds what its kind needs and nothing it may not (the store writes and a restore reads only such a one). */
    fun valid(o: Origin): Boolean {
        if (o.kind !in OriginKind.written || o.at <= 0L) return false
        if (o.app != null && !isAppName(o.app)) return false
        if (o.label != null && (o.kind != OriginKind.FILE || !isAppName(o.label))) return false
        return when (o.kind) {
            OriginKind.WEB -> isWeb(o.url) && o.location == null
            OriginKind.FILE -> o.url == null && isFileUri(o.location) && !isGallery(o.location!!)
            OriginKind.CALENDAR -> o.url == null && isEventId(o.location)
            OriginKind.APP -> o.url == null && o.location == null
            OriginKind.GALLERY -> false
        } && (o.how != OriginHow.SCREEN || o.kind == OriginKind.WEB)
    }
}
