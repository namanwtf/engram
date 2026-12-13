package io.github.namanwtf.engram.core.brief

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.ZoneId

/** How much personal content a notification may carry (D162): a few lines (the default), or counts only. */
enum class BriefMode(val wire: String) {
    LINES("lines"), COUNTS("counts");

    companion object { fun parse(s: String?): BriefMode = entries.firstOrNull { it.wire == s } ?: LINES }
}

/** The keys of [DigestPart.counts]. */
object DigestCounts {
    const val PROMISES_DUE = "promises_due"
    const val OVERDUE = "overdue"
    const val REMINDERS = "reminders"
    const val LOOPS = "loops"
    const val THEIR_PROMISES = "their_promises"
    const val QUIET = "quiet"
    const val SCREENSHOTS_WAITING = "screenshots_waiting"
    const val LOOPS_OPENED = "loops_opened"
    const val PROMISES_MADE = "promises_made"
    const val OLD_SCREENSHOTS = "old_screenshots"
    /** Live at fire time only (never kept): the backup needs a look. */
    const val BACKUP = "backup"

    /** The order in which "Counts only" says them. */
    val MORNING = listOf(OVERDUE, PROMISES_DUE, REMINDERS, LOOPS, THEIR_PROMISES, QUIET, SCREENSHOTS_WAITING)
    val NIGHT = listOf(LOOPS_OPENED, PROMISES_MADE, OLD_SCREENSHOTS)
}

/** A calendar the person switched on, for the live read at fire time: its id on this phone and what it is (account and name). */
@Serializable
data class DigestCalendar(val id: String, val identity: String)

/** What one brief's notification may say, worked out while Engram was open (D161). [date]: ISO date the brief is for. */
@Serializable
data class DigestPart(
    val date: String,
    val computedAt: Long,
    val counts: Map<String, Int> = emptyMap(),
    /** In words, at most [DigestPolicy.MAX_LINES], each at most [BriefWords.MAX_CHARS]; empty with "Counts only". */
    val lines: List<String> = emptyList(),
    /** The night's day sentence without calls and places, when there is one (also empty with "Counts only"). */
    val day: String? = null,
) {
    fun localDate(): LocalDate? = runCatching { LocalDate.parse(date) }.getOrNull()

    /** Nothing at all to say beyond the calendar. */
    val empty: Boolean get() = counts.values.all { it == 0 } && lines.isEmpty() && day == null
}

/** The sealed file's content: the next morning brief and the next night review (either may be missing: switched off, or none yet). */
@Serializable
data class BriefDigest(
    val v: Int = VERSION,
    val mode: String = BriefMode.LINES.wire,
    val calendars: List<DigestCalendar> = emptyList(),
    val morning: DigestPart? = null,
    val night: DigestPart? = null,
    /**
     * Calendar instances the notification names by time only ([CalendarWithheld.hash] of their keys): the ones forgotten one by one,
     * and the ones of the next days the memory holds as sensitive (by the rules, or marked so by the person).
     */
    val withheld: List<String> = emptyList(),
) {
    fun part(kind: BriefKind): DigestPart? = if (kind == BriefKind.MORNING) morning else night

    fun encode(): ByteArray = json.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    companion object {
        const val VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Null for anything that is not a digest of this version. */
        fun decode(bytes: ByteArray): BriefDigest? = runCatching { json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()?.takeIf { it.v == VERSION }
    }
}

/**
 * What of a [Brief] may go into the digest and so into a notification (D162). Never a line from calls or places (not even a count);
 * never the words of a line about something classified sensitive (it is counted); the events are read live at fire time, so none are
 * kept; at most [MAX_LOOPS] open loops and [MAX_LINES] lines, each cut to [BriefWords.MAX_CHARS].
 */
object DigestPolicy {
    const val MAX_LINES = 5
    const val MAX_LOOPS = 3

    fun part(brief: Brief, mode: BriefMode, phrases: BriefPhrases, zone: ZoneId, computedAt: Long): DigestPart {
        val shared = brief.lines.filter { !it.localOnly }
        val counts = LinkedHashMap<String, Int>()
        fun count(key: String, kind: LineKind) { counts[key] = shared.count { it.kind == kind } }
        when (brief.kind) {
            BriefKind.MORNING -> {
                count(DigestCounts.OVERDUE, LineKind.PROMISE_OVERDUE)
                count(DigestCounts.PROMISES_DUE, LineKind.PROMISE_DUE)
                count(DigestCounts.REMINDERS, LineKind.REMINDER)
                counts[DigestCounts.LOOPS] = shared.count { it.kind == LineKind.LOOP } + brief.moreLoops
                count(DigestCounts.THEIR_PROMISES, LineKind.THEIR_PROMISE)
                count(DigestCounts.QUIET, LineKind.QUIET)
                counts[DigestCounts.SCREENSHOTS_WAITING] = shared.firstOrNull { it.kind == LineKind.SCREENSHOTS_WAITING }?.count ?: 0
            }
            BriefKind.NIGHT -> {
                count(DigestCounts.LOOPS_OPENED, LineKind.LOOP_OPENED)
                count(DigestCounts.PROMISES_MADE, LineKind.PROMISE_MADE)
                counts[DigestCounts.OLD_SCREENSHOTS] = shared.firstOrNull { it.kind == LineKind.OLD_SCREENSHOTS }?.count ?: 0
            }
        }
        val date = brief.date.toString()
        if (mode == BriefMode.COUNTS) return DigestPart(date, computedAt, counts)
        val day = shared.firstOrNull { it.kind == LineKind.DAY }?.let { BriefWords.shareableLine(it, phrases, brief.at, zone) }
        val order = if (brief.kind == BriefKind.MORNING) MORNING_ORDER else NIGHT_ORDER
        val lines = ArrayList<String>()
        var loops = 0
        for (kind in order) for (l in shared.filter { it.kind == kind }) {
            if (lines.size >= MAX_LINES) break
            if (l.sensitive) continue // counted above, never quoted
            if (kind == LineKind.LOOP || kind == LineKind.LOOP_OPENED) { if (loops >= MAX_LOOPS) continue; loops++ }
            BriefWords.shareableLine(l, phrases, brief.at, zone)?.let { lines += it }
        }
        return DigestPart(date, computedAt, counts, lines, day)
    }

    /** Lines in the order a notification gives them (the events come live, the backup too). */
    private val MORNING_ORDER = listOf(
        LineKind.PROMISE_OVERDUE, LineKind.PROMISE_DUE, LineKind.REMINDER, LineKind.LOOP, LineKind.THEIR_PROMISE, LineKind.QUIET, LineKind.SCREENSHOTS_WAITING,
    )
    private val NIGHT_ORDER = listOf(LineKind.LOOP_OPENED, LineKind.PROMISE_MADE, LineKind.OLD_SCREENSHOTS)
}

/** Reads the digest; the only thing about the memory the fire-time code can reach (D163). Null when there is none or it cannot be opened. */
fun interface DigestReader {
    fun read(): BriefDigest?
}

/** The digest's storage: written while Engram is open, deleted on any forget (D161). */
interface DigestStore : DigestReader {
    fun write(d: BriefDigest)
    /** The file goes (a forget, a pause, both briefs off). */
    fun delete()
    /** The file and its key go (forget everything, delete the vault). */
    fun destroy()
}

/** Seals and opens with the digest's own key (the Android Keystore key `engram.brief.v1` on the phone; any AES-GCM key in tests). */
interface DigestSealer {
    fun seal(plain: ByteArray): ByteArray
    /** Throws when it cannot be opened (another key, damaged). */
    fun open(sealed: ByteArray): ByteArray
    fun destroyKey()
}

/** The digest in one sealed file, written atomically. A file that cannot be opened is deleted (the next computation writes a new one). */
class SealedDigestFile(private val file: File, private val sealer: DigestSealer) : DigestStore {
    override fun read(): BriefDigest? = synchronized(this) {
        if (!file.isFile) return null
        val plain = runCatching { sealer.open(file.readBytes()) }.getOrNull() ?: run { file.delete(); return null }
        try { BriefDigest.decode(plain) } finally { plain.fill(0) }
    }

    override fun write(d: BriefDigest) = synchronized(this) {
        val plain = d.encode()
        try {
            val sealed = sealer.seal(plain)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            try {
                FileOutputStream(tmp).use { it.write(sealed); it.flush(); it.fd.sync() }
                if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) { "could not write the digest" } }
            } finally { tmp.delete() }
        } finally { plain.fill(0) }
    }

    override fun delete() = synchronized(this) {
        file.delete(); File(file.parentFile, file.name + ".tmp").delete(); Unit
    }

    override fun destroy() = synchronized(this) {
        delete()
        runCatching { sealer.destroyKey() }
        Unit
    }
}
