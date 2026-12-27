package io.github.namanwtf.engram.core.nudge

/** A person a sendable reminder could go to (spec 2.4), with as much as the signal itself holds — never looked up. */
class NudgeRecipient(val name: String, val phone: String? = null, val email: String? = null)

/**
 * One occurrence of one signal that Engram is weighing as a reminder (spec 2.4, 5, 6). [recipients] empty means a plain reminder; a
 * non-empty list means a sendable one, to be split one per person (spec 5.3). [exempt] marks what the daily cap and fatigue never touch
 * (spec 6.6): a meeting (`event`), travel (`trip`, `booking`), or a reminder the person set a time for themselves (a to-do's `remindAt`).
 */
class NudgeCandidate(
    val signalId: String,
    val kind: String,
    val occurrenceDay: Long,
    val at: Long,
    val recipients: List<NudgeRecipient> = emptyList(),
    val exempt: Boolean = false,
)

enum class NudgeVerdict { POST, HOLD }

/**
 * One reminder the planner decided on: its stable id (spec 6.9) and whether to show it now ([NudgeVerdict.POST]) or hold it for a weekly
 * summary ([NudgeVerdict.HOLD], spec 6.6). [personKey] is set for a per-person sendable nudge, null for a plain reminder.
 */
class PlannedNudge(
    val id: String,
    val signalId: String,
    val kind: String,
    val personKey: String?,
    val occurrenceDay: Long,
    val at: Long,
    val sendable: Boolean,
    val exempt: Boolean,
    val verdict: NudgeVerdict,
    val reason: Reason,
) {
    /** Why the planner landed on its verdict. */
    enum class Reason { FRESH, FATIGUED, OVER_CAP }
}

/** How tired of a kind the person is (spec 6.6): the count of reminders of that kind let go in a row. Backed by the nudge store. */
fun interface FatigueView {
    fun ignoredStreak(kind: String): Int
}

/**
 * Turns the reminders Engram has worked out into a plan (spec 5.3, 6.6, 6.9). Pure and side-effect-free — the brain the worker runs, with
 * no posting, no Atom call and no permission: it only decides what each reminder's id is and whether it is shown now or held back.
 *
 * - **Split per person (5.3), with a guard (6.9).** A sendable candidate becomes one nudge per person, each with that person's stable key,
 *   so each reaches exactly one recipient. If two of its people fold to the same key (same name, no phone or email to tell them apart), the
 *   planner falls back to a single plain reminder rather than guess — never a message sent to the wrong person.
 * - **Fatigue (6.6).** A kind the person has let go [HOLD_AFTER_IGNORED] times in a row is held to the weekly summary.
 * - **Daily cap (6.6).** At most [cap] shown a day. Exempt kinds are never counted and never held, and so are shown even past the cap.
 * - **Turned off (6).** A kind the person turned off yields no reminder at all.
 */
object NudgePlanner {
    const val HOLD_AFTER_IGNORED = 5
    const val DEFAULT_DAILY_CAP = 4

    /**
     * @param postedToday how many non-exempt reminders were already shown today (from the store's `countPosted`), which counts against [cap]
     * @param kindsOff the kinds the person has turned off; a turned-off kind yields nothing at all, exempt or not (an explicit "off" wins
     *   over the 6.6 exemption, which only governs fatigue and the cap)
     *
     * Candidates are expected to be unique by signal id (a signal id is already the source, kind and day — spec 2.4); the planner does not
     * dedupe, so a repeated candidate would plan a repeated id.
     */
    fun plan(
        candidates: List<NudgeCandidate>,
        fatigue: FatigueView,
        postedToday: Int,
        cap: Int = DEFAULT_DAILY_CAP,
        kindsOff: Set<String> = emptySet(),
    ): List<PlannedNudge> {
        var shownNonExempt = postedToday
        val out = ArrayList<PlannedNudge>()
        // a total order, so the plan (and any cap cut-off between two reminders) never depends on the order the candidates came in
        val ordered = candidates.sortedWith(compareBy({ it.at }, { it.signalId }, { it.kind }, { it.occurrenceDay })).filter { it.kind !in kindsOff }
        for (c in ordered) {
            val fatigued = !c.exempt && fatigue.ignoredStreak(c.kind) >= HOLD_AFTER_IGNORED
            for ((personKey, sendable) in splits(c)) {
                val verdict: NudgeVerdict
                val reason: PlannedNudge.Reason
                when {
                    c.exempt -> { verdict = NudgeVerdict.POST; reason = PlannedNudge.Reason.FRESH }
                    fatigued -> { verdict = NudgeVerdict.HOLD; reason = PlannedNudge.Reason.FATIGUED }
                    shownNonExempt >= cap -> { verdict = NudgeVerdict.HOLD; reason = PlannedNudge.Reason.OVER_CAP }
                    else -> { verdict = NudgeVerdict.POST; reason = PlannedNudge.Reason.FRESH; shownNonExempt++ }
                }
                out += PlannedNudge(
                    NudgeId.of(c.signalId, c.kind, c.occurrenceDay, personKey),
                    c.signalId, c.kind, personKey, c.occurrenceDay, c.at, sendable, c.exempt, verdict, reason,
                )
            }
        }
        return out
    }

    /**
     * How a candidate splits (spec 5.3): one entry per distinct person for a sendable nudge, or a single plain reminder (`null` key) when
     * there are no recipients, or when two of them fold to one key (6.9) — the guard that keeps a send from reaching the wrong person.
     * Keys come back sorted, so a plan does not depend on the order `people` happened to be in (2.4).
     */
    private fun splits(c: NudgeCandidate): List<Pair<String?, Boolean>> {
        if (c.recipients.isEmpty()) return listOf(null to false)
        val keys = c.recipients.map { NudgeId.personKey(it.name, it.phone, it.email) }
        if (keys.toSet().size != keys.size) return listOf(null to false)
        return keys.sorted().map { it to true }
    }
}
