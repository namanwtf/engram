package io.github.namanwtf.engram.ui.brief

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefLine
import io.github.namanwtf.engram.core.brief.Fix
import io.github.namanwtf.engram.core.brief.LineKind
import io.github.namanwtf.engram.core.brief.LineRef
import io.github.namanwtf.engram.core.brief.Pages
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PageHeadline
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.state.BriefLoad
import io.github.namanwtf.engram.ui.state.BriefModel
import io.github.namanwtf.engram.ui.state.BriefRow
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Where a line of the brief leads (D164). */
interface BriefNav {
    fun openItem(id: String)
    fun openDay(date: LocalDate)
    /** A Settings page named by [Pages] ("setup", "backup", ...). */
    fun openPage(page: String)
    fun openSettings()
    fun switchTo(kind: BriefKind)
    /** Part 7's Open loops screen, for the loops past the first ten. */
    fun openLoops()
}

/**
 * The Brief screen (D164): the morning brief before 16:00, the night review after, composed live when shown, calls included. Each line
 * says why it is there, opens its source, and has its corrections in place.
 */
@Composable
fun BriefScreen(kind: BriefKind, date: LocalDate, model: BriefModel, nav: BriefNav, onBack: (() -> Unit)?) {
    val flow = remember(kind, date) { model.brief(kind, date) }
    val load by flow.collectAsStateWithLifecycle(BriefLoad.Loading)
    BriefContent(kind, date, load, onFix = model::fix, onRetry = model::retry, nav = nav, onBack = onBack)
}

/**
 * The Brief screen without its model (D215), drawn like Home's For you: the large title, a headline that is never silent ("Nothing due
 * today", "Nothing to confirm today" when so), then each section as a label over a white card of lines. The screenshot tests draw it.
 */
@Composable
fun BriefContent(
    kind: BriefKind,
    date: LocalDate,
    load: BriefLoad,
    onFix: (BriefLine, Fix) -> Unit,
    onRetry: () -> Unit,
    nav: BriefNav,
    onBack: (() -> Unit)?,
) {
    val other = if (kind == BriefKind.MORNING) BriefKind.NIGHT else BriefKind.MORNING
    LargeTitlePage(
        title = stringResource(if (kind == BriefKind.MORNING) R.string.brief_screen_title_morning else R.string.brief_screen_title_night),
        onBack = onBack,
        actions = {
            PageIconButton(
                if (other == BriefKind.MORNING) Icons.Outlined.WbSunny else Icons.Outlined.Bedtime,
                stringResource(if (other == BriefKind.MORNING) R.string.brief_switch_to_morning else R.string.brief_switch_to_night),
                { nav.switchTo(other) },
            )
            PageIconButton(Icons.Outlined.Tune, stringResource(R.string.brief_settings_link), nav::openSettings)
        },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = Spacing.readableWidth).fillMaxSize()) {
                when (load) {
                    BriefLoad.Loading -> InfiniteProgressIndicator(Modifier.align(Alignment.TopCenter).padding(Spacing.l))
                    BriefLoad.Failed -> LoadError(onRetry = onRetry)
                    is BriefLoad.Ready -> BriefList(kind, date, load.rows, load.brief.moreLoops, onFix, nav)
                }
            }
        }
    }
}

private val MORNING_SECTIONS = listOf(
    R.string.brief_section_today to setOf(LineKind.EVENT, LineKind.REMINDER),
    R.string.brief_section_promises to setOf(LineKind.PROMISE_OVERDUE, LineKind.PROMISE_DUE),
    R.string.brief_section_loops to setOf(LineKind.LOOP),
    R.string.brief_section_theirs to setOf(LineKind.THEIR_PROMISE),
    R.string.brief_section_engram to setOf(LineKind.QUIET, LineKind.BACKUP, LineKind.SCREENSHOTS_WAITING),
)
private val NIGHT_SECTIONS = listOf(
    R.string.brief_section_day to setOf(LineKind.DAY),
    R.string.brief_section_confirm to setOf(LineKind.LOOP_OPENED, LineKind.PROMISE_MADE),
    R.string.brief_section_tidy to setOf(LineKind.OLD_SCREENSHOTS),
    R.string.brief_section_tomorrow to setOf(LineKind.TOMORROW_EVENT),
)

private val DUE = setOf(LineKind.REMINDER, LineKind.PROMISE_DUE, LineKind.PROMISE_OVERDUE, LineKind.THEIR_PROMISE, LineKind.LOOP)
private val CONFIRM = setOf(LineKind.LOOP_OPENED, LineKind.PROMISE_MADE)

/** The events in a set of rows. */
private val EVENTS = setOf(LineKind.EVENT)
private val TOMORROW = setOf(LineKind.TOMORROW_EVENT)

/**
 * The headline of a brief, as Home's: what needs the person, in their words. The morning says how many things need them today ("Nothing
 * due today" when none) and, in grey, how many events; the night how many things started today ("Nothing to confirm today" when none)
 * and how many events tomorrow.
 */
@Composable
private fun Headline(kind: BriefKind, rows: List<BriefRow>) {
    val morning = kind == BriefKind.MORNING
    val main = rows.count { it.line.kind in if (morning) DUE else CONFIRM }
    val extra = rows.count { it.line.kind in if (morning) EVENTS else TOMORROW }
    val first = when {
        main > 0 -> pluralStringResource(if (morning) R.plurals.brief_headline_due else R.plurals.brief_headline_confirm, main, main)
        // never silent (D164)
        else -> stringResource(if (morning) R.string.brief_nothing_due else R.string.brief_night_nothing) + "."
    }
    val second = if (extra > 0) pluralStringResource(if (morning) R.plurals.brief_headline_events else R.plurals.brief_headline_tomorrow, extra, extra) else null
    val grey = MiuixTheme.colorScheme.onSurfaceVariantSummary
    PageHeadline(
        buildAnnotatedString {
            append(first)
            if (second != null) { append(" "); withStyle(SpanStyle(color = grey)) { append(second) } }
        },
        Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
    )
}

@Composable
private fun BriefList(kind: BriefKind, date: LocalDate, rows: List<BriefRow>, more: Int, onFix: (BriefLine, Fix) -> Unit, nav: BriefNav) {
    val card = MiuixTheme.colorScheme.surfaceContainer
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = BlockDefaults.PageMargin, end = BlockDefaults.PageMargin, top = 8.dp, bottom = Spacing.xl),
    ) {
        item(key = "headline") { Headline(kind, rows) }
        for ((title, kinds) in if (kind == BriefKind.MORNING) MORNING_SECTIONS else NIGHT_SECTIONS) {
            val section = rows.filter { it.line.kind in kinds }
            if (section.isEmpty()) continue
            val loops = title == R.string.brief_section_loops && more > 0
            val day = title == R.string.brief_section_day
            // the link at the end of a section is the last row of its card
            val count = section.size + if (loops || day) 1 else 0
            item(key = "h$title") { SectionLabel(stringResource(title), Modifier.padding(top = 8.dp)) }
            // keys are unique even for two identical events
            items(section.size, key = { i -> "${section[i].line.kind}:${section[i].line.key}:$i" }) { i ->
                Column(Modifier.cardSlice(i, count, card)) {
                    if (i > 0) RowDivider()
                    Line(section[i], onFix, nav)
                }
            }
            if (loops) item(key = "more-loops") {
                Column(Modifier.cardSlice(count - 1, count, card)) {
                    RowDivider()
                    CardRow(pluralStringResource(R.plurals.brief_more_loops, more, more), nav::openLoops, icon = Icons.Outlined.Checklist, accent = true, chevron = true)
                }
            }
            if (day) item(key = "open-day") {
                Column(Modifier.cardSlice(count - 1, count, card)) {
                    RowDivider()
                    CardRow(stringResource(R.string.brief_open_day), { nav.openDay(date) }, icon = Icons.Outlined.Today, accent = true, chevron = true)
                }
            }
        }
    }
}

/** One line of a brief in its card: the line and why it is there (a tap opens its source), then its corrections as small pills. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Line(row: BriefRow, onFix: (BriefLine, Fix) -> Unit, nav: BriefNav) {
    val line = row.line
    val open: (() -> Unit)? = when (val ref = line.ref) {
        is LineRef.Item -> ({ nav.openItem(ref.itemId) })
        is LineRef.Promise -> ({ nav.openItem(ref.itemId) })
        is LineRef.Loop -> ({ nav.openItem(ref.itemId) })
        is LineRef.Page -> ({ if (ref.page.startsWith(Pages.DAY_PREFIX)) runCatching { LocalDate.parse(ref.page.removePrefix(Pages.DAY_PREFIX)) }.getOrNull()?.let(nav::openDay) else nav.openPage(ref.page) })
        null -> null
    }
    val openLabel = stringResource(R.string.brief_open_line, row.text)
    val fixes = line.fixes.filterNot { it == Fix.NOT_IMPORTANT && line.candidate == null }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth()
                .then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = open) else Modifier)
                .semantics(mergeDescendants = true) {}
                .heightIn(min = Spacing.minTouch).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (fixes.isEmpty()) 12.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(row.text, fontSize = 16.sp)
            if (row.why.isNotBlank()) Text(row.why, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        // "Not important" needs what it teaches; the others need their source
        if (fixes.isNotEmpty()) FlowRow(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (f in fixes) {
                val label = stringResource(f.labelRes())
                val said = stringResource(R.string.brief_fix_said, label, stringResource(R.string.brief_fixes_for, row.text))
                LinkPill(label, onClick = { onFix(line, f) }, modifier = Modifier.semantics { contentDescription = said })
            }
        }
    }
}

private fun Fix.labelRes(): Int = when (this) {
    Fix.DONE -> R.string.brief_fix_done
    Fix.NOT_A_LOOP -> R.string.brief_fix_not_loop
    Fix.NOT_IMPORTANT -> R.string.brief_fix_not_important
    Fix.SNOOZE -> R.string.brief_fix_snooze
}
