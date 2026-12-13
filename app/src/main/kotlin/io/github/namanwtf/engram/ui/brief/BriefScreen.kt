package io.github.namanwtf.engram.ui.brief

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.Fix
import io.github.namanwtf.engram.core.brief.LineKind
import io.github.namanwtf.engram.core.brief.LineRef
import io.github.namanwtf.engram.core.brief.Pages
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.BriefLoad
import io.github.namanwtf.engram.ui.state.BriefModel
import io.github.namanwtf.engram.ui.state.BriefRow
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalDate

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
    val other = if (kind == BriefKind.MORNING) BriefKind.NIGHT else BriefKind.MORNING
    ScreenFrame(
        title = stringResource(if (kind == BriefKind.MORNING) R.string.brief_screen_title_morning else R.string.brief_screen_title_night),
        onBack = onBack,
        actions = {
            TextButton(onClick = { nav.switchTo(other) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Icon(if (other == BriefKind.MORNING) Icons.Outlined.WbSunny else Icons.Outlined.Bedtime, contentDescription = null)
                Text(stringResource(if (other == BriefKind.MORNING) R.string.brief_switch_to_morning else R.string.brief_switch_to_night), Modifier.padding(start = Spacing.xs))
            }
            IconButton(onClick = nav::openSettings) { Icon(Icons.Outlined.Tune, contentDescription = stringResource(R.string.brief_settings_link)) }
        },
    ) {
        ReadableBox {
            when (val l = load) {
                BriefLoad.Loading -> CircularProgressIndicator(Modifier.padding(Spacing.l))
                BriefLoad.Failed -> LoadError(onRetry = model::retry)
                is BriefLoad.Ready -> BriefList(kind, date, l.rows, l.brief.moreLoops, model, nav)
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

@Composable
private fun BriefList(kind: BriefKind, date: LocalDate, rows: List<BriefRow>, more: Int, model: BriefModel, nav: BriefNav) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Spacing.xl)) {
        // never silent (D164): "Nothing due today", or "Nothing to confirm today", above whatever else there is
        val said = if (kind == BriefKind.MORNING) DUE else CONFIRM
        if (rows.none { it.line.kind in said }) item(key = "nothing") {
            Text(
                stringResource(if (kind == BriefKind.MORNING) R.string.brief_nothing_due else R.string.brief_night_nothing),
                Modifier.padding(Spacing.m), style = MaterialTheme.typography.bodyLarge,
            )
        }
        for ((title, kinds) in if (kind == BriefKind.MORNING) MORNING_SECTIONS else NIGHT_SECTIONS) {
            val section = rows.filter { it.line.kind in kinds }
            if (section.isEmpty()) continue
            item(key = "h$title") { SectionHeader(stringResource(title)) }
            // keys are unique even for two identical events
            items(section.withIndex().toList(), key = { (i, r) -> "${r.line.kind}:${r.line.key}:$i" }) { (_, row) -> Line(row, model, nav) }
            if (title == R.string.brief_section_loops && more > 0) item(key = "more-loops") {
                TextButton(onClick = nav::openLoops, modifier = Modifier.padding(horizontal = Spacing.s).heightIn(min = Spacing.minTouch)) {
                    Text(pluralStringResource(R.plurals.brief_more_loops, more, more))
                }
            }
            if (title == R.string.brief_section_day) item(key = "open-day") {
                TextButton(onClick = { nav.openDay(date) }, modifier = Modifier.padding(horizontal = Spacing.s).heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.brief_open_day))
                }
            }
        }
    }
}

@Composable
private fun Line(row: BriefRow, model: BriefModel, nav: BriefNav) {
    val line = row.line
    val open: (() -> Unit)? = when (val ref = line.ref) {
        is LineRef.Item -> ({ nav.openItem(ref.itemId) })
        is LineRef.Promise -> ({ nav.openItem(ref.itemId) })
        is LineRef.Loop -> ({ nav.openItem(ref.itemId) })
        is LineRef.Page -> ({ if (ref.page.startsWith(Pages.DAY_PREFIX)) runCatching { LocalDate.parse(ref.page.removePrefix(Pages.DAY_PREFIX)) }.getOrNull()?.let(nav::openDay) else nav.openPage(ref.page) })
        null -> null
    }
    val openLabel = stringResource(R.string.brief_open_line, row.text)
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth()
                .then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = open) else Modifier)
                .heightIn(min = Spacing.minTouch).padding(horizontal = Spacing.m, vertical = Spacing.s),
        ) {
            Text(row.text, style = MaterialTheme.typography.bodyLarge)
            if (row.why.isNotBlank()) Text(row.why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (line.fixes.isNotEmpty()) FlowRow(Modifier.padding(horizontal = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            for (f in line.fixes) {
                // "Not important" needs what it teaches; the others need their source
                if (f == Fix.NOT_IMPORTANT && line.candidate == null) continue
                val label = stringResource(f.labelRes())
                val said = stringResource(R.string.brief_fix_said, label, stringResource(R.string.brief_fixes_for, row.text))
                TextButton(onClick = { model.fix(line, f) }, modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = said }) {
                    Text(label)
                }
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
