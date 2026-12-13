package io.github.namanwtf.engram.core.backup

import java.time.Instant
import java.time.ZoneId

/**
 * When the daily backup job is armed (D133), as a pure function of what the app keeps in plain preferences, so it is tested without
 * a phone. The job never runs again at once after a run that did not give a backup: that would copy the whole vault again and again
 * while the phone charges.
 *
 * - A good backup: the next one waits until after local midnight (at most one a calendar day).
 * - Engram was open (the copy was dropped, or the job found it open), or another backup was running: not armed again by the run;
 *   the next lock arms it.
 * - The folder cannot be reached: not armed while it cannot. When Android still holds the folder's grant (an SD card or USB drive
 *   unplugged for a while), the next lock or app start clears that ([folderBack]) and it is tried again behind the back-off below;
 *   when the grant is gone, only choosing a folder again arms it.
 * - Anything else (stopped, a failed write or check, a database not closed): armed again only after a back-off that grows with
 *   each failure in a row: [FIRST_BACKOFF_MS], doubled each time, at most [MAX_BACKOFF_MS].
 */
object BackupSchedule {
    const val FIRST_BACKOFF_MS = 3L * 60 * 60 * 1000
    const val MAX_BACKOFF_MS = 24L * 60 * 60 * 1000

    enum class Outcome { DONE, NOT_DUE, UNLOCKED, NO_ACCESS, STOPPED, FAILED }

    /** What the schedule depends on. [retryAfter] is a time in milliseconds (0 = none); [failures] counts failures in a row. */
    data class State(val lastGoodAt: Long?, val failures: Int = 0, val retryAfter: Long = 0L, val needsFolder: Boolean = false)

    fun backoff(failures: Int): Long {
        if (failures <= 0) return 0L
        var b = FIRST_BACKOFF_MS
        repeat((failures - 1).coerceAtMost(8)) { b *= 2 }
        return b.coerceAtMost(MAX_BACKOFF_MS)
    }

    /** The state after a run that ended with [o] at [now]. A good backup's own time is set by the caller in [State.lastGoodAt]. */
    fun afterRun(s: State, o: Outcome, now: Long): State = when (o) {
        Outcome.DONE -> s.copy(failures = 0, retryAfter = 0L, needsFolder = false)
        Outcome.NOT_DUE, Outcome.UNLOCKED -> s
        Outcome.NO_ACCESS -> (s.failures + 1).let { n -> s.copy(failures = n, retryAfter = now + backoff(n), needsFolder = true) }
        Outcome.STOPPED, Outcome.FAILED -> (s.failures + 1).let { n -> s.copy(failures = n, retryAfter = now + backoff(n)) }
    }

    /**
     * The folder's grant is still held (checked at a lock or at app start): "choose the folder again" is cleared, and the job is armed
     * again behind the back-off the failure set, so a drive that comes back is used again and one that stays away is not tried often.
     */
    fun folderBack(s: State): State = if (s.needsFolder) s.copy(needsFolder = false) else s

    /** Whether the job arms itself again after a run that ended with [o] (false: the next lock, or a new folder, arms it). */
    fun rearmAfter(o: Outcome): Boolean = o != Outcome.UNLOCKED && o != Outcome.NO_ACCESS

    /**
     * How long the daily job waits from [now] before it may run (it also waits for the charger), or null when it must not be armed:
     * no folder that can be reached. Never 0 after a failure: the back-off holds it.
     */
    fun armDelay(s: State, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (s.needsFolder) return null
        val base = if (BackupHealth.isDue(s.lastGoodAt, now, zone)) 0L else untilMidnight(now, zone)
        return maxOf(base, s.retryAfter - now, 0L)
    }

    /** Milliseconds from [now] to a minute after the next local midnight. */
    fun untilMidnight(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val next = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return (next - now + 60_000L).coerceAtLeast(60_000L)
    }
}
