package io.github.namanwtf.engram

/**
 * When the app lock falls, without Android in it so it can be tested: [EngramApp] feeds it the clock, the person's lock delay and
 * whether the memory is open, and carries out the answer with a main-thread timer (no wake lock, no alarm). Main thread only.
 *
 * A system screen that Engram opens itself (the file picker of an export or a restore, the screen-lock confirmation where the in-app
 * biometric prompt cannot be used) is not "leaving" for at most [grace] ms: the lock waits that long at least, even with "lock at
 * once" chosen. When that screen answers while Engram is still in the background, the normal delay applies again, counted from when
 * Engram was left. See docs/decisions.md D95.
 */
class LockTiming(private val grace: Long = SYSTEM_SCREEN_GRACE_MS) {
    sealed interface Action {
        /** Leave any timer as it is. */
        data object Keep : Action
        /** Lock now (and drop any timer). */
        data object LockNow : Action
        /** Replace any timer by one that locks in [ms]. */
        data class LockIn(val ms: Long) : Action
        /** Drop any timer; stay open. */
        data object Cancel : Action
    }

    private var leftAt = 0L
    /** The delay that applied when Engram was left (the grace included). */
    private var leftDelay = 0L
    private var systemScreenUntil = 0L

    fun allowSystemScreen(now: Long, forMs: Long = grace) { systemScreenUntil = now + forMs }

    /** The delay that applies if Engram is left [now]: the person's, or what is left of the grace when that is longer. */
    fun delay(now: Long, userDelay: Long): Long = if (now < systemScreenUntil) maxOf(userDelay, systemScreenUntil - now) else userDelay

    /** The main screen left the foreground. */
    fun left(now: Long, userDelay: Long, unlocked: Boolean): Action {
        leftAt = now
        if (!unlocked) return Action.Cancel
        val d = delay(now, userDelay)
        leftDelay = d
        return if (d <= 0L) Action.LockNow else Action.LockIn(d)
    }

    /**
     * The system screen answered. The grace ends; if Engram is still away, the timer posted with the grace (up to two minutes) is
     * replaced by the normal delay, less the time already away (or the lock falls now when that is used up, or the delay is "at once").
     * When Engram is in front again (the usual case: Android hands the answer over after the screen is back) nothing changes.
     */
    fun systemScreenClosed(now: Long, userDelay: Long, unlocked: Boolean): Action {
        systemScreenUntil = 0
        if (leftAt == 0L || !unlocked) return Action.Keep
        leftDelay = userDelay
        val rest = userDelay - (now - leftAt)
        return if (rest <= 0L) Action.LockNow else Action.LockIn(rest)
    }

    /** The main screen came back: lock if the delay ran out while the process was frozen (a timer does not run then), else stay open. */
    fun returned(now: Long, unlocked: Boolean): Action {
        val gone = leftAt
        leftAt = 0
        systemScreenUntil = 0
        return if (gone != 0L && unlocked && now - gone >= leftDelay) Action.LockNow else Action.Cancel
    }

    companion object {
        const val SYSTEM_SCREEN_GRACE_MS = 120_000L
        /** The settings pages "Keep Engram running" opens (D124): a maker's app-launch dialogs take longer than a picker. */
        const val SETTINGS_PAGE_GRACE_MS = 5 * 60_000L
    }
}
