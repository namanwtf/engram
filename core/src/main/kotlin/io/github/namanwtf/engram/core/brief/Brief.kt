package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.matters.Score
import java.time.LocalDate

/** The two daily briefs (D160). [wire] names them in preferences, intents and the activity log. */
enum class BriefKind(val wire: String) {
    MORNING("morning"), NIGHT("night");

    companion object { fun parse(s: String?): BriefKind? = entries.firstOrNull { it.wire == s } }
}

/** What one line of a brief is about. */
enum class LineKind {
    /** An event of the day (morning) in the calendar. */
    EVENT,
    /** A "Remind me" the person set that falls on the day. */
    REMINDER,
    /** A promise of the person's due on the day. */
    PROMISE_DUE,
    /** A promise of the person's whose date has passed. */
    PROMISE_OVERDUE,
    /** An open loop (a reply owed, a promise, a missed call, someone's promise, a question the person asked), ranked. */
    LOOP,
    /** Someone's promise to the person, due on the day. */
    THEIR_PROMISE,
    /** A chosen source that went unusually quiet (part 1). */
    QUIET,
    /** The automatic backup needs a look (part 2): only when there is a problem. */
    BACKUP,
    /** Screenshots that have waited five days for their text (part 8): only when some have. */
    SCREENSHOTS_WAITING,
    /** The night: the day's sentence (the Day page's header, part 4). */
    DAY,
    /** The night: a loop that opened on the day, to confirm or correct. */
    LOOP_OPENED,
    /** The night: a promise the person made on the day, to confirm or correct. */
    PROMISE_MADE,
    /** The night: old screenshots whose images can go (part 8), only when there are some. */
    OLD_SCREENSHOTS,
    /** The night: the first event of the next day. */
    TOMORROW_EVENT,
}

/** The corrections a line offers in place, each through a call that already exists (D164). */
enum class Fix { DONE, NOT_A_LOOP, NOT_IMPORTANT, SNOOZE }

/** The kinds of open loop (as part 7 names them). [wire] is part 7's. */
enum class BriefLoopKind(val wire: String) {
    REPLY_OWED("reply"), MY_PROMISE("mine"), MISSED_CALL("call"), THEIR_PROMISE("theirs"), I_ASKED("asked");

    companion object { fun parse(s: String?): BriefLoopKind? = entries.firstOrNull { it.wire == s } }
}

/** Where a line leads, and what its corrections act on. Ids only. */
sealed interface LineRef {
    val itemId: String?

    data class Item(override val itemId: String) : LineRef
    data class Promise(val commitmentId: String, override val itemId: String) : LineRef
    /** A loop of part 7's `OpenLoops`. */
    data class Loop(val loopId: String, override val itemId: String) : LineRef
    /** A screen of the app: [page] is one of [Pages]. */
    data class Page(val page: String) : LineRef { override val itemId: String? get() = null }
}

/** The screens a line may open. */
object Pages {
    const val SETUP = "setup"
    const val BACKUP = "backup"
    const val SCREENSHOTS = "screenshots"
    const val OLD_SCREENSHOTS = "old_screenshots"
    const val DAY_PREFIX = "day:"
    /** "day:2026-12-13": the Day page of that date (part 4). */
    fun day(d: LocalDate) = "$DAY_PREFIX$d"
}

/** Why a line is there; the screen words it ([BriefPhrases.why]). */
enum class WhyKind {
    /** "In your calendar". */
    CALENDAR,
    /** "You asked to be reminded". */
    REMINDER_SET,
    /** "Due today". */
    DUE_TODAY,
    /** "Overdue since Tuesday": [Why.at] is the due time. */
    OVERDUE,
    /** The Ranker's reasons ([Why.reasons]), strongest first. */
    RANKED,
    /** "Usually keeps about N a day; nothing since 08:10": [Why.count] per day, [Why.at] the last capture. */
    QUIET,
    /** "No backup for N days" ([Why.count]), or none yet ([Why.count] null). */
    BACKUP,
    /** "Waiting since Tuesday": [Why.at] is the oldest. */
    WAITING,
    /** "What Engram kept today". */
    DAY,
    /** "Started today". */
    OPENED_TODAY,
    /** "Old screenshots with nothing that keeps them: not from an important person, no reminder". */
    OLD_IMAGES,
}

data class Why(val kind: WhyKind, val at: Long? = null, val count: Int? = null, val reasons: List<Reason> = emptyList())

/**
 * One line of a brief. [text] is the short fragment the templates fill in (an event's title, a promise's words, an app's name, the
 * question); [who] the person, when there is one. [localOnly]: it comes from calls or places (D142) and never leaves Engram's own
 * screen. [sensitive]: what it is about was classified sensitive; it is counted in a notification, never quoted. [shareable]: for the
 * day's sentence, the words that may leave the screen (no calls, no places), when they differ.
 */
data class BriefLine(
    val kind: LineKind,
    val key: String,
    val text: String,
    val why: Why,
    val who: String? = null,
    val at: Long? = null,
    val end: Long? = null,
    val allDay: Boolean = false,
    val count: Int = 0,
    val loopKind: BriefLoopKind? = null,
    val ref: LineRef? = null,
    val fixes: List<Fix> = emptyList(),
    val localOnly: Boolean = false,
    val sensitive: Boolean = false,
    val shareable: String? = null,
    /** What "Not important" teaches (D173), when the line has it. */
    val candidate: Candidate? = null,
    val score: Score? = null,
)

/** A brief: its kind, the date it is for, the moment it is composed as of ([at]), and its lines in order. */
/**
 * One brief. [moreLoops]: the open loops past the first [BriefAssembler.MAX_LOOPS] of the morning, which the brief counts and leaves to
 * the Open loops screen (part 7).
 */
data class Brief(val kind: BriefKind, val date: LocalDate, val at: Long, val lines: List<BriefLine>, val moreLoops: Int = 0) {
    fun of(vararg kinds: LineKind): List<BriefLine> = lines.filter { it.kind in kinds }

    /** Nothing but the calendar: "Nothing due today" (D162). */
    val nothingDue: Boolean get() = lines.none { it.kind != LineKind.EVENT && it.kind != LineKind.TOMORROW_EVENT }
}
