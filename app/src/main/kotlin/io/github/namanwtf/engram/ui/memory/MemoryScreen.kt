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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmSearchField
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.shownSnippet
import io.github.namanwtf.engram.ui.home.AskPanel
import io.github.namanwtf.engram.ui.home.HomeActions
import io.github.namanwtf.engram.ui.home.HomeAi
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.MemoryState
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.state.SessionModels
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
    /** "Add": the capture pill, as on Home (a note, or a picture). */
    fun add() {}
    /** "Add" held (true) and let go (false): the pill records a voice note while it is held (D291). */
    fun holdAdd(pressed: Boolean) {}
    fun loadMore() {}
    fun searchMore() {}
    fun retry() {}
    /** "Ask Atom" under the search field: Home's Ask (D115, D373), with the words in the field. */
    fun ask(question: String) {}
    /** What the Ask panel's own buttons do (Stop, Copy, Close, Save, an approval): the same Ask as Home's. */
    val askActions: HomeActions
}

/**
 * The Memory screen (D419, plan section 5, screen 1), the models' side of [MemoryContent]. Built beside Home, which stays the start
 * screen until a later change: it is opened from Settings, Extras, and back from it is Home.
 */
@Composable
fun MemoryScreen(models: SessionModels, selectedNoteId: String?, onOpenNote: (String) -> Unit, onBack: () -> Unit, onAdd: () -> Unit, onHoldAdd: (Boolean) -> Unit) {
    val memory = models.memory
    val search = memory.search
    val state by memory.state.collectAsStateWithLifecycle()
    val found by search.state.collectAsStateWithLifecycle()
    val ai = models.ai
    val aiSettings by ai.settings.collectAsStateWithLifecycle()
    val atomPresent by ai.present.collectAsStateWithLifecycle()
    LaunchedEffect(ai) { ai.checkPresent() }
    val asked by ai.ask.collectAsStateWithLifecycle()
    val askActions = object : HomeActions {
        override fun query(q: String) { search.query = q; ai.queryChanged(q) }
        override fun tab(t: HomeTab) = Unit
        override fun filter(f: FeedFilter) = Unit
        // a source under Atom's answer opens as a note
        override fun openItem(id: String) = onOpenNote(id)
        override fun cardAction(card: Card, action: CardAction) = Unit
        override fun promiseDone(p: PromiseEntry) = Unit
        override fun loadMore() = memory.loadMore()
        override fun searchMore() = search.loadMore()
        override fun retry() = memory.retry()
        override fun openBackup() = Unit
        override fun dismissBackupCard() = Unit
        override fun settings() = Unit
        override fun stopAi() = ai.cancelAsk()
        override fun closeAsk() = ai.clearAsk()
        override fun saveAsk() = ai.saveAsk()
        override fun aiApproval(error: AiError, provider: String?) = ai.openApproval(error, provider)
        override fun copied() = models.controller.message(R.string.msg_copied)
    }
    val actions = object : MemoryActions {
        override fun query(q: String) = askActions.query(q)
        override fun openNote(id: String) = onOpenNote(id)
        override fun add() = onAdd()
        override fun holdAdd(pressed: Boolean) = onHoldAdd(pressed)
        override fun loadMore() = memory.loadMore()
        override fun searchMore() = search.loadMore()
        override fun retry() = memory.retry()
        override fun ask(question: String) = ai.ask(question)
        override val askActions: HomeActions = askActions
    }
    // an answer to a question asked on Home belongs under Home's search: only one asked here is shown here
    val ask = asked?.takeIf { run -> (run.origin as? AiOrigin.Ask)?.question?.trim().equals(search.query.trim(), ignoreCase = true) }
    MemoryContent(state, search.query, found, selectedNoteId, actions, HomeAi(aiSettings.on && atomPresent, ask), onBack)
}

/**
 * The Memory screen without its models: one search field; "Ask Atom" right under it, only with "Use Atom's AI" on and Atom on this
 * phone (as Home's Ask, D373), and it asks only on its tap; the notes the person pinned, then the newest, each as a title, one line,
 * where it came from and when (a code never shows in a list, D411); one Add button. Typing searches; a tapped note opens the Note
 * screen ([MemoryActions.openNote]).
 */
@Composable
fun MemoryContent(
    state: MemoryState,
    query: String,
    found: SearchState,
    selectedNoteId: String?,
    actions: MemoryActions,
    ai: HomeAi = HomeAi(),
    onBack: (() -> Unit)? = null,
) {
    val searching = query.isNotBlank()
    LargeTitlePage(title = stringResource(R.string.memory_title), onBack = onBack) {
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
                when {
                    searching -> Results(query, found, selectedNoteId, actions, ai.ask)
                    state.failed -> LoadError(actions::retry)
                    state.empty -> EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.memory_empty_title), stringResource(R.string.memory_empty_body))
                    else -> Notes(state, selectedNoteId, actions)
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
            MiuixText(stringResource(R.string.memory_ask_type), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2)
        }
    }
}

@Composable
private fun Notes(state: MemoryState, selectedNoteId: String?, actions: MemoryActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, top = Spacing.s, bottom = endRoom)) {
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
