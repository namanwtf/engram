package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a capture's page shows as TO-DOS and what it moves under "Why Engram noticed this" (D281). */
class ItemTodosTest {
    private fun c(id: String, direction: String = "mine", state: String = "open", user: UserState = UserState.AUTO) =
        Commitment(id, "i", direction, null, "do $id", null, state, 0.9f, user)

    @Test fun theOpenOnesComeFirstThenTheTickedOnesEachInTheirOrder() {
        val all = listOf(c("a", state = "done"), c("b"), c("c", user = UserState.KEPT), c("d", state = "done", user = UserState.KEPT))
        assertEquals(listOf("b", "c", "a", "d"), ItemTodos.todos(all).map { it.id })
    }

    @Test fun othersPromisesAreNotToDos() {
        val all = listOf(c("mine"), c("theirs", direction = "theirs"))
        assertEquals(listOf("mine"), ItemTodos.todos(all).map { it.id })
        assertEquals(listOf("theirs"), ItemTodos.othersPromises(all).map { it.id })
    }

    @Test fun oneSaidNotToBeOneIsShownNowhere() {
        val all = listOf(c("dropped", state = "dropped"), c("rejected", user = UserState.REJECTED), c("theirs", direction = "theirs", state = "dropped"))
        assertTrue(ItemTodos.todos(all).isEmpty())
        assertTrue(ItemTodos.othersPromises(all).isEmpty())
    }

    @Test fun onlyAToDoWrittenOnThePageIsHandWritten() {
        assertTrue(ItemTodos.handWritten(c("k", user = UserState.KEPT)))
        assertFalse(ItemTodos.handWritten(c("a")))
        assertFalse(ItemTodos.handWritten(c("x", user = UserState.CORRECTED)), "a found one in new words is still a found one")
    }
}
