package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Handshake
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.ReasonKind
import io.github.namanwtf.engram.ui.home.Why
import io.github.namanwtf.engram.core.people.LoopKind
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.LoopActions
import io.github.namanwtf.engram.ui.state.LoopsModel
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** The headline of a loop: what is open, and with whom (unless the screen already says who, [withPerson] = false). */
@Composable
fun loopTitle(loop: OpenLoop, withPerson: Boolean = true): String {
    val who = loop.personName?.takeIf { withPerson }
    return when (loop.kind) {
        LoopKind.REPLY_OWED -> if (who != null) stringResource(R.string.loop_reply_to, who) else stringResource(R.string.loop_reply)
        LoopKind.MY_PROMISE -> stringResource(R.string.loop_mine, loop.what)
        LoopKind.THEIR_PROMISE -> loop.personName?.let { stringResource(R.string.loop_theirs, it, loop.what) } ?: stringResource(R.string.loop_theirs_noone, loop.what)
        LoopKind.MISSED_CALL -> stringResource(R.string.loop_call_back, loop.personName ?: loop.number?.takeIf { it.isNotBlank() } ?: loop.what)
        LoopKind.I_ASKED -> stringResource(R.string.loop_asked, loop.personName ?: loop.what)
    }
}

/** Why the loop is shown, in one or two plain sentences. */
@Composable
fun loopReason(loop: OpenLoop, now: Long): String {
    val ago = Format.ago(loop.since, now)
    val resources = LocalResources.current
    val base = when (loop.kind) {
        LoopKind.REPLY_OWED -> loop.personName?.let { stringResource(R.string.loop_reply_why, it, ago) } ?: stringResource(R.string.loop_reply_why_noone, ago)
        LoopKind.MY_PROMISE -> stringResource(R.string.loop_mine_why, ago)
        LoopKind.THEIR_PROMISE -> stringResource(R.string.loop_theirs_why, ago)
        LoopKind.MISSED_CALL -> pluralStringResource(R.plurals.loop_call_why, loop.count, loop.count, ago)
        LoopKind.I_ASKED -> stringResource(R.string.loop_asked_why, ago)
    }
    val due = loop.dueAt?.let { d ->
        val day = Format.dayHeading(resources, Format.day(d))
        if (d < now) stringResource(R.string.loop_was_due, day) else stringResource(R.string.loop_due, day)
    }
    return if (due == null) base else stringResource(R.string.loop_reason_due, base, due)
}

/** The reasons of "What matters" a loop row shows; the loop's own (a reply owed, a date) are in its reason line already. */
private val MATTERS_REASONS = setOf(ReasonKind.FROM_PERSON, ReasonKind.ABOUT_PERSON, ReasonKind.GOAL, ReasonKind.MORE_LIKE_THIS, ReasonKind.SHOWN_LESS)

private fun LoopKind.icon(): ImageVector = when (this) {
    LoopKind.REPLY_OWED -> Icons.Outlined.ChatBubbleOutline
    LoopKind.MY_PROMISE -> Icons.Outlined.TaskAlt
    LoopKind.THEIR_PROMISE -> Icons.Outlined.Handshake
    LoopKind.MISSED_CALL -> Icons.Outlined.Call
    LoopKind.I_ASKED -> Icons.AutoMirrored.Outlined.HelpOutline
}

/**
 * One open loop (D180): what, why, where it came from (tap to open the memory), and what can be done with it, each with a 48 dp target:
 * Done, Not a loop, Snooze to a date, and for an owed reply that came from an app, Open the app. "Probably done?" loops say so and offer
 * Still open. Nothing here sends anything.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoopRow(
    loop: OpenLoop,
    actions: LoopActions,
    onOpenItem: (String) -> Unit,
    now: Long = Format.clock.millis(),
    withPerson: Boolean = true,
) {
    var menu by remember(loop.id) { mutableStateOf(false) }
    var picking by rememberSaveable(loop.id) { mutableStateOf(false) }
    val resources = LocalResources.current
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = Spacing.m, end = Spacing.xs, top = 12.dp, bottom = Spacing.xs)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Icon(loop.kind.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(24.dp))
                // the memory behind the loop: one tap opens it
                Column(
                    Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = stringResource(R.string.loop_open_source)) { onOpenItem(loop.itemId) }
                        .semantics(mergeDescendants = true) {}.heightIn(min = Spacing.minTouch),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(loopTitle(loop, withPerson), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (loop.kind == LoopKind.REPLY_OWED || loop.kind == LoopKind.I_ASKED) {
                        Text(stringResource(R.string.loop_quote, loop.what), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Text(loopReason(loop, now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // what "What matters" adds (an important person, a goal, the taps); the loop's own age and date are said above
                    val why = loop.why.filter { it.kind in MATTERS_REASONS }.take(1).map { Why.text(resources, it) }
                    if (why.isNotEmpty()) Text(why.single(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    if (loop.probablyDone) {
                        Text(stringResource(R.string.loop_probably_done), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
                        loop.closesAt?.let {
                            Text(
                                stringResource(R.string.loop_probably_done_why, Format.dayHeading(resources, Format.day(it))),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    val source = loop.source?.let { stringResource(it.labelRes()) }
                    if (source != null) {
                        val day = Format.dayHeading(resources, Format.day(loop.since))
                        Text(
                            if (loop.localOnly) stringResource(R.string.loop_source_local, source, day) else stringResource(R.string.loop_source, source, day),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.Center) {
                if (loop.kind == LoopKind.REPLY_OWED && !loop.app.isNullOrBlank()) {
                    TextButton(onClick = { actions.openApp(loop) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.loop_open_app)) }
                }
                if (loop.probablyDone) {
                    TextButton(onClick = { actions.stillOpen(loop) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.loop_still_open)) }
                }
                TextButton(onClick = { actions.done(loop) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.loop_done)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.loop_more, loopTitle(loop, withPerson = true))) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.loop_not_a_loop)) }, onClick = { menu = false; actions.notALoop(loop) })
                        val days = LoopsModel.quickDays(now, ZoneId.systemDefault())
                        val labels = listOf(R.string.snooze_tomorrow, R.string.snooze_3_days, R.string.snooze_next_week)
                        for ((day, label) in days.zip(labels)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.loop_snooze_to, stringResource(label))) },
                                onClick = { menu = false; actions.snooze(loop, day) },
                            )
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.snooze_pick)) }, onClick = { menu = false; picking = true })
                    }
                }
            }
        }
    }
    if (picking) SnoozeDatePicker(now, onPick = { picking = false; actions.snooze(loop, it) }, onDismiss = { picking = false })
}

/** "Snooze to a date": any day from tomorrow on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnoozeDatePicker(now: Long, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
    // the picker counts days in UTC
    val firstUtc = tomorrow.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = firstUtc,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis >= firstUtc
            override fun isSelectableYear(year: Int): Boolean = year >= tomorrow.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } },
                enabled = state.selectedDateMillis != null, modifier = Modifier.heightIn(min = Spacing.minTouch),
            ) { Text(stringResource(R.string.loop_snooze)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        DatePicker(state = state, title = { Text(stringResource(R.string.snooze_pick_title), Modifier.padding(start = Spacing.l, top = Spacing.m)) })
    }
}
