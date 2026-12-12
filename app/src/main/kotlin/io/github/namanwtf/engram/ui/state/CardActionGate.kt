package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A card action waiting for the person to confirm it (anything that leaves Engram needs a tap). */
data class PendingCardAction(val card: Card, val action: CardAction)

/**
 * The tap that stands between an action that needs confirming and its effect. [perform] gets `confirmed = true` only from
 * [confirm], i.e. only after the person pressed the confirm button of the dialog this holds open; a plain tap on such an action
 * only opens the dialog. Pure, so it is tested without Android.
 */
class CardActionGate(private val perform: (Card, CardAction, Boolean) -> Unit) {
    private val _pending = MutableStateFlow<PendingCardAction?>(null)
    val pending: StateFlow<PendingCardAction?> = _pending

    /** The person tapped [action] on [card]: act at once, or ask first when it needs a confirmation. */
    fun onAction(card: Card, action: CardAction) {
        if (action.needsConfirm) _pending.value = PendingCardAction(card, action) else perform(card, action, false)
    }

    /** The person pressed "continue" in the dialog. */
    fun confirm() {
        val p = _pending.value ?: return
        _pending.value = null
        perform(p.card, p.action, true)
    }

    fun cancel() { _pending.value = null }

    /** The engine asked for a confirmation that the screen did not know about: show the dialog for it. */
    fun ask(card: Card, action: CardAction) { _pending.value = PendingCardAction(card, action) }
}
