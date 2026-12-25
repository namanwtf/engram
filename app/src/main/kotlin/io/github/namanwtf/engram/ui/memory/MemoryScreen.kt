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
import androidx.compose.material.icons.outlined.Search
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmSearchField
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.shownSnippet
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.MemoryState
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
}

/**
 * Which tab shows the Memory screen (D432): the list (Memory), its field ready to find something (Search), or ready to ask Atom (Ask).
 * One screen, one field and one list: Search and Ask only put the field in front, as the person would by tapping it.
 */
enum class MemoryMode { LIST, SEARCH, ASK }

/**
 * The Memory screen (D419, plan section 5, screen 1), the models' side of [MemoryContent]: a tab since D432 (Today is the start
 * screen). The gear opens Settings, Add opens the capture pill. Its one suggestion moved to Today (D432).
 */
@Composable
fun MemoryScreen(
    models: SessionModels, selectedNoteId: String?, onOpenNote: (String) -> Unit, onSettings: () -> Unit,
    onAdd: () -> Unit, onHoldAdd: (Boolean) -> Unit, mode: MemoryMode = MemoryMode.LIST,
) {
    val memory = models.memory
    val search = memory.search
    val state by memory.state.collectAsStateWithLifecycle()
    val found by search.state.collectAsStateWithLifecycle()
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
    }
    // an answer belongs under the words it was asked with: one asked for other words is not shown here
    val ask = asked?.takeIf { run -> (run.origin as? AiOrigin.Ask)?.question?.trim().equals(search.query.trim(), ignoreCase = true) }
    val aiOn = aiSettings.on && atomPresent
    MemoryContent(state, search.query, found, selectedNoteId, actions, MemoryAi(aiOn, ask), if (mode == MemoryMode.ASK && !aiOn) MemoryMode.SEARCH else mode)
}

/**
 * The Memory screen without its models: one search field; "Ask Atom" right under it, only with "Use Atom's AI" on and Atom on this
 * phone (D373), and it asks only on its tap; the notes the person pinned, then the newest, each as a title, one line, where it came
 * from and when (a code never shows in a list, D411); one Add button; the gear for Settings. Typing searches; a tapped note opens the
 * Note screen ([MemoryActions.openNote]). [mode] (D432): Search puts the field in front; Ask too, and says to type a question, which
 * the keyboard's search key asks Atom.
 */
@Composable
fun MemoryContent(
    state: MemoryState,
    query: String,
    found: SearchState,
    selectedNoteId: String?,
    actions: MemoryActions,
    ai: MemoryAi = MemoryAi(),
    mode: MemoryMode = MemoryMode.LIST,
) {
    val searching = query.isNotBlank()
    LargeTitlePage(
        title = stringResource(R.string.memory_title),
        actions = { PageIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_title), actions::settings) },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = Spacing.readableWidth).fillMaxSize()) {
                val asking = mode == MemoryMode.ASK && ai.on
                CalmSearchField(
                    query, actions::query, placeholder = stringResource(if (asking) R.string.memory_ask_hint else R.string.search_hint),
                    closeLabel = stringResource(R.string.memory_search_clear),
                    onClose = { actions.query("") }, modifier = Modifier.padding(horizontal = margin, vertical = Spacing.xs),
                    focusNow = mode != MemoryMode.LIST,
                    // on Ask, the keyboard's key asks Atom the words typed (as "Ask Atom" under the field does)
                    onSubmit = if (asking) ({ if (query.isNotBlank()) actions.ask(query) }) else null,
                    icon = if (asking) Icons.Outlined.AutoAwesome else Icons.Outlined.Search,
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
            // short, so it is whole at the largest font size too; past two lines it ends in an ellipsis, never cut mid-word
            MiuixText(
                stringResource(R.string.memory_ask_type), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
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
