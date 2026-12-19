package io.github.namanwtf.engram.ui.home

import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.state.PromiseEntry

/**
 * The grey line of a promise's task row on Home (D286): when it is due ("By Thu, 17 Dec, 18:00"); else, for a to-do the person wrote
 * by hand on a capture's page, the day it was added ("Added Tue, 15 Dec"); else the day it was said ("You said it Tue, 15 Dec").
 */
sealed interface PromiseLine {
    val at: Long

    /** [dayOnly]: the due names a day and no time (D315), shown as the day alone. */
    data class Due(override val at: Long, val dayOnly: Boolean = false) : PromiseLine
    data class Added(override val at: Long) : PromiseLine
    data class Said(override val at: Long) : PromiseLine

    companion object {
        fun of(p: PromiseEntry): PromiseLine? {
            p.commitment.dueAt?.let { return Due(it, p.commitment.dueDayOnly) }
            if (p.commitment.userState == UserState.KEPT) return (p.commitment.createdAt ?: p.item?.createdAt)?.let(::Added)
            return p.item?.createdAt?.let(::Said)
        }
    }
}
