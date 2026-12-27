package io.github.namanwtf.engram.core.nudge

/**
 * One reminder Engram worked out and where it stands (spec/cosmos-link-v1-memory.md sections 5, 6.6 and 6.9). It keeps state only: not
 * the title and not the person, since the live signal carries those when it is posted, and [id] already stands for the one person it is
 * for. The display is re-made from the signal at post time; this row only remembers that the reminder happened and what became of it, so
 * a restored phone does not nudge again for one already answered.
 */
data class Nudge(
    /** The stable nudge id (spec 6.9), `n_` + 26 characters. See [NudgeId]. */
    val id: String,
    /** The signal it came from (spec 2.4), `sg_` + 26 characters. */
    val signalId: String,
    /** The signal's kind, e.g. `event`, `birthday`. Fatigue is counted per kind (spec 6.6). */
    val kind: String,
    /** The UTC epoch-day of the occurrence, part of what [id] is built from. */
    val occurrenceDay: Long,
    /** When the occurrence starts, epoch milliseconds. */
    val at: Long,
    val state: NudgeState,
    /** How it ended, once it did (spec 6.6). Null while it is still [NudgeState.PENDING] or [NudgeState.POSTED]. */
    val outcome: NudgeOutcome?,
    /** Atom's `preparedId` for it (spec 5.1), once Engram has asked Atom to prepare it. */
    val preparedId: String?,
    /** Atom's `taskId` for it (spec 5.3), once Engram has handed it over. */
    val taskId: String?,
    /** When to post it again inside the early window (spec 5.3), or null. */
    val retryAt: Long?,
    val postedAt: Long?,
    val answeredAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Where a reminder is in its life. Posting and ending each happen once: the first ending wins (spec 6.9). */
enum class NudgeState(val wire: String) {
    /** Worked out, not yet shown. */
    PENDING("pending"),
    /** Shown to the person (as a notification, or handed to Atom to send). */
    POSTED("posted"),
    /** Over: the person answered it, let it go, or it ran out ([Nudge.outcome] says which). */
    ENDED("ended"),
    /** Held back as part of a weekly summary instead of shown on its own (spec 6.6). */
    HELD("held"),
    /** Dropped before it was shown (e.g. the note behind it was forgotten). */
    CANCELLED("cancelled"),
    /** Its time passed without it being shown. */
    EXPIRED("expired");

    companion object {
        fun of(wire: String): NudgeState = entries.firstOrNull { it.wire == wire } ?: error("unknown nudge state '$wire'")
    }
}

/**
 * How a reminder ended, and what that means for fatigue (spec 6.6): a tap or a done [resets] the kind's ignored streak; a swipe, a
 * dismissal or no answer counts as [ignored]; "not now" counts as neither, so putting one off never eases a kind off on its own.
 */
enum class NudgeOutcome(val wire: String, val ignored: Boolean, val resets: Boolean) {
    /** The person opened it. */
    TAP("tap", ignored = false, resets = true),
    /** The thing behind it was marked done. */
    DONE("done", ignored = false, resets = true),
    /** The person dismissed it. */
    DISMISSED("dismissed", ignored = true, resets = false),
    /** The person swiped it away. */
    SWIPE("swipe", ignored = true, resets = false),
    /** It went unanswered for as long as it lasted. */
    NONE("none", ignored = true, resets = false),
    /** The person chose "not now". */
    NOT_NOW("not_now", ignored = false, resets = false);

    companion object {
        fun of(wire: String): NudgeOutcome = entries.firstOrNull { it.wire == wire } ?: error("unknown nudge outcome '$wire'")
    }
}
