package io.github.namanwtf.engram.core.calls

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.WordEdge
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallPresentation
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SensitivityRules

/**
 * One row of the phone's call log, as plain values (the Android reader maps the provider's columns to this). [type] is the call log's
 * own number (`CallLog.Calls.TYPE`). [cachedName] is the name the phone's dialer wrote into the call log, when it wrote one.
 */
data class CallLogRow(
    val id: Long, val number: String, val cachedName: String?, val type: Int, val date: Long, val durationS: Long,
    val presentation: Int = CallRules.PRESENTATION_ALLOWED,
)

/**
 * Where the next read of the call log starts (D140): the time of the newest call seen ([date]) and the highest row id seen ([lastId]),
 * so a call written late (a long call ends, and is logged, after a later short one) is still read. [floor]: nothing older than this is
 * read again (set by forgetting the call log, so the forgotten calls of the last minutes do not come back through the overlap).
 */
data class CallCursor(val date: Long? = null, val lastId: Long? = null, val floor: Long? = null) {
    fun encode(): String = listOf(date ?: "", lastId ?: "", floor ?: "").joinToString("|")

    companion object {
        fun decode(s: String?): CallCursor {
            if (s.isNullOrBlank()) return CallCursor()
            if ('|' !in s) return CallCursor(date = s.toLongOrNull()) // the first form: the time only
            val p = s.split('|')
            return CallCursor(p.getOrNull(0)?.toLongOrNull(), p.getOrNull(1)?.toLongOrNull(), p.getOrNull(2)?.toLongOrNull())
        }
    }
}

/** A call that went to no one and still waits for an answer: a "call back" open loop for the people pages (part 7). */
data class CallBack(val itemId: String, val number: String, val name: String?, val at: Long, val missedCount: Int)

/** What a call becomes (D140): its kind, its sensitivity, the capture that goes through the normal path, and the call-back rule. */
object CallRules {
    const val CONSENT = "call_log"

    // CallLog.Calls.TYPE values (Android): only these are kept; blocked calls and calls answered on another device are not
    const val TYPE_INCOMING = 1
    const val TYPE_OUTGOING = 2
    const val TYPE_MISSED = 3
    const val TYPE_VOICEMAIL = 4
    const val TYPE_REJECTED = 5
    const val TYPE_BLOCKED = 6
    const val TYPE_ANSWERED_EXTERNALLY = 7

    /** The longest number and name kept (a call log row is written by the dialer app; it is bounded like anything a source says). */
    const val MAX_NUMBER_CHARS = 64
    const val MAX_NAME_CHARS = 200

    /** How far back the first read of the call log goes (after switching it on for the first time). */
    const val FIRST_READ_DAYS = 30L

    /** A read starts this much before the newest call seen, so a call the dialer wrote late is not missed (the source key dedups). */
    const val READ_OVERLAP_MS = 10L * 60_000

    /**
     * The earliest call time a read asks for, from the cursor kept in the memory (no time yet: the first read, 30 days back); never
     * before the cursor's floor. Rows with an id above [CallCursor.lastId] are read too, back to [readFloor].
     */
    fun readFrom(cursor: CallCursor, now: Long): Long {
        val from = cursor.date?.let { it - READ_OVERLAP_MS } ?: (now - FIRST_READ_DAYS * 86_400_000L)
        return maxOf(from, cursor.floor ?: Long.MIN_VALUE)
    }

    /** How far before the newest call seen a row logged late (a higher id) may begin: a call is not longer than a day. */
    const val LATE_LOG_MS = 24L * 3_600_000

    /**
     * No row older than this is read, whatever its id: the cursor's floor, and a day before the newest call seen (30 days back with
     * no time yet). A dialer that restores years of call log gives every old call a new id; none of them is taken in.
     */
    fun readFloor(cursor: CallCursor, now: Long): Long {
        val late = cursor.date?.let { it - LATE_LOG_MS } ?: (now - FIRST_READ_DAYS * 86_400_000L)
        return maxOf(late, cursor.floor ?: Long.MIN_VALUE)
    }

    // CallLog.Calls.NUMBER_PRESENTATION values (Android); older dialers wrote "-1", "-2" or "-3" as the number instead
    const val PRESENTATION_ALLOWED = 1
    const val PRESENTATION_RESTRICTED = 2
    const val PRESENTATION_UNKNOWN = 3
    const val PRESENTATION_PAYPHONE = 4

    /** What the network said about the caller's number, from the presentation column or the placeholder numbers. */
    fun presentation(raw: Int, number: String): CallPresentation = when {
        raw == PRESENTATION_RESTRICTED -> CallPresentation.HIDDEN
        raw == PRESENTATION_UNKNOWN -> CallPresentation.UNKNOWN
        raw == PRESENTATION_PAYPHONE -> CallPresentation.PAYPHONE
        number.trim() == "-2" -> CallPresentation.HIDDEN
        number.trim() == "-3" -> CallPresentation.PAYPHONE
        number.trim() == "-1" || number.isBlank() -> CallPresentation.UNKNOWN
        else -> CallPresentation.ALLOWED
    }

    /** How long a missed call stays a call-back candidate. */
    const val CALL_BACK_WINDOW_MS = 7L * 24 * 3_600_000

    fun type(raw: Int): CallType? = when (raw) {
        TYPE_INCOMING -> CallType.INCOMING
        TYPE_OUTGOING -> CallType.OUTGOING
        TYPE_MISSED -> CallType.MISSED
        TYPE_VOICEMAIL -> CallType.VOICEMAIL
        TYPE_REJECTED -> CallType.REJECTED
        else -> null // blocked, answered on another device, anything a later Android adds
    }

    private val SHORT_CODE = Regex("""\p{Nd}{3,6}""")
    // Latin edges, not `\b`: "SBIबैंक" and "OTPसेवा" read the same on the phone as in the tests (D410)
    private val SERVICE_NAME =
        Regex("""(?i)${WordEdge.LATIN_BEFORE}(bank|otp|upi|credit card|debit card|card services|netbanking|net banking)${WordEdge.LATIN_AFTER}|बैंक|ओटीपी""")

    /**
     * A bank's or a code service's short number (3 to 6 digits, no country code), or a name the rules or the bank words call private,
     * makes a call `sensitive`; every other call is `personal` (D140).
     */
    fun sensitivity(number: String, name: String?): Sensitivity {
        val digits = number.filter { !it.isWhitespace() && it != '-' }
        if (SHORT_CODE.matches(digits)) return Sensitivity.SENSITIVE
        val n = name.orEmpty()
        if (n.isNotBlank() && (SERVICE_NAME.containsMatchIn(n) || SensitivityRules.classify(n, Sensitivity.PERSONAL) == Sensitivity.SENSITIVE)) return Sensitivity.SENSITIVE
        return Sensitivity.PERSONAL
    }

    /** The key of a call in the call log: its row id and its time (an id can be reused after the log is cleared). */
    fun sourceKey(row: CallLogRow) = "call:${row.id}:${row.date}"

    /**
     * The capture of one call log row, or null for a row that is not kept (blocked, answered elsewhere, a time Android does not give).
     * The text holds the name and the number so Engram's own search finds the call. The name stays with the call (`calls`): it is not
     * the item's sender and never joins the people graph, which other items and other apps share (D142). No extraction rule runs on it.
     * A number the network withheld is kept empty, with its presentation, never as the "-2" some dialers write.
     */
    fun capture(row: CallLogRow): NewCapture? {
        val type = type(row.type) ?: return null
        if (row.date <= 0) return null
        val shown = presentation(row.presentation, row.number)
        val number = if (shown == CallPresentation.ALLOWED) clean(row.number).take(MAX_NUMBER_CHARS) else ""
        val name = row.cachedName?.let(::clean)?.take(MAX_NAME_CHARS)?.takeIf { it.isNotBlank() && it != number }
        val details = CallDetails(number, name, type, row.date, row.durationS.coerceAtLeast(0), shown)
        // no sender: a name in the people graph would be shared with every item that names the same person, and reach other apps
        return NewCapture(
            source = CaptureSource.CALL_LOG, kind = ItemKind.CALL,
            text = textOf(name, number),
            createdAt = row.date, sensitivity = sensitivity(number, name),
            direction = if (type == CallType.OUTGOING) Direction.OUTGOING else Direction.INCOMING,
            actor = CONSENT, sourceKey = sourceKey(row), call = details,
        )
    }

    /** The text of a call item: the name and the number, so Engram's own search finds it (no other app's search ever does, D142). */
    fun textOf(name: String?, number: String): String = listOfNotNull(name, number.ifBlank { null }).joinToString(" ")

    /** The number without control characters or surrounding space. */
    private fun clean(s: String): String = s.filter { !it.isISOControl() }.trim()

    /** The part of a number two spellings of it share: its digits, the last ten of them (so "+91 98765 43210" and "098765 43210" match). */
    fun matchKey(number: String): String = number.filter { it.isDigit() }.takeLast(10)

    /**
     * The missed calls still waiting for an answer (newest first): a missed call (or voicemail) from a number that has not been called
     * back since, and has not called again and been answered, within [CALL_BACK_WINDOW_MS]. Several missed calls from one number are one
     * candidate. Sensitive calls (a bank's short code) and hidden numbers are never candidates. [calls] are (item id, call, sensitivity).
     */
    fun callBacks(calls: List<Triple<String, CallDetails, Sensitivity>>, now: Long): List<CallBack> {
        val byNumber = calls.filter { matchKey(it.second.number).length >= 7 }.groupBy { matchKey(it.second.number) }
        val out = ArrayList<CallBack>()
        for ((_, list) in byNumber) {
            val sorted = list.sortedBy { it.second.startedAt }
            val lastAnswer = sorted.lastOrNull { (_, c, _) -> c.type == CallType.OUTGOING || (c.type == CallType.INCOMING && c.durationS > 0) }?.second?.startedAt ?: Long.MIN_VALUE
            val open = sorted.filter { (_, c, s) -> c.missed && c.startedAt > lastAnswer && s != Sensitivity.SENSITIVE && now - c.startedAt in 0..CALL_BACK_WINDOW_MS }
            val latest = open.lastOrNull() ?: continue
            out += CallBack(latest.first, latest.second.number, open.mapNotNull { it.second.name }.lastOrNull(), latest.second.startedAt, open.size)
        }
        return out.sortedByDescending { it.at }
    }
}
