package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.ReasonKind
import io.github.namanwtf.engram.core.people.LoopKind
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.home.Why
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
        // by the day, as the line shows only the day: a due on today's date is not "was due" yet (D315)
        if (Format.day(d).isBefore(Format.day(now))) stringResource(R.string.loop_was_due, day) else stringResource(R.string.loop_due, day)
    }
    return if (due == null) base else stringResource(R.string.loop_reason_due, base, due)
}

/** The reasons of "What matters" a loop row shows; the loop's own (a reply owed, a date) are in its reason line already. */
private val MATTERS_REASONS = setOf(ReasonKind.FROM_PERSON, ReasonKind.ABOUT_PERSON, ReasonKind.GOAL, ReasonKind.MORE_LIKE_THIS, ReasonKind.SHOWN_LESS)

/**
 * One open loop (D180, D229) as a row of a card, like Home's NEEDS YOU: the circle is Done; the words say what is open and, small and
 * grey, the words it is about (or why it is shown, or "Probably done?"); a tap on them opens the memory. The "more" button holds why it
 * is shown and where it came from, and Not a loop, Snooze, Still open and Open the app. Nothing here sends anything.
 */
@Composable
fun LoopRow(
    loop: OpenLoop,
    actions: LoopActions,
    onOpenItem: (String) -> Unit,
    now: Long = Format.clock.millis(),
    withPerson: Boolean = true,
) {
    var picking by rememberSaveable(loop.id) { mutableStateOf(false) }
    val resources = LocalResources.current
    val title = loopTitle(loop, withPerson)
    val reason = loopReason(loop, now)
    val quoted = loop.kind == LoopKind.REPLY_OWED || loop.kind == LoopKind.I_ASKED
    val line = when {
        loop.probablyDone -> stringResource(R.string.loop_probably_done)
        quoted -> stringResource(R.string.loop_quote, loop.what)
        else -> reason
    }
    // what "What matters" adds (an important person, a goal, the taps); the loop's own age and date are in its reason
    val why = loop.why.filter { it.kind in MATTERS_REASONS }.take(1).map { Why.text(resources, it) }
    val source = loop.source?.let { stringResource(it.labelRes()) }?.let { src ->
        val day = Format.dayHeading(resources, Format.day(loop.since))
        if (loop.localOnly) stringResource(R.string.loop_source_local, src, day) else stringResource(R.string.loop_source, src, day)
    }
    val about = buildList {
        if (quoted || loop.probablyDone) add(reason)
        addAll(why)
        if (loop.probablyDone) loop.closesAt?.let { add(stringResource(R.string.loop_probably_done_why, Format.dayHeading(resources, Format.day(it)))) }
        source?.let { add(it) }
    }
    val days = LoopsModel.quickDays(now, ZoneId.systemDefault())
    val snoozeLabels = listOf(R.string.snooze_tomorrow, R.string.snooze_3_days, R.string.snooze_next_week).map { stringResource(R.string.loop_snooze_to, stringResource(it)) }
    val entries = buildList {
        if (loop.probablyDone) add(RowMenuEntry(stringResource(R.string.loop_still_open)) { actions.stillOpen(loop) })
        if (loop.kind == LoopKind.REPLY_OWED && !loop.app.isNullOrBlank()) add(RowMenuEntry(stringResource(R.string.loop_open_app)) { actions.openApp(loop) })
        for ((day, label) in days.zip(snoozeLabels)) add(RowMenuEntry(label) { actions.snooze(loop, day) })
        add(RowMenuEntry(stringResource(R.string.snooze_pick)) { picking = true })
        add(RowMenuEntry(stringResource(R.string.loop_not_a_loop)) { actions.notALoop(loop) })
    }
    TaskRow(
        title = title, line = line,
        onCheck = { actions.done(loop) }, checkDescription = stringResource(R.string.loop_done_for, title),
        onClick = { onOpenItem(loop.itemId) }, onClickLabel = stringResource(R.string.loop_open_source),
        trailing = { RowMoreMenu(description = stringResource(R.string.loop_more, loopTitle(loop, withPerson = true)), entries = entries, about = about) },
    )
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
