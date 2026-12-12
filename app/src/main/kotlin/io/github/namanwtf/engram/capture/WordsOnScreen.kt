package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.AppPrefs

/**
 * The times at which the backup words were on screen (D100), so the screenshot watcher never files a screenshot of them into the
 * memory: a screenshot taken while they were shown, or within [GRACE_MS] after, is skipped for good. Start and end times only, in
 * milliseconds; nothing about the words. While the words are shown the window is renewed every minute and reaches [LEASE_MS] ahead, so
 * a process that dies with the words on screen stops skipping screenshots soon after. Windows older than [KEEP_MS] are dropped.
 */
data class WordsWindows(val windows: List<Pair<Long, Long>> = emptyList()) {

    /** The words are on screen at [now]: the open window reaches [LEASE_MS] ahead, or a new one starts. */
    fun shown(now: Long): WordsWindows {
        val last = windows.lastOrNull()
        val next = if (last != null && last.second >= now) windows.dropLast(1) + (last.first to maxOf(last.second, now + LEASE_MS))
        else windows + (now to now + LEASE_MS)
        return WordsWindows(next).pruned(now)
    }

    /** The words left the screen at [now]: the open window ends [GRACE_MS] later (a screenshot is written a moment after it is taken). */
    fun hidden(now: Long): WordsWindows {
        val last = windows.lastOrNull() ?: return this
        if (last.second < now) return pruned(now)
        return WordsWindows(windows.dropLast(1) + (last.first to now + GRACE_MS)).pruned(now)
    }

    /**
     * Whether a screenshot added at [addedSeconds] (MediaStore's DATE_ADDED, in seconds) may show the words. A second holds up to 999 ms,
     * so a shot in the same second as the start counts.
     */
    fun covers(addedSeconds: Long): Boolean {
        val start = addedSeconds * 1000
        return windows.any { (from, until) -> start + 999 >= from && start <= until }
    }

    private fun pruned(now: Long) = WordsWindows(windows.filter { it.second >= now - KEEP_MS }.takeLast(MAX))

    fun encode(): String = windows.joinToString(",") { "${it.first}-${it.second}" }

    companion object {
        const val LEASE_MS = 2 * 60_000L
        const val GRACE_MS = 30_000L
        const val KEEP_MS = 7 * 24 * 3_600_000L
        private const val MAX = 16

        /** The stored form; anything unreadable is dropped (then nothing is skipped for it, as before the words were ever shown). */
        fun decode(s: String): WordsWindows = WordsWindows(
            s.split(',').mapNotNull { part ->
                val (a, b) = part.split('-').takeIf { it.size == 2 } ?: return@mapNotNull null
                val from = a.toLongOrNull() ?: return@mapNotNull null
                val until = b.toLongOrNull() ?: return@mapNotNull null
                if (until >= from) from to until else null
            },
        )
    }
}

/** [WordsWindows] of this phone: in memory, and in plain prefs so a scan in a later process still knows. */
object WordsOnScreen {
    @Volatile private var cached: WordsWindows? = null

    private fun load(prefs: AppPrefs): WordsWindows = cached ?: WordsWindows.decode(prefs.wordsShown).also { cached = it }

    @Synchronized fun shown(prefs: AppPrefs, now: Long = System.currentTimeMillis()) = save(prefs, load(prefs).shown(now))

    @Synchronized fun hidden(prefs: AppPrefs, now: Long = System.currentTimeMillis()) = save(prefs, load(prefs).hidden(now))

    fun covers(prefs: AppPrefs, addedSeconds: Long): Boolean = load(prefs).covers(addedSeconds)

    private fun save(prefs: AppPrefs, w: WordsWindows) { cached = w; prefs.wordsShown = w.encode() }
}
