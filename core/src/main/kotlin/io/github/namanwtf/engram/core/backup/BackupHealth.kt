package io.github.namanwtf.engram.core.backup

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * How the automatic backup is doing, from what the app keeps in plain preferences (D135). This is the small API the health checks
 * (program part 1) and Settings > Backup read: no Android types, no keys, nothing from the memory.
 */
object BackupHealth {
    /** After this many days without a good backup, the backup is late (shown as a problem). */
    const val LATE_AFTER_DAYS = 3

    enum class Status {
        /** No folder is chosen: automatic backup is off. */
        OFF,
        /** A folder is chosen, but Engram does not keep the backup words, so it cannot write a backup by itself. */
        NEEDS_WORDS,
        /** A folder is chosen, and no backup has been written yet. */
        NEVER,
        /** The last good backup is less than [LATE_AFTER_DAYS] days old. */
        CURRENT,
        /** The last good backup is [LATE_AFTER_DAYS] days old or older. */
        LATE,
    }

    /**
     * Whole calendar days in [zone] since the last good backup ([lastGoodAt], milliseconds): 0 today, 1 yesterday. Null when there has
     * been none. A time after [now] (the clock was moved back) counts as today.
     */
    fun lastBackupAgeDays(lastGoodAt: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int? {
        if (lastGoodAt == null || lastGoodAt <= 0L) return null
        val then = Instant.ofEpochMilli(lastGoodAt).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(then, today).coerceAtLeast(0L).toInt()
    }

    /**
     * An automatic backup is due: none has been written on this calendar day (at most one a day, D133). A last backup that seems to be
     * in the future (the clock was moved back) does not hold a new one back.
     */
    fun isDue(lastGoodAt: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (lastGoodAt == null || lastGoodAt <= 0L || lastGoodAt > now) return true
        return lastBackupAgeDays(lastGoodAt, now, zone)!! >= 1
    }

    fun status(folderChosen: Boolean, wordsKept: Boolean, lastGoodAt: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): Status {
        if (!folderChosen) return Status.OFF
        if (!wordsKept) return Status.NEEDS_WORDS
        val age = lastBackupAgeDays(lastGoodAt, now, zone) ?: return Status.NEVER
        return if (age >= LATE_AFTER_DAYS) Status.LATE else Status.CURRENT
    }
}
