package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.nudge.Nudge
import io.github.namanwtf.engram.core.nudge.NudgeOutcome
import io.github.namanwtf.engram.core.nudge.NudgeState

/**
 * The reminders Engram worked out and what became of them (schema 17, D458; spec/cosmos-link-v1-memory.md sections 5, 6.6 and 6.9), the
 * state the nudge worker reads to decide when to ease off (6.6) and to not nudge twice for the same reminder, on this phone or a restored
 * one. All under the store's lock.
 *
 * A reminder is posted once and ends once: [markPosted] and [markEnded] only ever act on a reminder that has not got past that step, so a
 * second tap, a retry or a second device cannot overwrite the first answer (6.9). What a reminder says, and who it is for, is re-made from
 * the live signal when it is posted; this store keeps no title and no person, only the [Nudge.id] that already stands for them.
 */
class NudgeStore(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * Writes down a reminder Engram has worked out, if it is not written down already (the [id] is stable, so the same reminder is only
     * ever one row). Returns whether this call added it.
     */
    fun record(id: String, signalId: String, kind: String, occurrenceDay: Long, at: Long, state: NudgeState = NudgeState.PENDING): Boolean =
        synchronized(store.lock) {
            val now = store.now()
            db.execute(
                "INSERT OR IGNORE INTO nudges(id, signal_id, kind, occurrence_day, at, state, created_at, updated_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(id, signalId, kind, occurrenceDay, at, state.wire, now, now),
            ) > 0
        }

    fun get(id: String): Nudge? = synchronized(store.lock) {
        db.queryOne("SELECT $COLS FROM nudges WHERE id = ?", listOf(id)) { it.toNudge() }
    }

    /** Marks a reminder posted, keeping the first time it was posted. Returns whether this call did it (false if it was posted already). */
    fun markPosted(id: String, at: Long): Boolean = synchronized(store.lock) {
        db.execute(
            "UPDATE nudges SET state = 'posted', posted_at = ?, updated_at = ? WHERE id = ? AND state = 'pending'",
            listOf(at, store.now(), id),
        ) > 0
    }

    /**
     * Ends a reminder with how it went ([outcome]), but only if it was still open ([NudgeState.PENDING] or [NudgeState.POSTED]): the
     * first ending wins (spec 6.9), so a later swipe never undoes an earlier tap, and a sweep marking it unanswered never undoes a real
     * answer. Returns whether this call ended it.
     */
    fun markEnded(id: String, outcome: NudgeOutcome, at: Long): Boolean = synchronized(store.lock) {
        db.execute(
            "UPDATE nudges SET state = 'ended', outcome = ?, answered_at = ?, updated_at = ? WHERE id = ? AND state IN ('pending', 'posted')",
            listOf(outcome.wire, at, store.now(), id),
        ) > 0
    }

    /**
     * Writes down Atom's `preparedId` for a reminder (spec 5.1), once Engram has asked Atom to prepare its message or brief. Only while the
     * reminder is still open ([NudgeState.PENDING] or [NudgeState.POSTED]) — there is nothing to prepare once it has ended — so a late
     * answer that already ended it is never re-opened. Returns whether this call wrote it.
     */
    fun markPrepared(id: String, preparedId: String): Boolean = synchronized(store.lock) {
        db.execute(
            "UPDATE nudges SET prepared_id = ?, updated_at = ? WHERE id = ? AND state IN ('pending', 'posted')",
            listOf(preparedId, store.now(), id),
        ) > 0
    }

    /**
     * Writes down what came back from handing a reminder to Atom (spec 5.3): its `taskId` once Atom started the task, and/or a [retryAt] to
     * post it again inside the early window when Atom failed early. Only while the reminder is still open, like [markPrepared]; the
     * orchestrator records the person's own outcome (a Send tap, say) separately through [markEnded]. Returns whether this call wrote it.
     */
    fun markHandedOver(id: String, taskId: String?, retryAt: Long?): Boolean = synchronized(store.lock) {
        db.execute(
            "UPDATE nudges SET task_id = ?, retry_at = ?, updated_at = ? WHERE id = ? AND state IN ('pending', 'posted')",
            listOf(taskId, retryAt, store.now(), id),
        ) > 0
    }

    /**
     * How many reminders of [kind] the person has let go in a row, most recent first, since the last one they answered (spec 6.6). A tap
     * or a done stops the count; a "not now" is passed over, counting as neither. Five is where section 6.6 holds the kind back to a
     * weekly summary.
     */
    fun ignoredStreak(kind: String): Int = synchronized(store.lock) {
        var streak = 0
        val outcomes = db.query(
            "SELECT outcome FROM nudges WHERE kind = ? AND state = 'ended' AND outcome IS NOT NULL ORDER BY answered_at DESC, id DESC",
            listOf(kind),
        ) { NudgeOutcome.of(it.getString(0)) }
        for (o in outcomes) {
            if (o.resets) break
            if (o.ignored) streak++ // a "not now" is neither: passed over, the streak carries on
        }
        streak
    }

    /**
     * How many reminders were posted in `[from, to)` (epoch milliseconds) whose kind is not in [excludeKinds], for the daily cap of spec
     * 6.6. The cap counts only the kinds it governs, so the caller passes the exempt kinds (`event`, `trip`, `booking`) here; which kinds
     * are exempt is the worker's rule, not this store's. A reminder the person set a time for is exempt by how its candidate is built, not
     * by its kind, so a caller that mixes such reminders into an otherwise-counted kind cannot lean on this filter alone.
     */
    fun countPosted(from: Long, to: Long, excludeKinds: Set<String> = emptySet()): Int = synchronized(store.lock) {
        if (excludeKinds.isEmpty()) {
            db.count("SELECT COUNT(*) FROM nudges WHERE posted_at >= ? AND posted_at < ?", listOf(from, to)).toInt()
        } else {
            val holes = excludeKinds.joinToString(",") { "?" }
            db.count(
                "SELECT COUNT(*) FROM nudges WHERE posted_at >= ? AND posted_at < ? AND kind NOT IN ($holes)",
                listOf(from, to) + excludeKinds.toList(),
            ).toInt()
        }
    }

    private fun Row.toNudge() = Nudge(
        id = getString(0),
        signalId = getString(1),
        kind = getString(2),
        occurrenceDay = getLong(3),
        at = getLong(4),
        state = NudgeState.of(getString(5)),
        outcome = getStringOrNull(6)?.let(NudgeOutcome::of),
        preparedId = getStringOrNull(7),
        taskId = getStringOrNull(8),
        retryAt = getLongOrNull(9),
        postedAt = getLongOrNull(10),
        answeredAt = getLongOrNull(11),
        createdAt = getLong(12),
        updatedAt = getLong(13),
    )

    private companion object {
        const val COLS = "id, signal_id, kind, occurrence_day, at, state, outcome, prepared_id, task_id, retry_at, posted_at, answered_at, created_at, updated_at"
    }
}
