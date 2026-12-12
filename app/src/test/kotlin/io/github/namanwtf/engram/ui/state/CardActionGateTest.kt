package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardActionGateTest {
    private val card = Card(
        id = "c1", kind = CardKind.TRAVEL, title = "Flight", subtitle = "", reason = "because", sourceRef = "i1", priority = 80,
        sensitivity = Sensitivity.PERSONAL, expiresAt = null, actions = emptyList(),
    )
    private val plain = CardAction("dismiss", "Dismiss", false)
    private val risky = CardAction("add_to_calendar", "Add to calendar", true)

    private class Calls { val list = ArrayList<Triple<String, String, Boolean>>() }

    private fun gate(calls: Calls) = CardActionGate { c, a, confirmed -> calls.list += Triple(c.id, a.id, confirmed) }

    @Test fun anOrdinaryActionRunsAtOnceUnconfirmed() {
        val calls = Calls(); val g = gate(calls)
        g.onAction(card, plain)
        assertEquals(listOf(Triple("c1", "dismiss", false)), calls.list)
        assertNull(g.pending.value)
    }

    @Test fun anActionThatNeedsAConfirmationOnlyOpensTheDialog() {
        val calls = Calls(); val g = gate(calls)
        g.onAction(card, risky)
        assertEquals(emptyList(), calls.list, "nothing happens on the first tap")
        assertEquals(PendingCardAction(card, risky), g.pending.value)
    }

    @Test fun confirmingRunsItOnceAsConfirmedAndClosesTheDialog() {
        val calls = Calls(); val g = gate(calls)
        g.onAction(card, risky)
        g.confirm()
        assertEquals(listOf(Triple("c1", "add_to_calendar", true)), calls.list)
        assertNull(g.pending.value)
        g.confirm() // a second press has nothing to confirm
        assertEquals(1, calls.list.size)
    }

    @Test fun cancellingRunsNothing() {
        val calls = Calls(); val g = gate(calls)
        g.onAction(card, risky)
        g.cancel()
        g.confirm()
        assertEquals(emptyList(), calls.list)
        assertNull(g.pending.value)
    }

    @Test fun confirmWithNothingPendingDoesNothing() {
        val calls = Calls(); val g = gate(calls)
        g.confirm()
        assertEquals(emptyList(), calls.list)
    }

    @Test fun aConfirmationTheEngineAsksForOpensTheDialog() {
        val calls = Calls(); val g = gate(calls)
        g.ask(card, risky)
        assertEquals(PendingCardAction(card, risky), g.pending.value)
        assertEquals(emptyList(), calls.list)
    }
}
