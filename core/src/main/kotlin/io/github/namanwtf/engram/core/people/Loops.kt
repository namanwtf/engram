package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import java.security.MessageDigest

/**
 * What the owner wrote themselves (D182): a typed note, the quick tile, a voice note. A question in it that names someone ("asked Asha
 * to send the deck") is the owner's own ask. A share is not in the list: the share sheet cannot tell text the owner typed from text
 * copied out of someone else's message.
 */
object OwnerWritten {
    val sources: Set<CaptureSource> = setOf(CaptureSource.MANUAL, CaptureSource.TILE, CaptureSource.VOICE)

    fun of(item: Item): Boolean = item.source in sources && item.direction != Direction.INCOMING
}

/** Which way a loop runs: something the owner owes someone, or something someone owes the owner. */
enum class LoopSide { I_OWE, OWED_TO_ME }

/** The kinds of open loop (D180). [wire] starts the loop's id. */
enum class LoopKind(val wire: String, val side: LoopSide) {
    /** Someone asked the owner something and the owner has not answered (the reply-owed rule of the cards). */
    REPLY_OWED("reply", LoopSide.I_OWE),
    /** The owner said they would do something. */
    MY_PROMISE("mine", LoopSide.I_OWE),
    /** A missed call not returned (part 3's call-back rule). Local only: never on a card, never for another app (D142). */
    MISSED_CALL("call", LoopSide.I_OWE),
    /** Someone said they would do something for the owner. */
    THEIR_PROMISE("theirs", LoopSide.OWED_TO_ME),
    /** The owner asked someone something and no answer has come (D182). */
    I_ASKED("asked", LoopSide.OWED_TO_ME);

    companion object { fun parse(s: String): LoopKind? = entries.firstOrNull { it.wire == s } }
}

/**
 * One open loop. [id] is stable across a new analysis of the item ("kind:item" or, for a promise, "kind:item:hash of the promise").
 * [what] is the short description (the question, the promise, the caller); [since] when the loop began (the message, the call, a
 * "still open" tap); [itemId] the memory it comes from, which the screen opens. [probablyDone]: no evidence either way for a long time
 * (D183), shown as "probably done?" until the person says, or until [closesAt]. [localOnly]: built from calls (D142).
 */
data class OpenLoop(
    val id: String,
    val kind: LoopKind,
    val personId: String?,
    val personName: String?,
    val itemId: String,
    val what: String,
    val since: Long,
    val dueAt: Long? = null,
    val count: Int = 1,
    val probablyDone: Boolean = false,
    val closesAt: Long? = null,
    /** The app the memory came from (a notification's package), for "Open the app" on an owed reply. */
    val app: String? = null,
    val sensitivity: Sensitivity = Sensitivity.PERSONAL,
    val localOnly: Boolean = false,
    /** For a missed call: the number, when the network gave one. */
    val number: String? = null,
    /** Where the memory came from, for the line that names the loop's source. */
    val source: CaptureSource? = null,
    /**
     * Why "What matters" (part 6) puts it where it is, strongest first ("From Asha (important to you)"); empty for a local-only loop,
     * which is never given to the ranking (D185).
     */
    val why: List<Reason> = emptyList(),
) {
    val side: LoopSide get() = kind.side

    fun overdue(now: Long): Boolean = dueAt != null && dueAt < now

    /**
     * One plain English line, for logs, tests and a brief that has no words of its own. The screens and the briefs word a loop from its
     * fields in the app's own strings.
     */
    fun describe(now: Long): String {
        val who = personName ?: "someone"
        val days = ((now - since) / DAY).coerceAtLeast(0)
        val age = when (days) { 0L -> "today"; 1L -> "1 day"; else -> "$days days" }
        val line = when (kind) {
            LoopKind.REPLY_OWED -> "Reply to $who: \"$what\" ($age)"
            LoopKind.MY_PROMISE -> "Your promise: $what" + (if (personName != null) " (to $who)" else "")
            LoopKind.MISSED_CALL -> "Call back $who" + (if (count > 1) " ($count missed calls)" else " (missed call)")
            LoopKind.THEIR_PROMISE -> "$who's promise: $what"
            LoopKind.I_ASKED -> "You asked $who: \"$what\" ($age)"
        }
        return if (probablyDone) "$line, probably done?" else line
    }

    companion object {
        internal const val DAY = 86_400_000L

        /** The id of a promise loop: the promise's own id changes when its memory is analysed again, its words and direction do not. */
        fun promiseId(itemId: String, direction: String, what: String): String {
            val kind = if (direction == "mine") LoopKind.MY_PROMISE else LoopKind.THEIR_PROMISE
            return "${kind.wire}:$itemId:${hash(direction + "\n" + what)}"
        }

        internal fun hash(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Which loops [OpenLoops.list] returns. [side]: one tab only. [personId]: one person's page. [includeLocal]: the missed calls (D142)
 * come only when asked for; Engram's own screens ask, and anything else (the brief notifications of part 5, anything that may leave the
 * screen) gets the default, false (D181). [allowed]: the sensitivities that may be shown (a brief on the lock screen may want fewer).
 */
data class LoopFilter(
    val side: LoopSide? = null,
    val personId: String? = null,
    val includeLocal: Boolean = false,
    val allowed: Set<Sensitivity> = Sensitivity.entries.toSet(),
    val includeSnoozed: Boolean = false,
)

/** The loops of one person (or of one caller Engram cannot name a person for), in the order of their most pressing loop. */
data class LoopGroup(val key: String, val personId: String?, val name: String?, val loops: List<OpenLoop>)

/** The result of [OpenLoops.list]: in order, with the counts a brief needs. */
data class LoopList(val loops: List<OpenLoop>) {
    val count: Int get() = loops.size
    val iOwe: Int get() = loops.count { it.side == LoopSide.I_OWE }
    val owedToMe: Int get() = loops.count { it.side == LoopSide.OWED_TO_ME }

    /** Grouped by person; groups in the order of their first loop, loops in order inside. */
    fun byPerson(): List<LoopGroup> {
        val groups = LinkedHashMap<String, MutableList<OpenLoop>>()
        for (l in loops) groups.getOrPut(groupKey(l)) { ArrayList() }.add(l)
        return groups.map { (k, ls) -> LoopGroup(k, ls.first().personId, ls.firstNotNullOfOrNull { it.personName }, ls) }
    }

    companion object {
        fun groupKey(l: OpenLoop): String = when {
            l.personId != null -> "person:${l.personId}"
            !l.number.isNullOrBlank() -> "number:${io.github.namanwtf.engram.core.calls.CallRules.matchKey(l.number)}"
            !l.personName.isNullOrBlank() -> "name:${io.github.namanwtf.engram.core.search.Text.normName(l.personName)}"
            else -> "none"
        }
    }
}

/**
 * The order of open loops: the single hook for the ranking. The store sets "What matters" (part 6, [MattersRanker]); [DueAndAge] is the
 * plain order underneath it, and the order of a store without it.
 */
fun interface LoopRanker {
    fun rank(loops: List<OpenLoop>, now: Long): List<OpenLoop>
}

/**
 * Due date and age (D185): a loop with a date counts from its date, one without from two days after it began (a question from yesterday
 * is about as pressing as something due tomorrow); earlier first. Loops that are probably done go last.
 */
object DueAndAge : LoopRanker {
    const val UNDATED_GRACE_MS = 2 * OpenLoop.DAY

    override fun rank(loops: List<OpenLoop>, now: Long): List<OpenLoop> =
        loops.sortedWith(compareBy<OpenLoop>({ it.probablyDone }, { it.dueAt ?: (it.since + UNDATED_GRACE_MS) }, { it.since }, { it.id }))
}

/** What the person said about a loop, for the feedback of "What matters" (part 6) when it is there. */
enum class LoopVerdict { DONE, NOT_A_LOOP, SNOOZED, STILL_OPEN }
