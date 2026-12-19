package io.github.namanwtf.engram.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.ui.semantics.Role
import io.github.namanwtf.engram.core.brief.OLD_SHOTS_CAP
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.ui.common.displaySummary
import io.github.namanwtf.engram.ui.common.sentenceStart
import io.github.namanwtf.engram.ui.state.OldShotsHint
import io.github.namanwtf.engram.ui.state.Suggestion
import io.github.namanwtf.engram.ui.state.pickSuggestion
import top.yukonga.miuix.kmp.basic.Card
import androidx.compose.foundation.lazy.itemsIndexed
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.CalmSearchField
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CaptureTile
import io.github.namanwtf.engram.ui.common.EventCard
import io.github.namanwtf.engram.ui.common.FloatingBottomBar
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.SegmentedPill
import io.github.namanwtf.engram.ui.common.SuggestionCard
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.core.people.LoopKind
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.previewId
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.KindTile
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.RankKey
import io.github.namanwtf.engram.ui.state.Ranked
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.SetupGuide
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixProgress
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What Home does when tapped; the screenshot tests pass no-ops. */
interface HomeActions {
    fun query(q: String)
    fun tab(t: HomeTab)
    fun filter(f: FeedFilter)
    fun openItem(id: String)
    fun cardAction(card: Card, action: CardAction)
    fun promiseDone(p: PromiseEntry)
    /** The circle of a missed call or a question asked in TASKS (D340). */
    fun loopDone(l: OpenLoop) {}
    fun loadMore()
    fun searchMore()
    fun retry()
    fun openBackup()
    fun dismissBackupCard()
    fun settings()

    /** "Add" in the floating bar: the capture pill (a note, or a picture). */
    fun add() {}
    /** "Add" pressed and held (true) and let go (false): the pill records a voice note while it is held (D291). */
    fun holdAdd(pressed: Boolean) {}

    // AI from Atom (D115): every one of these is a tap; the screenshot tests leave them as no-ops
    fun ask(question: String, work: Boolean = false) {}
    fun stopAi() {}
    fun stopCardAi() {}
    fun closeAsk() {}
    fun saveAsk() {}
    fun aiCard(card: Card) {}
    fun closeCardAi() {}
    fun aiApproval(error: AiError, provider: String?) {}
    fun copied() {}

    // setup and health (D120, D122)
    fun openSetup() {}
    fun dismissSetup() {}
    fun fixHealth(p: HealthProblem) {}
    fun healthNormal(p: HealthProblem.Quiet) {}
    fun healthLeave(p: HealthProblem.TextFailed) {}

    // old screenshots to clear, the suggestion (D273): the review opens; "Not now" puts it away
    fun openOldShots() {}
    fun dismissOldShots() {}

    // what matters (D170 to D173)
    fun feedback(r: Ranked, signal: Signal) {}
    fun openMatters() {}
    fun dismissMatters() {}
}

/** What Home shows of the setup guide and the health report: the quiet card ([progress] done of all) and the one line when something is wrong. */
data class HomeSetup(val progress: Pair<Int, Int>? = null, val problem: HealthProblem? = null, val labels: Map<String, String> = emptyMap())

/**
 * Home (D102, D202, D270): "For you" (a headline that counts what is to do and coming, then SUGGESTED, EVENTS, TASKS and the newest
 * CAPTURES) and "Captures" (kind tiles over every capture, as a grid of tiles by day, D330), switched in the floating bar at the bottom, with Settings,
 * search and Add beside the switch. Nothing sits above the headline: "Lock now" is in Settings' menu (D274).
 */
@Composable
fun HomeScreen(
    models: SessionModels, selectedItemId: String?, onOpenItem: (String) -> Unit, onSettings: () -> Unit, onOpenBackup: () -> Unit,
    onOpenSetup: () -> Unit = {},
    onOpenMatters: () -> Unit = {},
    onOpenPage: (SettingsPage) -> Unit = {},
    onAdd: () -> Unit = {},
    onHoldAdd: (Boolean) -> Unit = {},
) {
    val home = models.home
    val search = models.search
    val state by home.state.collectAsStateWithLifecycle()
    val tab by home.tab.collectAsStateWithLifecycle()
    val filter by home.filter.collectAsStateWithLifecycle()
    val found by search.state.collectAsStateWithLifecycle()
    val backupCard by home.backupCard.collectAsStateWithLifecycle()
    val pending by home.pendingConfirm.collectAsStateWithLifecycle()
    val ai = models.ai
    val aiSettings by ai.settings.collectAsStateWithLifecycle()
    val asked by ai.ask.collectAsStateWithLifecycle()
    val cardAi by ai.card.collectAsStateWithLifecycle()
    val setup by models.setup.state.collectAsStateWithLifecycle()
    // back from Android's settings (a permission given or taken away): the line and the card look again
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { models.setup.refresh() }
    val actions = object : HomeActions {
        override fun query(q: String) { search.query = q; ai.queryChanged(q) }
        override fun tab(t: HomeTab) { home.tab.value = t }
        override fun filter(f: FeedFilter) = home.setFilter(f)
        override fun openItem(id: String) = onOpenItem(id)
        override fun cardAction(card: Card, action: CardAction) = home.onCardAction(card, action)
        override fun promiseDone(p: PromiseEntry) = home.promiseDone(p)
        override fun loopDone(l: OpenLoop) = home.loopDone(l)
        override fun loadMore() = home.loadMore()
        override fun searchMore() = search.loadMore()
        override fun retry() = home.retry()
        override fun openBackup() = onOpenBackup()
        override fun dismissBackupCard() = home.dismissBackupCard()
        override fun settings() = onSettings()
        override fun add() = onAdd()
        override fun holdAdd(pressed: Boolean) = onHoldAdd(pressed)
        override fun ask(question: String, work: Boolean) = ai.ask(question, work)
        override fun stopAi() = ai.cancelAsk()
        override fun stopCardAi() = ai.cancelCard()
        override fun closeAsk() = ai.clearAsk()
        override fun saveAsk() = ai.saveAsk()
        override fun aiCard(card: Card) = ai.forCard(card)
        override fun closeCardAi() = ai.clearCard()
        override fun aiApproval(error: AiError, provider: String?) = ai.openApproval(error, provider)
        override fun copied() = models.controller.message(R.string.msg_copied)
        override fun openSetup() = onOpenSetup()
        override fun dismissSetup() = models.setup.snoozeCard()
        override fun fixHealth(p: HealthProblem) {
            when (p.fix) {
                HealthFix.SOURCE_ACCESS -> models.setup.fixAccess(CaptureSource.parse((p as? HealthProblem.AccessLost)?.source ?: p.key))
                HealthFix.RECONNECT_LISTENER -> models.setup.reconnectListener()
                // the background steps: battery saving and the maker's own settings, auto-launch among them
                HealthFix.BACKGROUND, HealthFix.AUTO_LAUNCH -> onOpenSetup()
                HealthFix.READ_NOW -> models.shots.readNow()
                HealthFix.READ_AGAIN -> models.shots.readAgain()
                HealthFix.MODELS -> onOpenPage(SettingsPage.MODELS)
            }
        }
        override fun healthNormal(p: HealthProblem.Quiet) = models.setup.markNormal(p)
        override fun healthLeave(p: HealthProblem.TextFailed) = models.shots.leaveFailed()
        override fun feedback(r: Ranked, signal: Signal) = home.feedback(r, signal)
        override fun openMatters() = onOpenMatters()
        override fun dismissMatters() = home.dismissMattersCard()
        override fun openOldShots() = onOpenPage(SettingsPage.OLD_SCREENSHOTS)
        override fun dismissOldShots() = home.dismissOldShots()
    }
    val homeSetup = HomeSetup(
        progress = if (setup.cardShown) SetupGuide.progress(setup.steps) else null,
        problem = setup.health?.headline, labels = setup.labels,
    )
    HomeContent(state, tab, filter, search.query, found, backupCard, selectedItemId, actions, HomeAi(aiSettings.on, asked, workQuestion = aiSettings.mode == AiMode.CLOUD && aiSettings.workInCloud), homeSetup)
    pending?.let { p -> ConfirmCardActionDialog(p, onConfirm = home::confirmPending, onDismiss = home::cancelPending) }
    cardAi?.let { AiCardDialog(it, actions) }
}

/**
 * The page of Home without its models: the screenshot tests draw it with made-up data. The floating bar sits over the bottom of the
 * list; search opens over the top of it and closes with back or its own close button.
 */
@Composable
fun HomeContent(
    state: HomeState,
    tab: HomeTab,
    filter: FeedFilter,
    query: String,
    found: SearchState,
    backupCard: Boolean,
    selectedItemId: String?,
    actions: HomeActions,
    ai: HomeAi = HomeAi(),
    setup: HomeSetup = HomeSetup(),
) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searching = searchOpen || query.isNotBlank()
    val closeSearch = { actions.query(""); searchOpen = false }
    BackHandler(enabled = searching) { closeSearch() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // a narrow pane (the list beside an open thing on an unfolded phone): smaller round buttons, so the switch keeps its words
        val compact = maxWidth < 380.dp
        val barSize = if (compact) 48.dp else 52.dp
        Column(Modifier.fillMaxSize()) {
            if (searching) SearchField(query, actions::query, onClose = closeSearch)
            when {
                searching -> SearchResults(query, found, selectedItemId, actions, ai)
                state.failed -> LoadError(actions::retry)
                tab == HomeTab.FOR_YOU -> CompositionLocalProvider(LocalFeedbackOn provides state.mattersOn) { ForYou(state, backupCard, selectedItemId, actions, ai.on, setup) }
                else -> Captures(state, filter, selectedItemId, actions)
            }
        }
        // at a large font size the switch has a row of its own above the round buttons, so its words are never cut
        val tall = largeFont()
        val switch = @Composable { m: Modifier ->
            SegmentedPill(
                options = listOf(
                    stringResource(R.string.home_tab_for_you) to Icons.Outlined.AutoAwesome,
                    stringResource(R.string.home_tab_captures) to Icons.Outlined.GridView,
                ),
                selected = tab.ordinal,
                onSelect = { i -> if (searching) closeSearch(); actions.tab(HomeTab.entries[i]) },
                modifier = m,
                height = barSize,
            )
        }
        FloatingBottomBar(Modifier.align(Alignment.BottomCenter), top = if (tall) ({ switch(Modifier.fillMaxWidth()) }) else null) {
            BarButton(Icons.Outlined.Person, stringResource(R.string.settings_title), actions::settings, size = barSize)
            if (tall) Box(Modifier.weight(1f)) else switch(Modifier.weight(1f))
            BarButton(Icons.Outlined.Search, stringResource(R.string.home_search_open), { searchOpen = true }, size = barSize)
            BarButton(Icons.Outlined.Add, stringResource(R.string.capture_open), actions::add, primary = true, size = barSize, onHold = actions::holdAdd)
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    // opened from the bar with nothing typed: the keyboard comes up at once
    CalmSearchField(
        query, onQuery, placeholder = stringResource(R.string.search_hint), closeLabel = stringResource(R.string.home_search_close),
        onClose = onClose, focusNow = query.isEmpty(), modifier = Modifier.padding(horizontal = pageMargin, vertical = Spacing.s),
    )
}

private val pageMargin = BlockDefaults.PageMargin
/** Room at the end of a list for the floating bar: taller at a large font size, where the switch has a row of its own. */
@Composable
private fun barClearance() = if (largeFont()) BlockDefaults.BarClearanceTall else BlockDefaults.BarClearance

@Composable
private fun OneLine(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xl),
    )
}

// ---- For you ---------------------------------------------------------------------------------------------------------------

/**
 * One row of TASKS: a card that asks something of the person (a reply owed, a follow-up), a promise of theirs, or a loop no card stands
 * for (a missed call, a question they asked, D340).
 */
internal sealed interface HomeTask {
    /** Its key in [HomeState.ranked]. */
    val key: String
    /** When it is due, if it says. */
    val due: Long?

    class OfCard(val card: Card) : HomeTask {
        override val key get() = RankKey.card(card)
        override val due: Long? get() = null
    }

    class OfPromise(val promise: PromiseEntry) : HomeTask {
        override val key get() = RankKey.promise(promise)
        override val due: Long? get() = promise.commitment.dueAt
    }

    class OfLoop(val loop: OpenLoop) : HomeTask {
        override val key get() = "loop:" + loop.id
        override val due: Long? get() = loop.dueAt
    }
}

/**
 * What For you shows, sorted into its sections (D270), and the counts of its headline. EVENTS are the trip cards and the dates found
 * in what was kept; TASKS are the other cards and the person's open promises, those with a due time first (soonest first), then the
 * rest as the ranking put them. The headline counts every event and every task in [tasks], also the ones TASKS keeps behind "N more"
 * past the first [MAX_TASK_ROWS]; it leaves out only the cards the ranking put below the line ([HomeState.later]), which "N more" also
 * opens.
 */
internal class ForYouParts(state: HomeState) {
    /** Trips and bookings, then the dates found in what was kept: one wide card each. */
    val travel = state.cards.filter { it.kind == CardKind.TRAVEL }
    val dates = state.dates
    val events = travel.size + dates.size

    val tasks: List<HomeTask> = (state.cards.filter { it.kind != CardKind.TRAVEL }.map { HomeTask.OfCard(it) } + state.promises.map { HomeTask.OfPromise(it) } + state.loops.map { HomeTask.OfLoop(it) })
        .sortedWith(compareBy<HomeTask> { it.due == null }.thenBy { it.due ?: 0L }.thenByDescending { state.ranked[it.key]?.score?.value ?: 0.0 })
    /** The rows TASKS shows before "N more". */
    val firstTasks = tasks.take(MAX_TASK_ROWS)
    /** Behind "N more": the rest of [tasks], and the cards the ranking put below the line ([HomeState.later]). */
    val moreTasks = tasks.size - firstTasks.size + state.later.size

    companion object {
        const val MAX_TASK_ROWS = 5
    }
}

@Composable
private fun ForYou(state: HomeState, backupCard: Boolean, selectedItemId: String?, actions: HomeActions, aiOn: Boolean, setup: HomeSetup = HomeSetup()) {
    val aiAction: ((Card) -> Unit)? = if (aiOn) actions::aiCard else null
    var tasksOpen by rememberSaveable { mutableStateOf(false) }
    // the calls-and-places model is there in the app, not in previews and screenshot tests
    val local = LocalCallsPlaces.current
    val naming = local?.let { m -> m.state.collectAsStateWithLifecycle().value.naming }
    val parts = ForYouParts(state)
    val pad = Modifier.padding(horizontal = pageMargin)
    // one suggestion at a time, the most useful (D270)
    val suggestion = if (!state.loaded) null else pickSuggestion(
        problem = setup.problem != null, backup = backupCard, setup = setup.progress != null, oldShots = state.oldShots != null,
        namePlace = naming != null && local != null, matters = state.mattersCard,
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = Spacing.s, bottom = barClearance()), verticalArrangement = Arrangement.spacedBy(BlockDefaults.Gap)) {
        if (state.loaded) item(key = "headline") { Headline(state, parts, pad) }
        if (suggestion != null) {
            item(key = "suggested-h") { SectionLabel(stringResource(R.string.home_suggested), pad) }
            item(key = "suggested-" + suggestion.name) {
                when (suggestion) {
                    // a source that looks stopped (D122): the one tap that may fix it
                    Suggestion.PROBLEM -> setup.problem?.let { p ->
                        ProblemRow(
                            p, setup.labels, onFix = { actions.fixHealth(p) }, modifier = pad, onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.healthNormal(q) } },
                            onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.healthLeave(f) } },
                        )
                    }
                    Suggestion.BACKUP -> SuggestionCard(
                        title = stringResource(R.string.backup_card_title), body = stringResource(R.string.backup_card_body),
                        actionLabel = stringResource(R.string.backup_card_open), onAction = actions::openBackup,
                        dismissLabel = stringResource(R.string.backup_card_dismiss), onDismiss = actions::dismissBackupCard, icon = Icons.Outlined.Key, modifier = pad,
                    )
                    Suggestion.SETUP -> setup.progress?.let { (done, total) ->
                        SuggestionCard(
                            title = stringResource(R.string.home_setup_title), body = pluralStringResource(R.plurals.home_setup_body, total, done, total),
                            actionLabel = stringResource(R.string.home_setup_open), onAction = actions::openSetup,
                            dismissLabel = stringResource(R.string.home_setup_dismiss), onDismiss = actions::dismissSetup, icon = Icons.Outlined.Checklist, modifier = pad,
                        )
                    }
                    Suggestion.OLD_SHOTS -> state.oldShots?.let { OldShotsCard(it, actions, pad) }
                    Suggestion.NAME_PLACE -> if (naming != null && local != null) {
                        Box(pad) { NamePlaceCard(naming, onName = { name, label -> local.namePlace(naming.anchorItemId, name, label) }, onIgnore = { local.ignorePlace(naming.anchorItemId) }) }
                    }
                    Suggestion.MATTERS -> SuggestionCard(
                        title = stringResource(R.string.home_matters_title), body = stringResource(R.string.home_matters_body),
                        actionLabel = stringResource(R.string.home_matters_open), onAction = actions::openMatters,
                        dismissLabel = stringResource(R.string.action_not_now), onDismiss = actions::dismissMatters,
                        dismissDescription = stringResource(R.string.home_matters_dismiss), icon = Icons.Outlined.FavoriteBorder, modifier = pad,
                    )
                }
            }
        }
        if (parts.events > 0) {
            item(key = "events-h") { SectionLabel(stringResource(R.string.home_events), pad) }
            item(key = "events") {
                if (parts.events == 1) {
                    Box(pad) {
                        parts.travel.firstOrNull()?.let { TravelCard(it, state.sources[it.sourceRef], state.ranked[RankKey.card(it)], it.sourceRef == selectedItemId, actions, aiAction) }
                        parts.dates.firstOrNull()?.let { DateCard(it, state.ranked[RankKey.date(it)], it.item.id == selectedItemId, actions) }
                    }
                } else {
                    // a row the person swipes through; each card as tall as its own words and picture (they have no buttons to line up)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val width = maxWidth * 0.86f
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = pageMargin),
                            horizontalArrangement = Arrangement.spacedBy(BlockDefaults.Gap),
                        ) {
                            for (c in parts.travel) key("travel-" + c.id) {
                                TravelCard(c, state.sources[c.sourceRef], state.ranked[RankKey.card(c)], c.sourceRef == selectedItemId, actions, aiAction, Modifier.width(width))
                            }
                            for (d in parts.dates) key("date-" + d.item.id) {
                                DateCard(d, state.ranked[RankKey.date(d)], d.item.id == selectedItemId, actions, Modifier.width(width))
                            }
                        }
                    }
                }
            }
        }
        if (parts.tasks.isNotEmpty() || state.later.isNotEmpty()) {
            item(key = "tasks-h") { SectionLabel(stringResource(R.string.home_tasks), pad) }
            item(key = "tasks") {
                GroupCard(pad) {
                    val shown = if (tasksOpen) parts.tasks else parts.firstTasks
                    for (t in shown) key(t.key) { TaskOf(t, state, selectedItemId, actions, aiAction) }
                    if (tasksOpen) for (c in state.later) key("later-" + c.id) { CardTaskRow(c, state.ranked[RankKey.card(c)], selectedItemId, actions, aiAction) }
                    if (parts.moreTasks > 0) {
                        MoreRow(
                            if (tasksOpen) stringResource(R.string.home_tasks_fewer) else pluralStringResource(R.plurals.home_tasks_more, parts.moreTasks, parts.moreTasks),
                            open = tasksOpen,
                        ) { tasksOpen = !tasksOpen }
                    }
                }
            }
        }
        if (state.latest.isNotEmpty()) {
            val seeAll = { seeAllCaptures(actions) }
            item(key = "captures-h") {
                SectionLabel(stringResource(R.string.home_captures), pad, onOpen = seeAll, openLabel = stringResource(R.string.home_captures_open))
            }
            item(key = "captures") { LatestCaptures(state.latest, selectedItemId, actions, seeAll, pad) }
        }
    }
}

/** Whether the rows of For you offer "Not important" and "More like this": only while What matters to me is on (D301). */
private val LocalFeedbackOn = staticCompositionLocalOf { true }

/**
 * "See all" under CAPTURES: the Captures tab with every capture. The kind tile is put back to none first: the tab keeps the last
 * one, so after Screenshots it would open on that list instead.
 */
internal fun seeAllCaptures(actions: HomeActions) {
    actions.filter(FeedFilter.ALL)
    actions.tab(HomeTab.CAPTURES)
}

/** A row of TASKS. */
@Composable
private fun TaskOf(t: HomeTask, state: HomeState, selectedItemId: String?, actions: HomeActions, aiAction: ((Card) -> Unit)?) {
    when (t) {
        is HomeTask.OfCard -> CardTaskRow(t.card, state.ranked[t.key], selectedItemId, actions, aiAction)
        is HomeTask.OfPromise -> PromiseTaskRow(t.promise, state.ranked[t.key], t.promise.item?.id == selectedItemId, actions)
        is HomeTask.OfLoop -> LoopTaskRow(t.loop, t.loop.itemId == selectedItemId, actions)
    }
}

/** The last row of TASKS: "4 more", or "Show fewer" once open. 48 dp high, in the accent colour, one tap. */
@Composable
private fun MoreRow(text: String, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiuixText(text, fontSize = 15.sp, color = MiuixTheme.colorScheme.primary, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MiuixTheme.colorScheme.primary)
    }
}

/**
 * "23 old screenshots you may not need" (D273): the review of old screenshots (D190) as the one suggestion, with up to three of their
 * previews overlapping on the right. "Not now" puts it away for two weeks; "Review" opens the review, where nothing goes without a tap.
 */
@Composable
private fun OldShotsCard(hint: OldShotsHint, actions: HomeActions, modifier: Modifier) {
    val count = if (hint.count >= OLD_SHOTS_CAP) stringResource(R.string.home_old_shots_many, OLD_SHOTS_CAP)
    else pluralStringResource(R.plurals.home_old_shots, hint.count, hint.count)
    SuggestionCard(
        title = stringResource(R.string.home_old_shots_line, count), body = null, emphasis = count,
        actionLabel = stringResource(R.string.home_old_shots_review), onAction = actions::openOldShots,
        dismissLabel = stringResource(R.string.action_not_now), onDismiss = actions::dismissOldShots,
        dismissDescription = stringResource(R.string.home_old_shots_dismiss), modifier = modifier,
        pictures = if (hint.thumbs.isEmpty()) null else ({ OverlappingPictures(hint.thumbs) }),
    )
}

/** Up to three small previews, each a little over the one before and a little lower or higher, as on a desk. */
@Composable
private fun OverlappingPictures(ids: List<String>) {
    val shown = ids.take(3)
    val w = 58.dp
    val step = 30.dp
    Box(Modifier.size(width = w + step * (shown.size - 1), height = 86.dp)) {
        shown.forEachIndexed { i, id ->
            AttachmentPicture(
                id, maxPx = 200, contentDescription = null,
                modifier = Modifier.offset(x = step * i, y = if (i % 2 == 0) 0.dp else 10.dp).size(width = w, height = 76.dp)
                    .clip(RoundedCornerShape(10.dp)).border(2.dp, MiuixTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp)),
            )
        }
    }
}

/**
 * The newest captures (D271) in two fixed columns, each tile put under the shorter column so far, as the grid of Captures does, and
 * a last tile "See all" that opens it. Not a lazy grid: it sits inside For you's list, and eight tiles are drawn at once.
 */
@Composable
private fun LatestCaptures(items: List<Item>, selectedItemId: String?, actions: HomeActions, onSeeAll: () -> Unit, modifier: Modifier) {
    val (left, right) = remember(items) { twoColumns(items) { tileWeight(it) } }
    val seeAllLeft = left.sumOf { tileWeight(it).toDouble() } <= right.sumOf { tileWeight(it).toDouble() }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((column, withSeeAll) in listOf(left to seeAllLeft, right to !seeAllLeft)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (item in column) key(item.id) { CaptureTile(item, onClick = { actions.openItem(item.id) }, selected = item.id == selectedItemId) }
                if (withSeeAll) SeeAllTile(onSeeAll)
            }
        }
    }
}

/** How tall a tile roughly is, for [twoColumns]: a picture is tall, a screenshot taller; words are as tall as they are long. */
private fun tileWeight(item: Item): Float = when {
    item.previewId() != null -> if (item.kind == ItemKind.SCREENSHOT) 1.6f else 1.3f
    else -> 0.45f + minOf(item.displaySummary().length + item.displayTitle().length, 240) / 400f
}

/** [items] in two columns, in order, each into the column that is shorter so far (by [weight]); the left one on a tie. */
internal fun <T> twoColumns(items: List<T>, weight: (T) -> Float): Pair<List<T>, List<T>> {
    val left = ArrayList<T>()
    val right = ArrayList<T>()
    var l = 0f
    var r = 0f
    for (i in items) {
        if (l <= r) { left += i; l += weight(i) } else { right += i; r += weight(i) }
    }
    return left to right
}

@Composable
private fun SeeAllTile(onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), cornerRadius = BlockDefaults.TileRadius) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiuixText(stringResource(R.string.home_see_all), fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

/**
 * "You have 2 tasks and 1 event." The counts in bold; "Nothing due today. Here's what you kept." when there is nothing to do or
 * coming; "Keep something and it shows up here." before anything is kept.
 */
@Composable
private fun Headline(state: HomeState, parts: ForYouParts, modifier: Modifier) {
    val fragments = listOfNotNull(
        parts.tasks.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_count_tasks, it, it) },
        parts.events.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_count_events, it, it) },
    )
    val sentence = when (fragments.size) {
        0 -> stringResource(if (state.empty) R.string.home_headline_empty else R.string.home_headline_nothing)
        1 -> stringResource(R.string.home_headline_1, fragments[0])
        else -> stringResource(R.string.home_headline_2, fragments[0], fragments[1])
    }
    Column(modifier.padding(start = 4.dp, end = 4.dp, top = Spacing.s, bottom = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        MiuixText(bold(sentence, fragments), fontSize = 26.sp, modifier = Modifier.semantics { heading() })
        if (state.empty) MiuixText(stringResource(R.string.home_empty), fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/** [text] with each of [parts] in bold where it first appears (after the one before it). */
private fun bold(text: String, parts: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    var from = 0
    for (p in parts) {
        val at = text.indexOf(p, from)
        if (at < 0) continue
        addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), at, at + p.length)
        from = at + p.length
    }
}

/** One entry of a row's "more" menu. */
private class MenuEntry(val label: String, val icon: ImageVector? = null, val onClick: () -> Unit)

/**
 * The "more" button of a row or a card: one 48 dp button named for the thing ("More options for Riya asked about Friday"). It opens why
 * the thing is shown ([why], [reason]: the line from the ranking and the card's own sentence, D170) and the actions that are not on the
 * row itself: "Tomorrow", "Dismiss", AI from Atom, "Not important", "More like this".
 */
@Composable
private fun MoreMenu(title: String, entries: List<MenuEntry>, why: String? = null, reason: String? = null) {
    if (entries.isEmpty() && why == null && reason.isNullOrBlank()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.feedback_menu, title), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        MenuPopup(open, { open = false }, entries, why, reason)
    }
}

/** What a [MoreMenu] opens, also opened by a long press on an event card (D272). */
@Composable
private fun MenuPopup(open: Boolean, onClose: () -> Unit, entries: List<MenuEntry>, why: String?, reason: String?) {
    DropdownMenu(expanded = open, onDismissRequest = onClose, shape = RoundedCornerShape(16.dp)) {
        if (why != null || !reason.isNullOrBlank()) {
            Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.card_why), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (why != null) Text(why, style = MaterialTheme.typography.bodyMedium)
                if (!reason.isNullOrBlank()) Text(reason, style = MaterialTheme.typography.bodyMedium, color = if (why != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            if (entries.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
        }
        for (e in entries) {
            DropdownMenuItem(
                text = { Text(e.label) }, onClick = { onClose(); e.onClick() },
                leadingIcon = e.icon?.let { i -> { Icon(i, contentDescription = null) } }, modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
        }
    }
}

/** "Not important" and "More like this" (D173), for a thing the ranking showed. */
@Composable
private fun feedbackEntries(ranked: Ranked?, actions: HomeActions): List<MenuEntry> = if (ranked == null || !LocalFeedbackOn.current) emptyList() else listOf(
    MenuEntry(stringResource(R.string.feedback_not_important), Icons.Outlined.ThumbDown) { actions.feedback(ranked, Signal.LESS) },
    MenuEntry(stringResource(R.string.feedback_more), Icons.Outlined.ThumbUp) { actions.feedback(ranked, Signal.MORE) },
)

/** AI from Atom, when it is on (D115): a draft for a reply owed, a summary for a follow-up or a trip. */
@Composable
private fun aiEntry(card: Card, aiAction: ((Card) -> Unit)?): MenuEntry? {
    val label = when (card.kind) {
        CardKind.REPLY_OWED -> R.string.ai_card_draft
        CardKind.FOLLOW_UP, CardKind.TRAVEL -> R.string.ai_card_summarize
        CardKind.OTHER -> null
    }
    return if (aiAction != null && label != null) MenuEntry(stringResource(label), Icons.Outlined.AutoAwesome) { aiAction(card) } else null
}

/**
 * A card that asks something of the person (a reply owed, a follow-up) as a task row: the circle is its "I replied" or "Done", a tap on
 * the words opens what it is about, and everything else ("Draft a reply", "Tomorrow", "Dismiss", AI, feedback) is in its "more" menu.
 */
@Composable
private fun CardTaskRow(card: Card, ranked: Ranked?, selectedItemId: String?, actions: HomeActions, aiAction: ((Card) -> Unit)?) {
    val why = Why.line(LocalResources.current, ranked?.score)
    val done = card.actions.firstOrNull { it.id == "done" }
    val open = card.actions.firstOrNull { it.id == "open" }
    val doneLabel = done?.let { actionLabel(it) }
    val rest = card.actions.filter { it != done && it != open }.map { a -> val l = actionLabel(a); MenuEntry(l) { actions.cardAction(card, a) } }
    val entries = rest + listOfNotNull(aiEntry(card, aiAction)) + feedbackEntries(ranked, actions)
    // the row starts with a capital, whatever the rules wrote; the card itself is not changed (D276)
    val title = sentenceStart(card.title)
    TaskRow(
        title = title,
        // the card's own line (the question asked, when it is due); why the ranking put it here is in its "more" menu
        line = card.subtitle.ifBlank { null },
        onCheck = done?.let { d -> { actions.cardAction(card, d) } },
        checkDescription = doneLabel?.let { stringResource(R.string.task_check, it, title) },
        onClick = open?.let { o -> { actions.cardAction(card, o) } },
        onClickLabel = open?.let { actionLabel(it) },
        selected = card.sourceRef == selectedItemId,
        trailing = { MoreMenu(title, entries, why = why, reason = card.reason) },
    )
}

/**
 * A promise of the person's as a task row: the circle is "Done"; a tap on the words opens where it was said. Its grey line is when it is
 * due ("By Thu, 17 Dec, 18:00"), or else when it was said, or added by hand ([PromiseLine], D286).
 */
@Composable
private fun PromiseTaskRow(p: PromiseEntry, ranked: Ranked?, selected: Boolean, actions: HomeActions) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    // "Send the deck, for Riya": the promise as said ("send the deck"), with a capital at the start of the row only (D276)
    val title = sentenceStart(
        if (p.toName != null) stringResource(R.string.home_promise_to, p.commitment.what, p.toName) else stringResource(R.string.home_promise, p.commitment.what),
    )
    TaskRow(
        title = title,
        line = when (val l = PromiseLine.of(p)) {
            is PromiseLine.Due -> stringResource(R.string.home_task_due, Format.due(resources, l.at, l.dayOnly))
            is PromiseLine.Added -> stringResource(R.string.home_todo_added, Format.dayHeading(resources, Format.day(l.at)))
            is PromiseLine.Said -> stringResource(R.string.home_promise_reason, Format.dayHeading(resources, Format.day(l.at)))
            null -> null
        },
        onCheck = { actions.promiseDone(p) },
        checkDescription = stringResource(R.string.task_check, stringResource(R.string.action_done), title),
        onClick = p.item?.let { item -> { actions.openItem(item.id) } },
        onClickLabel = stringResource(R.string.card_action_open),
        selected = selected,
        trailing = if (ranked != null) ({ MoreMenu(p.commitment.what, feedbackEntries(ranked, actions), why = why) }) else null,
    )
}

/**
 * A missed call not returned ("Call back Asha") or a question the person asked ("You asked Asha: send the lease") as a task row (D340):
 * the circle is the loop's "Done", with Undo; a tap on the words opens the capture it comes from. Its grey line is when it began, or
 * "Probably done?" once nothing has said either way for two weeks (D183).
 */
@Composable
private fun LoopTaskRow(l: OpenLoop, selected: Boolean, actions: HomeActions) {
    val resources = LocalResources.current
    val name = l.personName?.takeIf { it.isNotBlank() }
    val title = sentenceStart(
        when (l.kind) {
            LoopKind.MISSED_CALL -> stringResource(R.string.home_loop_call_back, name ?: l.number ?: l.what)
            else -> if (name != null) stringResource(R.string.home_loop_asked, name, l.what) else stringResource(R.string.home_loop_asked_noone, l.what)
        },
    )
    val at = Format.when_(resources, l.since)
    TaskRow(
        title = title,
        line = when {
            l.probablyDone -> stringResource(R.string.home_loop_probably_done)
            l.kind == LoopKind.MISSED_CALL -> pluralStringResource(R.plurals.home_loop_missed, l.count, l.count, at)
            else -> stringResource(R.string.home_loop_asked_at, at)
        },
        onCheck = { actions.loopDone(l) },
        checkDescription = stringResource(R.string.task_check, stringResource(R.string.action_done), title),
        onClick = { actions.openItem(l.itemId) },
        onClickLabel = stringResource(R.string.card_action_open),
        selected = selected,
        trailing = null,
    )
}

/**
 * A trip as a wide card (D272): its facts as pills, and the picture of what it was found in on the right half when that is a screenshot
 * or a picture. The card stays calm: "Add to calendar", "Dismiss" and the rest (and why it is shown) are in the menu a long press opens,
 * and on the capture's page. [selected]: what it is about is open beside the list (an accent ring).
 */
@Composable
private fun TravelCard(
    card: Card, source: Item?, ranked: Ranked?, selected: Boolean, actions: HomeActions, aiAction: ((Card) -> Unit)?, modifier: Modifier = Modifier,
) {
    val why = Why.line(LocalResources.current, ranked?.score)
    val open = card.actions.firstOrNull { it.id == "open" }
    // the doing first ("Add to calendar"), then putting it away
    val more = card.actions.filter { it != open }.sortedBy { if (it.id == "dismiss" || it.id == "snooze") 1 else 0 }
        .map { a -> val l = actionLabel(a); MenuEntry(l) { actions.cardAction(card, a) } } + listOfNotNull(aiEntry(card, aiAction)) + feedbackEntries(ranked, actions)
    val facts = card.subtitle.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
    var menuOpen by remember { mutableStateOf(false) }
    EventCard(
        title = card.title,
        modifier = modifier,
        selected = selected,
        pills = { facts.forEachIndexed { i, f -> PillChip(f, icon = if (i == 0) card.kind.icon() else null) } },
        picture = source?.previewId()?.let { id -> { AttachmentPicture(id, maxPx = 480, contentDescription = null, modifier = Modifier.fillMaxSize()) } },
        onClick = open?.let { o -> { actions.cardAction(card, o) } },
        onClickLabel = open?.let { actionLabel(it) },
        onLongClick = { menuOpen = true },
        onLongClickLabel = stringResource(R.string.home_event_menu),
        menu = { MenuPopup(menuOpen, { menuOpen = false }, more, why, card.reason) },
    )
}

/**
 * A date found in something kept, coming up: a wide card with when and where it came from, and the picture it was found in on the
 * right half when it has one. A long press opens why it is shown and the feedback.
 */
@Composable
private fun DateCard(d: DateEntry, ranked: Ranked?, selected: Boolean, actions: HomeActions, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    val title = d.item.displayTitle().ifEmpty { stringResource(R.string.item_title) }
    val picture = d.item.previewId()
    var menuOpen by remember { mutableStateOf(false) }
    val entries = feedbackEntries(ranked, actions)
    EventCard(
        title = title,
        modifier = modifier,
        selected = selected,
        pills = {
            PillChip(Format.when_(resources, d.at), icon = Icons.Outlined.Schedule)
            PillChip(stringResource(d.item.source.labelRes()), icon = d.item.source.icon())
        },
        picture = picture?.let { id -> { AttachmentPicture(id, maxPx = 480, contentDescription = null, modifier = Modifier.fillMaxSize()) } },
        note = if (picture == null) stringResource(R.string.home_date_reason, Format.dayHeading(resources, Format.day(d.savedAt))) else null,
        onClick = { actions.openItem(d.item.id) },
        onClickLabel = stringResource(R.string.card_action_open),
        onLongClick = if (ranked != null) ({ menuOpen = true }) else null,
        onLongClickLabel = stringResource(R.string.home_event_menu),
        menu = if (ranked != null) ({ MenuPopup(menuOpen, { menuOpen = false }, entries, why, null) }) else null,
    )
}

// ---- Captures -------------------------------------------------------------------------------------------------------------

@Composable
private fun Captures(state: HomeState, filter: FeedFilter, selectedItemId: String?, actions: HomeActions) {
    val resources = LocalResources.current
    val active = if (state.tiles.any { it.filter == filter }) filter else FeedFilter.ALL
    val full = StaggeredGridItemSpan.FullLine
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pageMargin, end = pageMargin, top = Spacing.s, bottom = barClearance()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp,
    ) {
        // the kind tiles (D330): a tap shows only that kind, a second tap on the same tile shows everything again
        if (state.tiles.isNotEmpty()) {
            item(key = "tiles", span = full) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.tiles, key = { it.filter }) { t ->
                        KindTileView(t, selected = active == t.filter, onClick = { actions.filter(tileTapped(active, t.filter)) })
                    }
                }
            }
        }
        if (state.loaded && state.feed.isEmpty()) item(key = "empty", span = full) { OneLine(stringResource(R.string.home_empty)) }
        // one heading per day, even when the list is not strictly in time order (an import, a page that overlaps): a day twice would be
        // the same key twice, which the grid does not allow
        for ((day, ofDay) in state.feed.groupBy { Format.day(it.createdAt) }) {
            item(key = "day-$day", span = full) { SectionLabel(Format.dayHeading(resources, day)) }
            for (item in ofDay) item(key = item.id) { CaptureTile(item, onClick = { actions.openItem(item.id) }, selected = item.id == selectedItemId) }
        }
        if (!state.feedEnd) item(key = "more", span = full) {
            MiuixButton(onClick = actions::loadMore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch), cornerRadius = 24.dp) {
                MiuixText(stringResource(R.string.home_show_more), fontSize = 15.sp)
            }
        }
    }
}

/**
 * One kind tile (D330), in the shape of a collection on the reference: white, the count small and grey at the top, the name at the
 * bottom, and on the right the newest capture's picture, or the kind's glyph when it has none. One tap target, read as one by TalkBack
 * ("Screenshots, 108", and whether it is the one that is on). [selected]: the list shows only this kind (an accent ring).
 */
@Composable
private fun KindTileView(t: KindTile, selected: Boolean, onClick: () -> Unit) {
    val name = stringResource(t.filter.labelRes())
    val description = stringResource(R.string.captures_tile_description, name, t.count)
    val shape = RoundedCornerShape(BlockDefaults.TileRadius)
    val ring = if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, shape) else Modifier
    // at a large font size the tile grows with its words, so the name is never cut
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    Card(Modifier.width(176.dp * scale).height(96.dp * scale).then(ring), cornerRadius = BlockDefaults.TileRadius) {
        Row(
            Modifier.fillMaxSize()
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .padding(6.dp),
        ) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, top = 6.dp, bottom = 6.dp, end = 4.dp)) {
                MiuixText("${t.count}", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
                Spacer(Modifier.weight(1f))
                MiuixText(name, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val thumb = Modifier.width(46.dp * scale).fillMaxHeight().clip(RoundedCornerShape(12.dp))
            if (t.thumbId != null) {
                AttachmentPicture(t.thumbId, maxPx = 240, contentDescription = null, modifier = thumb)
            } else {
                Box(thumb.background(MiuixTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(t.filter.glyph(), contentDescription = null, tint = MiuixTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

/** What the Captures tab shows after a tap on the tile of [tapped] while [active] is on (D330): that kind, or everything again. */
internal fun tileTapped(active: FeedFilter, tapped: FeedFilter): FeedFilter = if (active == tapped) FeedFilter.ALL else tapped

private fun FeedFilter.labelRes(): Int = when (this) {
    FeedFilter.ALL -> R.string.home_tab_captures
    FeedFilter.SCREENSHOTS -> R.string.filter_screenshots
    FeedFilter.PICTURES -> R.string.filter_pictures
    FeedFilter.VOICE -> R.string.filter_voice
    FeedFilter.NOTES -> R.string.filter_notes
    FeedFilter.SHARED -> R.string.filter_shared
}

private fun FeedFilter.glyph(): ImageVector = when (this) {
    FeedFilter.ALL -> Icons.Outlined.GridView
    FeedFilter.SCREENSHOTS -> Icons.Outlined.Screenshot
    FeedFilter.PICTURES -> Icons.Outlined.Image
    FeedFilter.VOICE -> Icons.Outlined.Mic
    FeedFilter.NOTES -> Icons.AutoMirrored.Outlined.Notes
    FeedFilter.SHARED -> Icons.Outlined.Share
}

// ---- search ------------------------------------------------------------------------------------------------------------------

@Composable
private fun SearchResults(query: String, found: SearchState, selectedItemId: String?, actions: HomeActions, ai: HomeAi) {
    val settled = found.key?.query == query.trim()
    // opened with nothing typed yet: one calm line of what search finds
    if (query.isBlank()) return OneLine(stringResource(R.string.home_search_start))
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        if (!settled || found.phase == SearchPhase.LOADING) {
            MiuixProgress(progress = null, modifier = Modifier.fillMaxWidth().padding(horizontal = pageMargin + 8.dp, vertical = 4.dp))
        }
        // Ask (D115): only when the person turned AI from Atom on, and only on this tap
        if (ai.on && ai.ask !is AiRun.Working) {
            // D174: a typed question is personal and stays on the phone unless the person marks this one question as work; off each time
            var work by remember(query) { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = pageMargin, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (ai.workQuestion) PillChip(stringResource(R.string.ai_ask_work), selected = work, onPage = true, onClick = { work = !work })
                LinkPill(stringResource(R.string.ai_ask), onClick = { actions.ask(query, work); work = false }, icon = Icons.Outlined.AutoAwesome)
            }
        }
        when {
            found.phase == SearchPhase.FAILED && settled -> LoadError(actions::retry)
            found.phase == SearchPhase.DONE && settled && found.hits.isEmpty() && ai.ask == null -> OneLine(stringResource(R.string.search_nothing, query.trim()))
            else -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = pageMargin, end = pageMargin, top = Spacing.s, bottom = barClearance()),
            ) {
                ai.ask?.let { run -> item(key = "ask") { AskPanel(run, actions, Modifier.padding(bottom = BlockDefaults.Gap)) } }
                if (found.hits.isNotEmpty()) item(key = "found") {
                    SectionLabel(stringResource(R.string.search_results_label))
                }
                val count = found.hits.size
                itemsIndexed(found.hits, key = { _, hit -> hit.item.id }) { i, hit: SearchHit ->
                    Column(Modifier.cardSlice(i, count, colors.surfaceContainer)) {
                        if (i > 0) RowDivider(start = 74.dp)
                        CaptureRow(
                            hit.item, onClick = { actions.openItem(hit.item.id) }, selected = hit.item.id == selectedItemId,
                            supporting = hit.snippet.replace("[", "").replace("]", "").ifBlank { null }, withDate = true,
                        )
                    }
                }
                if (found.canLoadMore) item(key = "more") {
                    MiuixButton(
                        onClick = actions::searchMore, enabled = !found.loadingMore, cornerRadius = 24.dp,
                        // white on the grey page, as a card is
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(color = colors.surfaceContainer),
                        modifier = Modifier.fillMaxWidth().padding(top = BlockDefaults.Gap).heightIn(min = Spacing.minTouch),
                    ) { MiuixText(stringResource(R.string.search_more), fontSize = 15.sp) }
                }
            }
        }
    }
}
