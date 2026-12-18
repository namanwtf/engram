package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.UserState

/**
 * What a capture's page shows of its commitments (D281). TO-DOS: the person's own ("mine"), open ones first, then the ticked-off ones,
 * each group in the order they were kept. Others' promises ("theirs") are not the person's to do: they are under "Why Engram noticed
 * this". One the person said is not one (dropped, or rejected from Open loops) is shown in neither.
 */
object ItemTodos {
    fun todos(all: List<Commitment>): List<Commitment> = all.filter { it.direction == "mine" && shown(it) }.sortedBy { if (it.state == "done") 1 else 0 }

    fun othersPromises(all: List<Commitment>): List<Commitment> = all.filter { it.direction != "mine" && shown(it) }

    /** Written by the person on the page, not found in the text. */
    fun handWritten(c: Commitment): Boolean = c.userState == UserState.KEPT

    private fun shown(c: Commitment) = c.state != "dropped" && c.userState != UserState.REJECTED
}
