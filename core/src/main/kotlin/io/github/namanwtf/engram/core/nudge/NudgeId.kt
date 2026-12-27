package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.Ids

/**
 * The id of a nudge (spec 6.9): `n_` + 26 characters derived from the signal id, the kind, the local day of the occurrence and,
 * for a nudge split to one person (spec 5.3), a stable key for that person. It is the `id` of `agent.prepare` and `agent.act`.
 *
 * The id is the same for the same nudge on every device restored from the same memory, so once a tap starts the task a second tap,
 * a retry or a second device reaches the same `taskId` and Engram can mark the nudge answered and cancel its other copies. For that
 * reason nothing device-local goes into it: the day is the UTC day the occurrence starts (as the signal id is, spec 2.4), and the
 * person is keyed by their own fields, never by their position in `people` (whose order the contract does not fix).
 */
object NudgeId {
    /**
     * [signalId] is the signal's stable id (spec 2.4). [localDay] is the UTC day the occurrence starts (`epochDay`). [personKey] is
     * null for a whole-signal nudge, or [personKey] of the one recipient when the nudge is split per person (spec 5.3).
     */
    fun of(signalId: String, kind: String, localDay: Long, personKey: String? = null): String =
        "n_" + Ids.stable26(signalId, kind, localDay.toString(), personKey ?: "")

    /**
     * A stable key for the one person a sendable nudge goes to (spec 6.9): their `name`, with `phone` and `email` folded in when the
     * signal holds them, so two people who share a name *and* a phone or email still get distinct nudge ids, and the same person keeps
     * one id whatever their place in `people`. Surrounding space and letter case do not count ([lowercase] is locale-invariant). Absent
     * fields fold in as empty, so a key stays the same whether or not the signal carried a phone or an email. The field separator `|` is
     * stripped from each field, so a stray `|` in a malformed phone or email cannot shift the field boundaries and alias two people.
     *
     * It is deliberately **not injective over people**: two different people who share a name and carry no phone or email (common, since
     * Engram has no contacts permission — spec 2.4) get the same key, hence the same nudge id. The layer that splits a signal per person
     * (spec 5.3) must therefore guard against two recipients collapsing to one key (fall back to a whole-signal nudge), so that
     * "first answer wins" (6.9) never silently cancels a second person's reminder. That guard lives with the split, not here.
     */
    fun personKey(name: String, phone: String? = null, email: String? = null): String =
        listOf(name, phone ?: "", email ?: "").joinToString("|") { it.trim().lowercase().replace("|", "") }
}
