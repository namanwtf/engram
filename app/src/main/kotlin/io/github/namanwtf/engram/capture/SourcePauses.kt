package io.github.namanwtf.engram.capture

import android.content.Context
import androidx.core.content.edit
import java.time.Instant
import java.time.ZoneId

/**
 * The pauses of one source, as plain times (D146): "from-until" pairs, newest last, [Long.MAX_VALUE] for "until I resume". Kept for
 * [KEEP_MS] after they end, so a call made during a pause is still left out when the call log is read days later. Pure, so it is tested
 * on the JVM; [SourcePauses] keeps it in the plain preferences (times only, nothing about what was paused).
 */
data class PauseBook(val spans: List<Pair<Long, Long>> = emptyList()) {
    fun pausedAt(t: Long): Boolean = spans.any { (from, until) -> t in from until until }

    /** The end of the pause that holds [now], or null when there is none. */
    fun endAt(now: Long): Long? = spans.filter { (from, until) -> now in from until until }.maxOfOrNull { it.second }

    fun pause(now: Long, until: Long): PauseBook = PauseBook(prune(now) + (now to maxOf(until, now + 1)))

    /** Ends every pause at [now]; the times it covered stay paused. */
    fun resume(now: Long): PauseBook = PauseBook(prune(now).map { (from, until) -> if (now in from until until) from to now else from to until }.filter { it.second > it.first })

    private fun prune(now: Long) = spans.filter { it.second == Long.MAX_VALUE || it.second > now - KEEP_MS }

    fun encode(): String = spans.joinToString(";") { "${it.first}-${it.second}" }

    companion object {
        /** How long an ended pause is remembered: longer than the first read of the call log goes back. */
        const val KEEP_MS = 40L * 86_400_000L

        fun decode(s: String?): PauseBook = PauseBook(
            s.orEmpty().split(';').mapNotNull { part ->
                val a = part.substringBefore('-').toLongOrNull(); val b = part.substringAfter('-', "").toLongOrNull()
                if (a != null && b != null && b > a) a to b else null
            },
        )

        /**
         * "Until tomorrow morning": the next 06:00 in the phone's time zone. Before 06:00 that is 06:00 the same day (late at night,
         * "tomorrow morning" means the coming morning, not one more day and night); from 06:00 on, it is 06:00 the next day (D146).
         */
        fun tomorrowMorning(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
            val at = Instant.ofEpochMilli(now).atZone(zone)
            val day = if (at.hour < MORNING_HOUR) at.toLocalDate() else at.toLocalDate().plusDays(1)
            return day.atTime(MORNING_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        }

        const val MORNING_HOUR = 6
    }
}

/** The pause books of the sources that can be paused (calls and places), in the plain preferences. */
class SourcePauses(context: Context) {
    private val p = context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)

    fun book(source: String): PauseBook = PauseBook.decode(p.getString("pause_$source", null))

    private fun save(source: String, b: PauseBook) { p.edit { putString("pause_$source", b.encode()) } }

    fun pausedAt(source: String, t: Long): Boolean = book(source).pausedAt(t)

    fun endAt(source: String, now: Long): Long? = book(source).endAt(now)

    fun pause(source: String, now: Long, until: Long) = save(source, book(source).pause(now, until))

    fun resume(source: String, now: Long) = save(source, book(source).resume(now))
}
