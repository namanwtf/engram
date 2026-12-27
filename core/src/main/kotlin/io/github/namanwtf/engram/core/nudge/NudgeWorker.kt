package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.store.MemoryStore
import java.time.Instant

/**
 * Works out the reminders for a time window and writes them down (spec/cosmos-link-v1-memory.md sections 5, 6). It reads the occurrences
 * Engram already holds, turns them into candidates, lets [NudgePlanner] decide which to show and which to hold, and records each in the
 * nudge store. It does not post anything, call Atom, or need a permission — a later part reads the pending reminders and shows them.
 *
 * The one source so far is the calendar: each upcoming event becomes a plain reminder (`event`, spec 2.4), which section 6.6 never counts
 * against the daily cap and never holds back — the safest, most-wanted reminders, and the first Engram learns to give. Sources that carry
 * a person to write to (a sendable reminder, spec 5.3) come later, once it is settled which kinds send; the planner's split and its guard
 * (6.9) are ready for them. The window and when to run it are the scheduler's (a later part); the worker only needs to be handed one.
 */
class NudgeWorker(private val store: MemoryStore) {

    /**
     * Works out the window `[from, to)` and records the plan. Returns it, so the caller (and a test) can see what was decided. Safe to run
     * again over the same window: a reminder has a stable id, so recording it a second time keeps the first row ([NudgeStore.record]).
     */
    fun workOut(from: Long, to: Long, cap: Int = NudgePlanner.DEFAULT_DAILY_CAP, kindsOff: Set<String> = emptySet()): List<PlannedNudge> {
        val candidates = store.eventsBetween(from, to, SCAN).map { e ->
            val at = e.dueAt ?: 0L
            val day = Signals.dayOf(at)
            NudgeCandidate(Signals.id(e.id, "event", day), "event", day, at, exempt = "event" in CAP_EXEMPT_KINDS)
        }
        val now = store.now()
        val dayStart = Instant.ofEpochMilli(now).atZone(store.zone).toLocalDate().atStartOfDay(store.zone).toInstant().toEpochMilli()
        val fatigue = FatigueView { store.nudges.ignoredStreak(it) }
        // the cap counts only non-exempt reminders (6.6), so the exempt kinds are left out of the posted-today count
        val postedToday = store.nudges.countPosted(dayStart, now + 1, CAP_EXEMPT_KINDS)
        val plan = NudgePlanner.plan(candidates, fatigue, postedToday, cap, kindsOff)
        for (n in plan) {
            val state = if (n.verdict == NudgeVerdict.POST) NudgeState.PENDING else NudgeState.HELD
            store.nudges.record(n.id, n.signalId, n.kind, n.occurrenceDay, n.at, state)
        }
        return plan
    }

    private companion object {
        const val SCAN = 500 // the same reach as memory.upcoming (SearchEngine.POOL): a month's events sit well within it

        // The kinds the daily cap never counts and never holds (spec 6.6). A reminder the person set a time for is also exempt, but by how
        // its candidate is built rather than by its kind, so it is not listed here. The one source so far builds only `event` candidates.
        val CAP_EXEMPT_KINDS = setOf("event", "trip", "booking")
    }
}
