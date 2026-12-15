package io.github.namanwtf.engram.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.BarButton
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CaptureTile
import io.github.namanwtf.engram.ui.common.CardButtonSpec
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
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.common.initialOf
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.previewId
import io.github.namanwtf.engram.ui.people.LocalLoopsEntry
import io.github.namanwtf.engram.ui.people.LoopsEntryRow
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.RankKey
import io.github.namanwtf.engram.ui.state.Ranked
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.SetupGuide
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What Home does when tapped; the screenshot tests pass no-ops. */
interface HomeActions {
    fun query(q: String)
    fun tab(t: HomeTab)
    fun filter(f: FeedFilter)
    fun openItem(id: String)
    fun openPerson(id: String)
    fun cardAction(card: Card, action: CardAction)
    fun promiseDone(p: PromiseEntry)
    fun loadMore()
    fun searchMore()
    fun retry()
    fun openBackup()
    fun dismissBackupCard()
    fun settings()
    fun lock()

    /** "Add" in the floating bar: the capture sheet (note, voice or picture). */
    fun add() {}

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

    // what matters (D170 to D173)
    fun feedback(r: Ranked, signal: Signal) {}
    fun openMatters() {}
    fun dismissMatters() {}
    // the Day page (D153): "Days" opens today, a day's heading in Everything opens that day
    fun openDay(date: java.time.LocalDate) {}
    /** The morning brief or the night review of now (D164). */
    fun openBrief() {}
}

/** What Home shows of the setup guide and the health report: the quiet card ([progress] done of all) and the one line when something is wrong. */
data class HomeSetup(val progress: Pair<Int, Int>? = null, val problem: HealthProblem? = null, val labels: Map<String, String> = emptyMap())

/**
 * Home (D102, D202): "For you" (what needs a look, under a headline that counts it) and "Everything" (every capture, as a grid of tiles by
 * day), switched in the floating bar at the bottom, with Settings, search and Add beside the switch.
 */
@Composable
fun HomeScreen(
    models: SessionModels, selectedItemId: String?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit, onSettings: () -> Unit, onOpenBackup: () -> Unit,
    onOpenSetup: () -> Unit = {},
    onOpenMatters: () -> Unit = {},
    onOpenDay: (java.time.LocalDate) -> Unit = {},
    onOpenPage: (SettingsPage) -> Unit = {},
    onOpenBrief: () -> Unit = {},
    onAdd: () -> Unit = {},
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
        override fun openPerson(id: String) = onOpenPerson(id)
        override fun cardAction(card: Card, action: CardAction) = home.onCardAction(card, action)
        override fun promiseDone(p: PromiseEntry) = home.promiseDone(p)
        override fun loadMore() = home.loadMore()
        override fun searchMore() = search.loadMore()
        override fun retry() = home.retry()
        override fun openBackup() = onOpenBackup()
        override fun dismissBackupCard() = home.dismissBackupCard()
        override fun settings() = onSettings()
        override fun lock() = models.privacy.lockNow()
        override fun add() = onAdd()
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
        override fun openDay(date: java.time.LocalDate) = onOpenDay(date)
        override fun openBrief() = onOpenBrief()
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
                tab == HomeTab.FOR_YOU -> ForYou(state, backupCard, selectedItemId, actions, ai.on, setup)
                else -> Everything(state, filter, selectedItemId, actions)
            }
        }
        // at a large font size the switch has a row of its own above the round buttons, so its words are never cut
        val tall = largeFont()
        val switch = @Composable { m: Modifier ->
            SegmentedPill(
                options = listOf(
                    stringResource(R.string.home_tab_for_you) to Icons.Outlined.AutoAwesome,
                    stringResource(R.string.home_tab_everything) to Icons.Outlined.GridView,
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
            BarButton(Icons.Outlined.Add, stringResource(R.string.capture_open), actions::add, primary = true, size = barSize)
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    // opened from the bar with nothing typed: the keyboard comes up at once
    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { requester.requestFocus() } }
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(stringResource(R.string.search_hint)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_search_close)) } },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s).heightIn(min = 56.dp).focusRequester(requester),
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

/**
 * The top of both tabs: today's date, and the three quiet ways out that used to sit in the title bar: the Day page of today (D153),
 * the brief of now (D164) and "Lock now". Each is a round 48 dp button named for TalkBack.
 */
@Composable
private fun HomeHeader(actions: HomeActions, inset: androidx.compose.ui.unit.Dp = pageMargin) {
    val today = LocalDate.now(Format.clock)
    Row(Modifier.fillMaxWidth().padding(start = inset + 4.dp, end = inset, top = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        MiuixText(
            headerDate(today, LocalConfiguration.current.locales[0]), fontSize = 14.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.weight(1f),
        )
        HeaderButton(Icons.Outlined.Today, stringResource(R.string.home_days)) { actions.openDay(today) }
        HeaderButton(Icons.Outlined.WbSunny, stringResource(R.string.brief_home_open), actions::openBrief)
        HeaderButton(Icons.Outlined.Lock, stringResource(R.string.home_lock_now), actions::lock)
    }
}

/** "Friday, 11 December" in the phone's language and its own order of weekday, day and month ("Freitag, 11. Dezember", "शुक्रवार, 11 दिसंबर"). */
private fun headerDate(day: LocalDate, locale: java.util.Locale): String =
    DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale).format(day)

@Composable
private fun HeaderButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = description, tint = MiuixTheme.colorScheme.onSurfaceSecondary, modifier = Modifier.size(22.dp)) }
}

// ---- For you ---------------------------------------------------------------------------------------------------------------

/**
 * What For you shows, sorted into its sections (D202), and the counts of its headline. Every row of TODAY, NEEDS YOU and COMING UP is
 * counted once, in the fragment of the section it is in: [replies] and [todo] are the rows of TODAY and NEEDS YOU, [coming] the cards of
 * COMING UP. What waits behind "N more for later" is not counted.
 */
internal class ForYouParts(state: HomeState, today: LocalDate = LocalDate.now(Format.clock)) {
    /** Events and bookings: a trip card, or a date found in something kept. */
    val travel = state.cards.filter { it.kind == CardKind.TRAVEL }
    /** Things to answer or do: every other card. */
    val tasks = state.cards.filter { it.kind != CardKind.TRAVEL }
    val datesToday = state.dates.filter { Format.day(it.at) == today }
    val datesLater = state.dates.filter { Format.day(it.at) != today }
    /** A promise due today or already late is for today; the rest wait under "Needs you". */
    val promisesToday = state.promises.filter { p -> p.commitment.dueAt?.let { Format.day(it) <= today } == true }
    val promisesLater = state.promises - promisesToday.toSet()

    /** The rows of each section, as drawn. */
    val todayRows = datesToday.size + promisesToday.size
    val needsRows = tasks.size + promisesLater.size
    val comingRows = travel.size + datesLater.size

    val replies = tasks.count { it.kind == CardKind.REPLY_OWED }
    val todo = todayRows + needsRows - replies
    val coming = comingRows
}

@Composable
private fun ForYou(state: HomeState, backupCard: Boolean, selectedItemId: String?, actions: HomeActions, aiOn: Boolean, setup: HomeSetup = HomeSetup()) {
    val aiAction: ((Card) -> Unit)? = if (aiOn) actions::aiCard else null
    var laterOpen by rememberSaveable { mutableStateOf(false) }
    // the calls-and-places model is there in the app, not in previews and screenshot tests
    val local = LocalCallsPlaces.current
    val naming = local?.let { m -> m.state.collectAsStateWithLifecycle().value.naming }
    val loops = LocalLoopsEntry.current
    val parts = ForYouParts(state)
    val pad = Modifier.padding(horizontal = pageMargin)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = Spacing.xs, bottom = barClearance()), verticalArrangement = Arrangement.spacedBy(BlockDefaults.Gap)) {
        item(key = "header") { HomeHeader(actions) }
        if (state.loaded) item(key = "headline") { Headline(state, parts, pad) }
        // one quiet line when a source looks stopped (D122): shown here, never pushed, with the one tap that may fix it
        setup.problem?.let { p ->
            item(key = "health") {
                ProblemRow(
                    p, setup.labels, onFix = { actions.fixHealth(p) }, modifier = pad, onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.healthNormal(q) } },
                    onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.healthLeave(f) } },
                )
            }
        }
        // the gentle prompts (D203): a suggestion each, "Not now" in grey beside the one thing to do
        setup.progress?.let { (done, total) ->
            item(key = "setup") {
                SuggestionCard(
                    title = stringResource(R.string.home_setup_title), body = pluralStringResource(R.plurals.home_setup_body, total, done, total),
                    actionLabel = stringResource(R.string.home_setup_open), onAction = actions::openSetup,
                    dismissLabel = stringResource(R.string.home_setup_dismiss), onDismiss = actions::dismissSetup, icon = Icons.Outlined.Checklist, modifier = pad,
                )
            }
        }
        if (backupCard) item(key = "backup") {
            SuggestionCard(
                title = stringResource(R.string.backup_card_title), body = stringResource(R.string.backup_card_body),
                actionLabel = stringResource(R.string.backup_card_open), onAction = actions::openBackup,
                dismissLabel = stringResource(R.string.backup_card_dismiss), onDismiss = actions::dismissBackupCard, icon = Icons.Outlined.Key, modifier = pad,
            )
        }
        if (naming != null && local != null) {
            item(key = "name-place") {
                Box(pad) { NamePlaceCard(naming, onName = { name, label -> local.namePlace(naming.anchorItemId, name, label) }, onIgnore = { local.ignorePlace(naming.anchorItemId) }) }
            }
        }
        if (state.mattersCard) item(key = "matters") {
            SuggestionCard(
                title = stringResource(R.string.home_matters_title), body = stringResource(R.string.home_matters_body),
                actionLabel = stringResource(R.string.home_matters_open), onAction = actions::openMatters,
                dismissLabel = stringResource(R.string.action_not_now), onDismiss = actions::dismissMatters,
                dismissDescription = stringResource(R.string.home_matters_dismiss), icon = Icons.Outlined.FavoriteBorder, modifier = pad,
            )
        }
        // what is open with people (D180): one row into the open loops screen
        loops?.let { e -> item(key = "loops") { LoopsEntryRow(e, modifier = pad) } }
        if (parts.datesToday.isNotEmpty() || parts.promisesToday.isNotEmpty()) {
            item(key = "today-h") { SectionLabel(stringResource(R.string.day_today), pad) }
            item(key = "today") {
                GroupCard(pad) {
                    for (d in parts.datesToday) DateTaskRow(d, state.ranked[RankKey.date(d)], d.item.id == selectedItemId, actions)
                    for (p in parts.promisesToday) PromiseTaskRow(p, state.ranked[RankKey.promise(p)], p.item?.id == selectedItemId, actions)
                }
            }
        }
        if (parts.tasks.isNotEmpty() || parts.promisesLater.isNotEmpty()) {
            item(key = "needs-h") { SectionLabel(stringResource(R.string.home_needs_you), pad) }
            item(key = "needs") {
                GroupCard(pad) {
                    for (c in parts.tasks) CardTaskRow(c, state.ranked[RankKey.card(c)], selectedItemId, actions, aiAction)
                    for (p in parts.promisesLater) PromiseTaskRow(p, state.ranked[RankKey.promise(p)], p.item?.id == selectedItemId, actions)
                }
            }
        }
        if (parts.comingRows > 0) {
            item(key = "coming-h") { SectionLabel(stringResource(R.string.home_coming_up), pad) }
            item(key = "coming") {
                if (parts.comingRows == 1) {
                    Box(pad) {
                        parts.travel.firstOrNull()?.let { TravelCard(it, state.ranked[RankKey.card(it)], it.sourceRef == selectedItemId, actions, aiAction) }
                        parts.datesLater.firstOrNull()?.let { DateCard(it, state.ranked[RankKey.date(it)], it.item.id == selectedItemId, actions) }
                    }
                } else {
                    // a row the person swipes through, the cards all as tall as the tallest, so their buttons line up
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val width = maxWidth * 0.86f
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min).padding(horizontal = pageMargin),
                            horizontalArrangement = Arrangement.spacedBy(BlockDefaults.Gap),
                        ) {
                            for (c in parts.travel) key("travel-" + c.id) {
                                TravelCard(c, state.ranked[RankKey.card(c)], c.sourceRef == selectedItemId, actions, aiAction, Modifier.width(width), fillHeight = true)
                            }
                            for (d in parts.datesLater) key("date-" + d.item.id) {
                                DateCard(d, state.ranked[RankKey.date(d)], d.item.id == selectedItemId, actions, Modifier.width(width), fillHeight = true)
                            }
                        }
                    }
                }
            }
        }
        if (state.later.isNotEmpty()) {
            item(key = "later-h") {
                Row(
                    pad.fillMaxWidth().heightIn(min = Spacing.minTouch),
                    horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.TextButton(onClick = { laterOpen = !laterOpen }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                        Icon(if (laterOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                        Text(pluralStringResource(R.plurals.home_later, state.later.size, state.later.size), Modifier.padding(start = Spacing.s))
                    }
                }
            }
            if (laterOpen) item(key = "later") {
                GroupCard(pad) { for (c in state.later) CardTaskRow(c, state.ranked[RankKey.card(c)], selectedItemId, actions, aiAction) }
            }
        }
    }
}

/** "You have 1 reply owed, 1 thing to do and 2 things coming up." The counts in bold; a calm line when there is nothing. */
@Composable
private fun Headline(state: HomeState, parts: ForYouParts, modifier: Modifier) {
    val fragments = listOfNotNull(
        parts.replies.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_count_replies, it, it) },
        parts.todo.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_count_todo, it, it) },
        parts.coming.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_count_coming, it, it) },
    )
    val sentence = when (fragments.size) {
        0 -> stringResource(if (state.empty) R.string.home_headline_empty else R.string.home_for_you_empty)
        1 -> stringResource(R.string.home_headline_1, fragments[0])
        2 -> stringResource(R.string.home_headline_2, fragments[0], fragments[1])
        else -> stringResource(R.string.home_headline_3, fragments[0], fragments[1], fragments[2])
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
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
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
                    text = { Text(e.label) }, onClick = { open = false; e.onClick() },
                    leadingIcon = e.icon?.let { i -> { Icon(i, contentDescription = null) } }, modifier = Modifier.heightIn(min = Spacing.minTouch),
                )
            }
        }
    }
}

/** "Not important" and "More like this" (D173), for a thing the ranking showed. */
@Composable
private fun feedbackEntries(ranked: Ranked?, actions: HomeActions): List<MenuEntry> = if (ranked == null) emptyList() else listOf(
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
    TaskRow(
        title = card.title,
        // the card's own line (the question asked, when it is due); why the ranking put it here is in its "more" menu
        line = card.subtitle.ifBlank { null },
        onCheck = done?.let { d -> { actions.cardAction(card, d) } },
        checkDescription = doneLabel?.let { stringResource(R.string.task_check, it, card.title) },
        onClick = open?.let { o -> { actions.cardAction(card, o) } },
        onClickLabel = open?.let { actionLabel(it) },
        selected = card.sourceRef == selectedItemId,
        trailing = { MoreMenu(card.title, entries, why = why, reason = card.reason) },
    )
}

/** A promise of the person's as a task row: the circle is "Done"; a tap on the words opens where it was said. */
@Composable
private fun PromiseTaskRow(p: PromiseEntry, ranked: Ranked?, selected: Boolean, actions: HomeActions) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    val title = if (p.toName != null) stringResource(R.string.home_promise_to, p.commitment.what, p.toName) else stringResource(R.string.home_promise, p.commitment.what)
    val said = p.item?.createdAt
    TaskRow(
        title = title,
        line = said?.let { stringResource(R.string.home_promise_reason, Format.dayHeading(resources, Format.day(it))) },
        onCheck = { actions.promiseDone(p) },
        checkDescription = stringResource(R.string.task_check, stringResource(R.string.action_done), title),
        onClick = p.item?.let { item -> { actions.openItem(item.id) } },
        onClickLabel = stringResource(R.string.card_action_open),
        selected = selected,
        trailing = if (ranked != null) ({ MoreMenu(p.commitment.what, feedbackEntries(ranked, actions), why = why) }) else null,
    )
}

/** A date found today, as a row of the "Today" card: its time, and a tap opens what it was found in. */
@Composable
private fun DateTaskRow(d: DateEntry, ranked: Ranked?, selected: Boolean, actions: HomeActions) {
    val resources = LocalResources.current
    val title = d.item.displayTitle().ifEmpty { stringResource(R.string.item_title) }
    TaskRow(
        title = title,
        line = Format.time(d.at),
        onClick = { actions.openItem(d.item.id) },
        onClickLabel = stringResource(R.string.card_action_open),
        selected = selected,
        leading = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.size(22.dp)) },
        trailing = if (ranked != null) ({ MoreMenu(title, feedbackEntries(ranked, actions), why = Why.line(resources, ranked.score)) }) else null,
    )
}

/**
 * A trip as a wide card: its facts as pills, "Add to calendar" beside "Dismiss", the rest (and why it is shown) in its "more" menu.
 * [selected]: what it is about is open beside the list (an accent ring).
 */
@Composable
private fun TravelCard(
    card: Card, ranked: Ranked?, selected: Boolean, actions: HomeActions, aiAction: ((Card) -> Unit)?, modifier: Modifier = Modifier, fillHeight: Boolean = false,
) {
    val why = Why.line(LocalResources.current, ranked?.score)
    val open = card.actions.firstOrNull { it.id == "open" }
    val buttons = card.actions.filter { it != open }.sortedBy { if (it.id == "dismiss" || it.id == "snooze") 0 else 1 }.take(2)
    val more = card.actions.filter { it != open && it !in buttons }.map { a -> val l = actionLabel(a); MenuEntry(l) { actions.cardAction(card, a) } } +
        listOfNotNull(aiEntry(card, aiAction)) + feedbackEntries(ranked, actions)
    val facts = card.subtitle.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
    EventCard(
        title = card.title,
        modifier = modifier,
        selected = selected,
        pills = { facts.forEachIndexed { i, f -> PillChip(f, icon = if (i == 0) card.kind.icon() else null) } },
        onClick = open?.let { o -> { actions.cardAction(card, o) } },
        onClickLabel = open?.let { actionLabel(it) },
        menu = { MoreMenu(card.title, more, why = why, reason = card.reason) },
        buttons = buttons.map { a -> CardButtonSpec(actionLabel(a), { actions.cardAction(card, a) }, primary = a.id != "dismiss" && a.id != "snooze") },
        fillHeight = fillHeight,
    )
}

/** A date found in something kept, coming up: a wide card with when and where it came from, and its picture when it has one. */
@Composable
private fun DateCard(d: DateEntry, ranked: Ranked?, selected: Boolean, actions: HomeActions, modifier: Modifier = Modifier, fillHeight: Boolean = false) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    val title = d.item.displayTitle().ifEmpty { stringResource(R.string.item_title) }
    val picture = d.item.previewId()
    EventCard(
        title = title,
        modifier = modifier,
        selected = selected,
        pills = {
            PillChip(Format.when_(resources, d.at), icon = Icons.Outlined.Schedule)
            PillChip(stringResource(d.item.source.labelRes()), icon = d.item.source.icon())
        },
        picture = picture?.let { id -> { AttachmentPicture(id, maxPx = 320, contentDescription = null, modifier = Modifier.fillMaxSize()) } },
        note = stringResource(R.string.home_date_reason, Format.dayHeading(resources, Format.day(d.savedAt))),
        onClick = { actions.openItem(d.item.id) },
        onClickLabel = stringResource(R.string.card_action_open),
        menu = if (ranked != null) ({ MoreMenu(title, feedbackEntries(ranked, actions), why = why) }) else null,
        fillHeight = fillHeight,
    )
}

// ---- Everything ------------------------------------------------------------------------------------------------------------

@Composable
private fun Everything(state: HomeState, filter: FeedFilter, selectedItemId: String?, actions: HomeActions) {
    val resources = LocalResources.current
    val active = if (filter in state.filters) filter else FeedFilter.ALL
    val loops = LocalLoopsEntry.current
    val full = StaggeredGridItemSpan.FullLine
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pageMargin, end = pageMargin, top = Spacing.xs, bottom = barClearance()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp,
    ) {
        item(key = "header", span = full) { HomeHeader(actions, inset = 0.dp) }
        if (state.filters.size > 1) {
            item(key = "chips", span = full) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    items(state.filters) { f -> PillChip(stringResource(f.labelRes()), selected = active == f, onPage = true, onClick = { actions.filter(f) }) }
                }
            }
        }
        if (active == FeedFilter.PEOPLE) {
            loops?.let { e -> item(key = "loops", span = full) { LoopsEntryRow(e, showWhenEmpty = true) } }
            if (state.people.isNotEmpty()) item(key = "people", span = full) {
                GroupCard { for (p in state.people) PersonRow(p) { actions.openPerson(p.id) } }
            }
            return@LazyVerticalStaggeredGrid
        }
        if (state.loaded && state.feed.isEmpty()) item(key = "empty", span = full) { OneLine(stringResource(R.string.home_empty)) }
        // one heading per day, even when the list is not strictly in time order (an import, a page that overlaps): a day twice would be
        // the same key twice, which the grid does not allow
        for ((day, ofDay) in state.feed.groupBy { Format.day(it.createdAt) }) {
            item(key = "day-$day", span = full) {
                val heading = Format.dayHeading(resources, day)
                SectionLabel(heading, onOpen = { actions.openDay(day) }, openLabel = stringResource(R.string.daypage_open_day, heading))
            }
            for (item in ofDay) item(key = item.id) { CaptureTile(item, onClick = { actions.openItem(item.id) }, selected = item.id == selectedItemId) }
        }
        if (!state.feedEnd) item(key = "more", span = full) {
            MiuixButton(onClick = actions::loadMore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch), cornerRadius = 24.dp) {
                MiuixText(stringResource(R.string.home_show_more), fontSize = 15.sp)
            }
        }
    }
}

private fun FeedFilter.labelRes(): Int = when (this) {
    FeedFilter.ALL -> R.string.filter_all
    FeedFilter.SCREENSHOTS -> R.string.filter_screenshots
    FeedFilter.PICTURES -> R.string.filter_pictures
    FeedFilter.VOICE -> R.string.filter_voice
    FeedFilter.NOTES -> R.string.filter_notes
    FeedFilter.NOTIFICATIONS -> R.string.filter_notifications
    FeedFilter.PEOPLE -> R.string.filter_people
}

@Composable
private fun PersonRow(p: Entity, onClick: () -> Unit) {
    TaskRow(
        title = p.name, onClick = onClick,
        leading = {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(MiuixTheme.colorScheme.tertiaryContainer),
                contentAlignment = Alignment.Center,
            ) { MiuixText(initialOf(p.name), fontSize = 16.sp, color = MiuixTheme.colorScheme.onTertiaryContainer) }
        },
    )
}

// ---- search ------------------------------------------------------------------------------------------------------------------

@Composable
private fun SearchResults(query: String, found: SearchState, selectedItemId: String?, actions: HomeActions, ai: HomeAi) {
    val settled = found.key?.query == query.trim()
    // opened with nothing typed yet: one calm line of what search finds
    if (query.isBlank()) return OneLine(stringResource(R.string.home_search_start))
    Column(Modifier.fillMaxSize()) {
        if (!settled || found.phase == SearchPhase.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Spacing.m))
        // Ask (D115): only when the person turned AI from Atom on, and only on this tap
        if (ai.on && ai.ask !is AiRun.Working) {
            // D174: a typed question is personal and stays on the phone unless the person marks this one question as work; off each time
            var work by remember(query) { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (ai.workQuestion) {
                    FilterChip(
                        selected = work, onClick = { work = !work },
                        label = { Text(stringResource(R.string.ai_ask_work)) },
                        modifier = Modifier.heightIn(min = Spacing.minTouch),
                    )
                }
                FilledTonalButton(onClick = { actions.ask(query, work); work = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.ai_ask), Modifier.padding(start = Spacing.s))
                }
            }
        }
        when {
            found.phase == SearchPhase.FAILED && settled -> LoadError(actions::retry)
            found.phase == SearchPhase.DONE && settled && found.hits.isEmpty() && ai.ask == null -> OneLine(stringResource(R.string.search_nothing, query.trim()))
            else -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = Spacing.s, bottom = barClearance()),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                ai.ask?.let { run -> item(key = "ask") { AskPanel(run, actions) } }
                items(found.hits, key = { it.item.id }) { hit: SearchHit ->
                    FeedRow(hit.item, onClick = { actions.openItem(hit.item.id) }, selected = hit.item.id == selectedItemId, supporting = hit.snippet.replace("[", "").replace("]", "").ifBlank { null })
                }
                if (found.canLoadMore) item(key = "more") {
                    androidx.compose.material3.OutlinedButton(onClick = actions::searchMore, enabled = !found.loadingMore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
                        Text(stringResource(R.string.search_more))
                    }
                }
            }
        }
    }
}
