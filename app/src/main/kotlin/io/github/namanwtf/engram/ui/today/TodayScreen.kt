package io.github.namanwtf.engram.ui.today

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.TodayGroup
import io.github.namanwtf.engram.ui.state.TodayKind
import io.github.namanwtf.engram.ui.state.TodayState
import io.github.namanwtf.engram.ui.state.pickSuggestion
import io.github.namanwtf.engram.ui.theme.Spacing
import io.github.namanwtf.engram.ui.theme.TodayTokens
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the Today screen does when tapped; the screenshot tests pass no-ops. */
interface TodayActions : SuggestionActions {
    fun openNote(id: String) {}
    /** "Add": the capture pill (a note, or a picture). */
    fun add() {}
    /** "Add" held (true) and let go (false): the pill records a voice note while it is held (D291). */
    fun holdAdd(pressed: Boolean) {}
    fun retry() {}
    /** The gear: Settings. */
    fun settings() {}
}

/**
 * The Today screen (D432), the start screen, the models' side of [TodayContent]: read when it opens, when the memory changes and when
 * the app comes back to the front; nothing in the background.
 */
@Composable
fun TodayScreen(
    models: SessionModels, selectedNoteId: String?, onOpenNote: (String) -> Unit, onSettings: () -> Unit, onOpenPage: (SettingsPage) -> Unit,
    onAdd: () -> Unit, onHoldAdd: (Boolean) -> Unit,
) {
    val state by models.today.state.collectAsStateWithLifecycle()
    val backupCard by models.memory.backupCard.collectAsStateWithLifecycle()
    val setup by models.setup.state.collectAsStateWithLifecycle()
    // back in the front: the day is read again (it may be a new day), and the health line looks again (a permission may have changed)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { models.setup.refresh(); models.today.refresh() }
    // the calls-and-places model is there in the app, not in previews and screenshot tests
    val local = LocalCallsPlaces.current
    val naming = local?.let { m -> m.state.collectAsStateWithLifecycle().value.naming }
    val suggestions = suggestionActions(models, local, onOpenPage)
    val actions = object : TodayActions, SuggestionActions by suggestions {
        override fun openNote(id: String) = onOpenNote(id)
        override fun add() = onAdd()
        override fun holdAdd(pressed: Boolean) = onHoldAdd(pressed)
        override fun retry() = models.controller.changed()
        override fun settings() = onSettings()
    }
    val top = TopSuggestion(problem = setup.health?.headline, labels = setup.labels, backupCard = backupCard, naming = naming)
    TodayContent(state, selectedNoteId, actions, top)
}

/**
 * Today without its models (D432): "Today" and the date; the one suggestion (D420's, moved here from Memory so the backup words are on
 * the first screen); then what was kept today in groups (places, calls, messages, pictures, saved, voice, notes), each a white card
 * of rows that open the note; one Add button; the gear. A sensitive note shows only its safe title, as in Memory (D411).
 */
@Composable
fun TodayContent(state: TodayState, selectedNoteId: String?, actions: TodayActions, top: TopSuggestion = TopSuggestion()) {
    val locale = LocalConfiguration.current.locales[0]
    val date = state.day?.let { DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(it) }.orEmpty()
    LargeTitlePage(
        title = stringResource(R.string.today_title),
        subtitle = date,
        actions = { PageIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_title), actions::settings) },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = Spacing.readableWidth).fillMaxSize()) {
                val suggestion = if (!state.loaded) null else pickSuggestion(top.problem != null, top.backupCard, top.naming != null)
                when {
                    state.failed -> LoadError(actions::retry)
                    else -> Day(state, selectedNoteId, actions, suggestion?.let { { m: Modifier -> TopSuggestionCard(it, top, actions, m) } })
                }
            }
            BarButton(
                Icons.Outlined.Add, stringResource(R.string.capture_open), actions::add, primary = true, onHold = actions::holdAdd,
                size = 56.dp, modifier = Modifier.align(Alignment.BottomEnd).padding(end = margin + 4.dp, bottom = Spacing.m),
            )
        }
    }
}

private val margin = BlockDefaults.PageMargin

@Composable
private fun Day(state: TodayState, selectedNoteId: String?, actions: TodayActions, suggestion: (@Composable (Modifier) -> Unit)?) {
    // which groups the person opened past their first rows; kept while the screen is open
    var opened by rememberSaveable(state.day?.toString()) { mutableStateOf(emptyList<String>()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, top = Spacing.s, bottom = TodayTokens.EndRoom)) {
        if (suggestion != null) item(key = "suggested") { suggestion(Modifier.padding(bottom = Spacing.s)) }
        if (state.loaded && state.empty) {
            item(key = "empty") {
                EmptyState(Icons.Outlined.WbSunny, stringResource(R.string.today_empty_title), stringResource(R.string.today_empty_body))
            }
        }
        if (state.loaded && !state.empty) {
            item(key = "kept") {
                SectionLabel(pluralStringResource(R.plurals.today_kept, state.count, state.count))
            }
            state.groups.forEachIndexed { gi, g ->
                val all = g.kind.name in opened
                group(g, gi, all, selectedNoteId, actions) { opened = opened + g.kind.name }
            }
        }
    }
}

/** A group's small heading and its notes as one white card; past [TodayTokens.GroupFirst] notes, "Show N more" shows the rest here. */
private fun LazyListScope.group(g: TodayGroup, index: Int, all: Boolean, selectedNoteId: String?, actions: TodayActions, onMore: () -> Unit) {
    val shown = if (all) g.items else g.items.take(TodayTokens.GroupFirst)
    val more = g.items.size - shown.size
    item(key = "g-${g.kind}") {
        GroupLabel(g.kind, g.items.size, Modifier.padding(top = if (index == 0) 0.dp else TodayTokens.GroupGap))
    }
    itemsIndexed(shown, key = { _, n -> "n-${g.kind}-${n.id}" }) { i, n ->
        Column(Modifier.cardSlice(i, shown.size, MiuixTheme.colorScheme.surfaceContainer)) {
            if (i > 0) RowDivider(start = TodayTokens.RowDividerStart)
            CaptureRow(n, onClick = { actions.openNote(n.id) }, selected = n.id == selectedNoteId, supporting = todayLine(n))
        }
    }
    if (more > 0) item(key = "more-${g.kind}") {
        MiuixButton(
            onClick = onMore, cornerRadius = 24.dp,
            colors = ButtonDefaults.buttonColors(color = MiuixTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.s).heightIn(min = Spacing.minTouch),
        ) { MiuixText(pluralStringResource(R.plurals.today_show_more, more, more), fontSize = 15.sp) }
    }
}

@Composable
private fun GroupLabel(kind: TodayKind, count: Int, modifier: Modifier) {
    SectionLabel(stringResource(R.string.today_group, stringResource(kind.labelRes()), count), modifier)
}

/** The group's name. */
fun TodayKind.labelRes(): Int = when (this) {
    TodayKind.PLACES -> R.string.today_places
    TodayKind.CALLS -> R.string.today_calls
    TodayKind.MESSAGES -> R.string.today_messages
    TodayKind.PICTURES -> R.string.today_pictures
    TodayKind.SAVED -> R.string.today_saved
    TodayKind.VOICE -> R.string.today_voice
    TodayKind.NOTES -> R.string.today_notes
}

/**
 * The grey line of a row on Today (D432), for what its title does not say already: which way a call went ("Outgoing"; a missed or
 * declined call's title says so), how long a stay was (its title has the times). Any other note: its summary, as in Memory (null here).
 */
@Composable
internal fun todayLine(item: Item): String? {
    item.call?.let { c -> return if (c.type == CallType.INCOMING || c.type == CallType.OUTGOING) stringResource(c.type.labelRes()) else null }
    item.stay?.let { s -> return durationText(s.durationMs / 1000) }
    return null
}
