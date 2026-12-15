package io.github.namanwtf.engram.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Update
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.state.PendingCardAction

internal fun CardKind.icon(): ImageVector = when (this) {
    CardKind.REPLY_OWED -> Icons.AutoMirrored.Outlined.Reply
    CardKind.FOLLOW_UP -> Icons.Outlined.Update
    CardKind.TRAVEL -> Icons.Outlined.Flight
    CardKind.OTHER -> Icons.Outlined.NotificationsNone
}

/** What a card's action is called on screen, in the phone's language. */
@Composable
internal fun actionLabel(a: CardAction): String = when (a.id) {
    "open" -> stringResource(R.string.card_action_open)
    "draft" -> stringResource(R.string.card_action_draft)
    "snooze" -> stringResource(R.string.card_action_snooze)
    "dismiss" -> stringResource(R.string.card_action_dismiss)
    "add_to_calendar" -> stringResource(R.string.card_action_calendar)
    // the engine words this one two ways ("I replied" for a reply, "Done" for the rest); both are the same action
    "done" -> stringResource(if (a.label == "I replied") R.string.card_action_replied else R.string.card_action_done)
    else -> a.label
}

/** Anything that leaves Engram is only ever done after this tap. */
@Composable
fun ConfirmCardActionDialog(p: PendingCardAction, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val calendar = p.action.id == "add_to_calendar"
    CalmConfirmDialog(
        title = if (calendar) stringResource(R.string.confirm_calendar_title) else actionLabel(p.action),
        text = if (calendar) stringResource(R.string.confirm_calendar_body, p.card.title) else stringResource(R.string.confirm_generic_body, p.card.title),
        confirmLabel = stringResource(R.string.action_continue),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
