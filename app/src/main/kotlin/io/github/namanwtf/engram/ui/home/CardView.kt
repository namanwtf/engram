package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.PendingCardAction
import io.github.namanwtf.engram.ui.theme.Spacing

private fun CardKind.icon(): ImageVector = when (this) {
    CardKind.REPLY_OWED -> Icons.AutoMirrored.Outlined.Reply
    CardKind.FOLLOW_UP -> Icons.Outlined.Update
    CardKind.TRAVEL -> Icons.Outlined.Flight
    CardKind.OTHER -> Icons.Outlined.NotificationsNone
}

@Composable
private fun actionLabel(a: CardAction): String = when (a.id) {
    "open" -> stringResource(R.string.card_action_open)
    "draft" -> stringResource(R.string.card_action_draft)
    "snooze" -> stringResource(R.string.card_action_snooze)
    "dismiss" -> stringResource(R.string.card_action_dismiss)
    "add_to_calendar" -> stringResource(R.string.card_action_calendar)
    // the engine words this one two ways ("I replied" for a reply, "Done" for the rest); both are the same action
    "done" -> stringResource(if (a.label == "I replied") R.string.card_action_replied else R.string.card_action_done)
    else -> a.label
}

/**
 * A card says what, shows its reason in plain words, and offers its actions. No badge, no count, no red. [why]: why the ranking shows it
 * (D170), over the card's own reason; [menu]: "Not important" and "More like this" (D173), at the end of the first line.
 */
@Composable
fun CardView(
    card: Card,
    onAction: (Card, CardAction) -> Unit,
    modifier: Modifier = Modifier,
    aiAction: ((Card) -> Unit)? = null,
    why: String? = null,
    menu: (@Composable () -> Unit)? = null,
) {
    ElevatedCard(modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(start = Spacing.m, end = Spacing.m, bottom = Spacing.m, top = if (menu != null) Spacing.xs else Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Icon(card.kind.icon(), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(card.kind.labelRes()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                menu?.invoke()
            }
            Text(card.title, style = MaterialTheme.typography.titleMedium)
            if (card.subtitle.isNotBlank()) Text(card.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (card.reason.isNotBlank() || why != null) {
                Column {
                    Text(stringResource(R.string.card_why), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (why != null) Text(why, style = MaterialTheme.typography.bodyMedium)
                    if (card.reason.isNotBlank()) {
                        Text(
                            card.reason, style = MaterialTheme.typography.bodyMedium,
                            color = if (why != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            val primary = card.actions.firstOrNull { it.id != "dismiss" && it.id != "snooze" }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (a in card.actions) {
                    val label = actionLabel(a)
                    val mod = Modifier.heightIn(min = Spacing.minTouch)
                    when {
                        a == primary -> Button(onClick = { onAction(card, a) }, modifier = mod) { Text(label) }
                        a.id == "dismiss" || a.id == "snooze" -> TextButton(onClick = { onAction(card, a) }, modifier = mod) { Text(label) }
                        else -> OutlinedButton(onClick = { onAction(card, a) }, modifier = mod) { Text(label) }
                    }
                }
                // AI from Atom, when it is on (D115): a draft for a reply owed, a summary for a follow-up or a trip
                val aiLabel = when (card.kind) {
                    CardKind.REPLY_OWED -> R.string.ai_card_draft
                    CardKind.FOLLOW_UP, CardKind.TRAVEL -> R.string.ai_card_summarize
                    CardKind.OTHER -> null
                }
                if (aiAction != null && aiLabel != null) {
                    OutlinedButton(onClick = { aiAction(card) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(aiLabel)) }
                }
            }
        }
    }
}

/** Anything that leaves Engram is only ever done after this tap. */
@Composable
fun ConfirmCardActionDialog(p: PendingCardAction, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val calendar = p.action.id == "add_to_calendar"
    ConfirmDialog(
        title = if (calendar) stringResource(R.string.confirm_calendar_title) else actionLabel(p.action),
        text = if (calendar) stringResource(R.string.confirm_calendar_body, p.card.title) else stringResource(R.string.confirm_generic_body, p.card.title),
        confirmLabel = stringResource(R.string.action_continue),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
