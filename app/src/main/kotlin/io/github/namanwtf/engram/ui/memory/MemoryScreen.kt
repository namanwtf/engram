package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmSearchField
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.SuggestionCard
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.shownSnippet
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.MemoryState
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.Suggestion
import io.github.namanwtf.engram.ui.state.pickSuggestion
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixProgress
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the Memory screen does when tapped; the screenshot tests pass no-ops. */
interface MemoryActions {
    fun query(q: String) {}
    fun openNote(id: String) {}
    /** "Add": the capture pill (a note, or a picture). */
    fun add() {}
    /** "Add" held (true) and let go (false): the pill records a voice note while it is held (D291). */
    fun holdAdd(pressed: Boolean) {}
    fun loadMore() {}
    fun searchMore() {}
    fun retry() {}
    /** The gear: Settings (D420). */
    fun settings() {}
    /** "Ask Atom" under the search field (D115, D373), with the words in the field. */
    fun ask(question: String) {}
    /** What the Ask panel's own buttons do (Stop, Copy, Close, Save, an approval). */
    val askActions: AskActions

    // the suggestion at the top (D420)
    fun fixHealth(p: HealthProblem) {}
    fun healthNormal(p: HealthProblem.Quiet) {}
    fun healthLeave(p: HealthProblem.TextFailed) {}
    fun openBackup() {}
    fun dismissBackupCard() {}
    fun namePlace(anchorItemId: String, name: String, label: PlaceLabel) {}
    fun ignorePlace(anchorItemId: String) {}
    /** The question about a place was shown (D424): it is asked that day only. */
    fun placeAsked(anchorItemId: String) {}
}

/**
 * What may sit at the top of Memory, one at a time (D420): a source that looks stopped ([problem], D122, D417, with the apps' names in
 * [labels]), "Save your backup words" ([backupCard], D100), and a regular place to name ([naming], D415).
 */
data class MemoryTop(
    val problem: HealthProblem? = null,
    val labels: Map<String, String> = emptyMap(),
    val backupCard: Boolean = false,
    val naming: NamingCandidate? = null,
)

/**
 * The Memory screen (D419, plan section 5, screen 1), the models' side of [MemoryContent]. It is the start screen (D420): the gear
 * opens Settings, Add opens the capture pill, and back from it leaves the app.
 */
@Composable
fun MemoryScreen(
    models: SessionModels, selectedNoteId: String?, onOpenNote: (String) -> Unit, onSettings: () -> Unit, onOpenPage: (SettingsPage) -> Unit,
    onAdd: () -> Unit, onHoldAdd: (Boolean) -> Unit,
) {
    val memory = models.memory
    val search = memory.search
    val state by memory.state.collectAsStateWithLifecycle()
    val found by search.state.collectAsStateWithLifecycle()
    val backupCard by memory.backupCard.collectAsStateWithLifecycle()
    val setup by models.setup.state.collectAsStateWithLifecycle()
    // back from Android's settings (a permission given or taken away): the health line looks again
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { models.setup.refresh() }
    // the calls-and-places model is there in the app, not in previews and screenshot tests
    val local = LocalCallsPlaces.current
    val naming = local?.let { m -> m.state.collectAsStateWithLifecycle().value.naming }
    val ai = models.ai
    val aiSettings by ai.settings.collectAsStateWithLifecycle()
    val atomPresent by ai.present.collectAsStateWithLifecycle()
    LaunchedEffect(ai) { ai.checkPresent() }
    val asked by ai.ask.collectAsStateWithLifecycle()
    val askActions = object : AskActions {
        // a source under Atom's answer opens as a note
        override fun openItem(id: String) = onOpenNote(id)
        override fun stopAi() = ai.cancelAsk()
        override fun closeAsk() = ai.clearAsk()
        override fun saveAsk() = ai.saveAsk()
        override fun aiApproval(error: AiError, provider: String?) = ai.openApproval(error, provider)
        override fun copied() = models.controller.message(R.string.msg_copied)
    }
    val actions = object : MemoryActions {
        override fun query(q: String) { search.query = q; ai.queryChanged(q) }
        override fun openNote(id: String) = onOpenNote(id)
        override fun add() = onAdd()
        override fun holdAdd(pressed: Boolean) = onHoldAdd(pressed)
        override fun loadMore() = memory.loadMore()
        override fun searchMore() = search.loadMore()
        override fun retry() = memory.retry()
        override fun settings() = onSettings()
        override fun ask(question: String) = ai.ask(question)
        override val askActions: AskActions = askActions
        override fun fixHealth(p: HealthProblem) {
            when (p.fix) {
                HealthFix.SOURCE_ACCESS -> models.setup.fixAccess(CaptureSource.parse((p as? HealthProblem.AccessLost)?.source ?: p.key))
                HealthFix.RECONNECT_LISTENER -> models.setup.reconnectListener()
                // "Keep Engram running": battery saving and the maker's own settings, auto-launch among them (D417)
                HealthFix.BACKGROUND, HealthFix.AUTO_LAUNCH -> onOpenPage(SettingsPage.RUNNING)
                HealthFix.READ_NOW -> models.shots.readNow()
                HealthFix.READ_AGAIN -> models.shots.readAgain()
                HealthFix.MODELS -> onOpenPage(SettingsPage.MODELS)
            }
        }
        override fun healthNormal(p: HealthProblem.Quiet) = models.setup.markNormal(p)
        override fun healthLeave(p: HealthProblem.TextFailed) = models.shots.leaveFailed()
        override fun openBackup() = onOpenPage(SettingsPage.BACKUP)
        override fun dismissBackupCard() = memory.dismissBackupCard()
        override fun namePlace(anchorItemId: String, name: String, label: PlaceLabel) { local?.namePlace(anchorItemId, name, label) }
        override fun ignorePlace(anchorItemId: String) { local?.ignorePlace(anchorItemId) }
        override fun placeAsked(anchorItemId: String) { local?.placeAsked(anchorItemId) }
    }
    // an answer belongs under the words it was asked with: one asked for other words is not shown here
    val ask = asked?.takeIf { run -> (run.origin as? AiOrigin.Ask)?.question?.trim().equals(search.query.trim(), ignoreCase = true) }
    val top = MemoryTop(problem = setup.health?.headline, labels = setup.labels, backupCard = backupCard, naming = naming)
    MemoryContent(state, search.query, found, selectedNoteId, actions, MemoryAi(aiSettings.on && atomPresent, ask), top)
}

/**
 * The Memory screen without its models: one search field; "Ask Atom" right under it, only with "Use Atom's AI" on and Atom on this
 * phone (D373), and it asks only on its tap; one suggestion ([top], D420); the notes the person pinned, then the newest, each as a
 * title, one line, where it came from and when (a code never shows in a list, D411); one Add button; the gear for Settings. Typing
 * searches; a tapped note opens the Note screen ([MemoryActions.openNote]).
 */
@Composable
fun MemoryContent(
    state: MemoryState,
    query: String,
    found: SearchState,
    selectedNoteId: String?,
    actions: MemoryActions,
    ai: MemoryAi = MemoryAi(),
    top: MemoryTop = MemoryTop(),
) {
    val searching = query.isNotBlank()
    LargeTitlePage(
        title = stringResource(R.string.memory_title),
        actions = { PageIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_title), actions::settings) },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = Spacing.readableWidth).fillMaxSize()) {
                CalmSearchField(
                    query, actions::query, placeholder = stringResource(R.string.search_hint), closeLabel = stringResource(R.string.memory_search_clear),
                    onClose = { actions.query("") }, modifier = Modifier.padding(horizontal = margin, vertical = Spacing.xs),
                )
                if (ai.on) AskRow(query, ai.ask, actions)
                if (searching && (found.key?.query != query.trim() || found.phase == SearchPhase.LOADING)) {
                    MiuixProgress(progress = null, modifier = Modifier.fillMaxWidth().padding(horizontal = margin + 8.dp, vertical = 4.dp))
                }
                // one suggestion at a time, the most useful (D420); not over a search
                val suggestion = if (searching || !state.loaded) null else pickSuggestion(top.problem != null, top.backupCard, top.naming != null)
                when {
                    searching -> Results(query, found, selectedNoteId, actions, ai.ask)
                    state.failed -> LoadError(actions::retry)
                    state.empty -> Column {
                        if (suggestion != null) Suggested(suggestion, top, actions)
                        EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.memory_empty_title), stringResource(R.string.memory_empty_body))
                    }
                    else -> Notes(state, selectedNoteId, actions, suggestion, top)
                }
            }
            BarButton(
                Icons.Outlined.Add, stringResource(R.string.capture_open), actions::add, primary = true, onHold = actions::holdAdd,
                size = 56.dp, modifier = Modifier.align(Alignment.BottomEnd).padding(end = margin + 4.dp, bottom = Spacing.m),
            )
        }
    }
}

/** The one suggestion at the top (D420), as the white card it was on Home (D240, D270). */
@Composable
private fun Suggested(suggestion: Suggestion, top: MemoryTop, actions: MemoryActions, modifier: Modifier = Modifier.padding(horizontal = margin, vertical = Spacing.s)) {
    when (suggestion) {
        // a source that looks stopped (D122): the one tap that may fix it
        Suggestion.PROBLEM -> top.problem?.let { p ->
            ProblemRow(
                p, top.labels, onFix = { actions.fixHealth(p) }, modifier = modifier,
                onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.healthNormal(q) } },
                onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.healthLeave(f) } },
            )
        }
        Suggestion.BACKUP -> SuggestionCard(
            title = stringResource(R.string.backup_card_title), body = stringResource(R.string.backup_card_body),
            actionLabel = stringResource(R.string.backup_card_open), onAction = actions::openBackup,
            dismissLabel = stringResource(R.string.backup_card_dismiss), onDismiss = actions::dismissBackupCard, icon = Icons.Outlined.Key, modifier = modifier,
        )
        Suggestion.NAME_PLACE -> top.naming?.let { n ->
            NamePlaceCard(
                n, onName = { name, label -> actions.namePlace(n.anchorItemId, name, label) }, onIgnore = { actions.ignorePlace(n.anchorItemId) },
                modifier = modifier, onShown = { actions.placeAsked(n.anchorItemId) },
            )
        }
    }
}

private val margin = BlockDefaults.PageMargin
/** Room at the end of a list for the Add button. */
private val endRoom = 96.dp

/** "Ask Atom" under the search field: a tap asks Atom the words in the field; with none typed it says what to do first. */
@Composable
private fun AskRow(query: String, run: AiRun?, actions: MemoryActions) {
    if (run is AiRun.Working) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (query.isNotBlank()) LinkPill(stringResource(R.string.memory_ask), onClick = { actions.ask(query) }, icon = Icons.Outlined.AutoAwesome)
        else {
            PillChip(stringResource(R.string.memory_ask), icon = Icons.Outlined.AutoAwesome, onPage = true)
            // short, so it is whole at the largest font size too; past two lines it ends in an ellipsis, never cut mid-word
            MiuixText(
                stringResource(R.string.memory_ask_type), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Notes(state: MemoryState, selectedNoteId: String?, actions: MemoryActions, suggestion: Suggestion?, top: MemoryTop) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, top = Spacing.s, bottom = endRoom)) {
        if (suggestion != null) item(key = "suggested-" + suggestion.name) { Suggested(suggestion, top, actions, Modifier.padding(bottom = Spacing.s)) }
        if (state.pinned.isNotEmpty()) noteGroup("pinned", R.string.memory_pinned, state.pinned, selectedNoteId, actions)
        if (state.newest.isNotEmpty()) noteGroup("newest", R.string.memory_newest, state.newest, selectedNoteId, actions)
        if (!state.end) item(key = "more") { MoreButton(stringResource(R.string.home_show_more), actions::loadMore) }
    }
}

/** A heading ([label], read inside the lazy item, where composing is allowed) and its notes as one white card. */
private fun LazyListScope.noteGroup(key: String, label: Int, notes: List<Item>, selectedNoteId: String?, actions: MemoryActions) {
    item(key = "$key-h") { SectionLabel(stringResource(label), Modifier.padding(top = if (key == "pinned") 0.dp else Spacing.s)) }
    noteRows(key, notes, selectedNoteId, actions) { null }
}

private fun LazyListScope.noteRows(key: String, notes: List<Item>, selectedNoteId: String?, actions: MemoryActions, line: (Int) -> String?) {
    itemsIndexed(notes, key = { _, n -> "$key-${n.id}" }) { i, n ->
        Column(Modifier.cardSlice(i, notes.size, MiuixTheme.colorScheme.surfaceContainer)) {
            if (i > 0) RowDivider(start = 74.dp)
            CaptureRow(n, onClick = { actions.openNote(n.id) }, selected = n.id == selectedNoteId, supporting = line(i), withDate = true)
        }
    }
}

@Composable
private fun Results(query: String, found: SearchState, selectedNoteId: String?, actions: MemoryActions, ask: AiRun?) {
    val settled = found.key?.query == query.trim()
    when {
        found.phase == SearchPhase.FAILED && settled -> LoadError(actions::retry)
        found.phase == SearchPhase.DONE && settled && found.hits.isEmpty() && ask == null -> EmptyLine(stringResource(R.string.search_nothing, query.trim()))
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, top = Spacing.s, bottom = endRoom)) {
            ask?.let { run -> item(key = "ask") { AskPanel(run, actions.askActions, Modifier.padding(bottom = BlockDefaults.Gap)) } }
            if (found.hits.isNotEmpty()) item(key = "found") { SectionLabel(stringResource(R.string.search_results_label)) }
            val hits = found.hits
            noteRows("hit", hits.map { it.item }, selectedNoteId, actions) { i -> hits[i].shownSnippet() }
            if (found.canLoadMore) item(key = "more") { MoreButton(stringResource(R.string.search_more), actions::searchMore, enabled = !found.loadingMore) }
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    MiuixText(
        text, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xl),
    )
}

@Composable
private fun MoreButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    MiuixButton(
        onClick = onClick, enabled = enabled, cornerRadius = 24.dp,
        // white on the grey page, as a card is
        colors = ButtonDefaults.buttonColors(color = MiuixTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().padding(top = BlockDefaults.Gap).heightIn(min = Spacing.minTouch),
    ) { MiuixText(label, fontSize = 15.sp) }
}
