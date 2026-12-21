package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * The moments a forget by date covers (D423): from the start of [from] (or the very beginning, when null) until the start of the day
 * after [to], both days included in full on this phone's clock ([zone]); never later than just after [now], so nothing kept after the
 * count was made is forgotten without being counted. Half-open: the start is included, the end is not.
 */
fun keptRange(from: LocalDate?, to: LocalDate, zone: ZoneId, now: Long): Pair<Long, Long> {
    val start = from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
    val end = minOf(to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), now + 1)
    return start to end
}

/** What Forget by date can ask for; nothing by default. */
interface ForgetDatesActions {
    fun pickFrom(day: LocalDate?) {}
    fun pickTo(day: LocalDate) {}
    fun forget() {}
}

/** Which question of Forget by date is open. */
enum class ForgetDatesDialog { NONE, FROM, TO, CONFIRM }

/**
 * Forget by date (D423): the first and the last day, then how many things were kept on them, and one red row that forgets them after a
 * question that says how many and which days. [count] is null while it is counted; [today] is the last day that can be picked.
 * [dialog]: the question open at first (a picture of it in the tests); afterwards the page keeps its own.
 */
@Composable
fun ForgetDatesPage(
    from: LocalDate?,
    to: LocalDate,
    count: Int?,
    today: LocalDate,
    actions: ForgetDatesActions,
    onBack: (() -> Unit)?,
    failed: Boolean = false,
    onRetry: () -> Unit = {},
    dialog: ForgetDatesDialog = ForgetDatesDialog.NONE,
) {
    var open by rememberSaveable { mutableIntStateOf(dialog.ordinal) }
    val locale = LocalConfiguration.current.locales[0]
    val fromText = from?.let { longDay(it, locale) } ?: stringResource(R.string.forget_dates_beginning)
    val toText = if (to == today) stringResource(R.string.forget_dates_today) else longDay(to, locale)
    LazyTitlePage(title = stringResource(R.string.forget_dates), onBack = onBack) {
        loadFailedItem(failed, onRetry)
        item(key = "days") {
            SettingsGroup(first = !failed, footer = stringResource(R.string.forget_dates_body)) {
                ArrowRow(title = stringResource(R.string.forget_dates_from), value = fromText, onClick = { open = ForgetDatesDialog.FROM.ordinal })
                ArrowRow(title = stringResource(R.string.forget_dates_to), value = toText, onClick = { open = ForgetDatesDialog.TO.ordinal })
            }
        }
        item(key = "count") {
            SettingsGroup {
                TextRow(
                    when {
                        count == null -> stringResource(R.string.forget_dates_counting)
                        count == 0 -> stringResource(R.string.forget_dates_none)
                        else -> pluralStringResource(R.plurals.forget_dates_count, count, count)
                    },
                    live = true,
                )
                if (count != null && count > 0) {
                    ArrowRow(
                        title = pluralStringResource(R.plurals.forget_dates_go, count, count), destructive = true,
                        onClick = { open = ForgetDatesDialog.CONFIRM.ordinal },
                    )
                }
            }
        }
    }
    val close = { open = ForgetDatesDialog.NONE.ordinal }
    when (ForgetDatesDialog.entries[open]) {
        ForgetDatesDialog.NONE -> Unit
        ForgetDatesDialog.FROM -> DayPickerDialog(
            title = stringResource(R.string.forget_dates_pick_from), selected = from, first = null, last = to,
            other = DialogButton(stringResource(R.string.forget_dates_beginning), { actions.pickFrom(null); close() }),
            onPick = { actions.pickFrom(it); close() }, onDismiss = close,
        )
        ForgetDatesDialog.TO -> DayPickerDialog(
            title = stringResource(R.string.forget_dates_pick_to), selected = to, first = from, last = today,
            other = DialogButton(stringResource(R.string.forget_dates_today), { actions.pickTo(today); close() }),
            onPick = { actions.pickTo(it); close() }, onDismiss = close,
        )
        ForgetDatesDialog.CONFIRM -> if (count != null && count > 0) {
            CalmConfirmDialog(
                title = pluralStringResource(R.plurals.forget_dates_title, count, count),
                text = stringResource(R.string.forget_dates_confirm, fromText, toText),
                confirmLabel = stringResource(R.string.action_forget),
                destructive = true,
                onConfirm = { close(); actions.forget() },
                onDismiss = close,
            )
        }
    }
}

private fun longDay(day: LocalDate, locale: Locale): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(day)

/**
 * One day picked from a month (D423), in the calm dialog: the month with the arrows to the one before and after, the days of the week
 * as this phone's language starts them, and the days as round buttons; days before [first] or after [last] cannot be picked. [other]:
 * the button beside Cancel ("The beginning", "Today").
 */
@Composable
fun DayPickerDialog(
    title: String,
    selected: LocalDate?,
    first: LocalDate?,
    last: LocalDate,
    other: DialogButton?,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val start = YearMonth.from(selected ?: last)
    var shown by rememberSaveable { mutableIntStateOf(start.year * 12 + start.monthValue - 1) }
    val month = YearMonth.of(shown / 12, shown % 12 + 1)
    val locale = LocalConfiguration.current.locales[0]
    val firstMonth = first?.let(YearMonth::from)
    val lastMonth = YearMonth.from(last)
    val buttons = listOfNotNull(other, DialogButton(stringResource(R.string.action_cancel), onDismiss))
    CalmDialog(title = title, onDismiss = onDismiss, buttons = buttons) {
        val colors = MiuixTheme.colorScheme
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val canBack = firstMonth == null || month > firstMonth
            IconButton(onClick = { shown -= 1 }, enabled = canBack, modifier = Modifier.size(Spacing.minTouch)) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.forget_dates_previous_month),
                    tint = if (canBack) colors.onSurface else colors.disabledOnSecondaryVariant,
                )
            }
            Text(
                DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month), fontSize = 17.sp, fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center, color = colors.onSurface, modifier = Modifier.weight(1f).semantics { heading() },
            )
            val canForward = month < lastMonth
            IconButton(onClick = { shown += 1 }, enabled = canForward, modifier = Modifier.size(Spacing.minTouch)) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.forget_dates_next_month),
                    tint = if (canForward) colors.onSurface else colors.disabledOnSecondaryVariant,
                )
            }
        }
        val weekStart = WeekFields.of(locale).firstDayOfWeek
        val week = (0L until 7L).map { weekStart.plus(it) }
        Row(Modifier.fillMaxWidth()) {
            for (d in week) {
                Text(
                    d.getDisplayName(TextStyle.NARROW, locale), fontSize = 13.sp, textAlign = TextAlign.Center,
                    color = colors.onSurfaceVariantSummary, modifier = Modifier.weight(1f),
                )
            }
        }
        val lead = Math.floorMod(month.atDay(1).dayOfWeek.value - weekStart.value, 7)
        val cells: List<LocalDate?> = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (row in cells.chunked(7)) {
                Row(Modifier.fillMaxWidth()) {
                    for (i in 0 until 7) {
                        val day = row.getOrNull(i)
                        Box(Modifier.weight(1f).aspectRatio(1f).heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                            if (day != null) DayCell(day, locale, picked = day == selected, enabled = (first == null || day >= first) && day <= last, onPick = onPick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, locale: Locale, picked: Boolean, enabled: Boolean, onPick: (LocalDate) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val name = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(day)
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (picked) colors.primary else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected = picked, enabled = enabled, role = Role.Button, onClick = { onPick(day) })
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.dayOfMonth.toString(), fontSize = 15.sp,
            color = when {
                picked -> colors.onPrimary
                enabled -> colors.onSurface
                else -> colors.disabledOnSecondaryVariant
            },
        )
    }
}
