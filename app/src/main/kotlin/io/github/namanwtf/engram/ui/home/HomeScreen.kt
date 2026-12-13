package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.ui.state.RankKey
import io.github.namanwtf.engram.ui.state.Ranked
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.SetupGuide
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.initialOf
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.PromiseEntry
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchState
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.people.LocalLoopsEntry
import io.github.namanwtf.engram.ui.people.LoopsEntryRow
import io.github.namanwtf.engram.ui.theme.Spacing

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

/** Home (D102): search on top, then "For you" (what needs a look) and "Everything" (every capture, newest first). */
@Composable
fun HomeScreen(
    models: SessionModels, selectedItemId: String?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit, onSettings: () -> Unit, onOpenBackup: () -> Unit,
    onOpenSetup: () -> Unit = {},
    onOpenMatters: () -> Unit = {},
    onOpenDay: (java.time.LocalDate) -> Unit = {},
    onOpenPage: (SettingsPage) -> Unit = {},
    onOpenBrief: () -> Unit = {},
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

@OptIn(ExperimentalMaterial3Api::class)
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
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            actions = {
                // the Day page of today (D153); the label is said and shown, so it is found without knowing the icon
                TextButton(onClick = { actions.openDay(java.time.LocalDate.now(Format.clock)) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(Icons.Outlined.Today, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.home_days), Modifier.padding(start = Spacing.xs))
                }
                // the brief of now (D164): the morning one until 16:00, then the night one
                IconButton(onClick = actions::openBrief) { Icon(Icons.Outlined.WbSunny, contentDescription = stringResource(R.string.brief_home_open)) }
                IconButton(onClick = actions::lock) { Icon(Icons.Outlined.Lock, contentDescription = stringResource(R.string.home_lock_now)) }
                IconButton(onClick = actions::settings) { Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title)) }
            },
        )
        SearchField(query, actions::query)
        val searching = query.isNotBlank()
        if (!searching) {
            PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent) {
                Tab(tab == HomeTab.FOR_YOU, onClick = { actions.tab(HomeTab.FOR_YOU) }, text = { Text(stringResource(R.string.home_tab_for_you)) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
                Tab(tab == HomeTab.EVERYTHING, onClick = { actions.tab(HomeTab.EVERYTHING) }, text = { Text(stringResource(R.string.home_tab_everything)) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
            }
        }
        when {
            searching -> SearchResults(query, found, selectedItemId, actions, ai)
            state.failed -> LoadError(actions::retry)
            tab == HomeTab.FOR_YOU -> ForYou(state, backupCard, selectedItemId, actions, ai.on, setup)
            else -> Everything(state, filter, selectedItemId, actions)
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(stringResource(R.string.search_hint)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_clear)) }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs).heightIn(min = 56.dp),
    )
}

private val listPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = Spacing.s, bottom = 112.dp)

@Composable
private fun OneLine(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xl),
    )
}

@Composable
private fun Heading(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = Spacing.m, bottom = Spacing.xs).semantics { heading() },
    )
}

/** A day's heading in Everything: a tap opens that day (D153). */
@Composable
private fun DayHeading(text: String, onOpen: () -> Unit) {
    val open = stringResource(R.string.daypage_open_day, text)
    Row(
        Modifier.padding(top = Spacing.s).heightIn(min = Spacing.minTouch)
            .clickable(role = Role.Button, onClickLabel = open, onClick = onOpen)
            .semantics(mergeDescendants = true) { heading() }
            .padding(end = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    }
}

// ---- For you ---------------------------------------------------------------------------------------------------------------

@Composable
private fun ForYou(state: HomeState, backupCard: Boolean, selectedItemId: String?, actions: HomeActions, aiOn: Boolean, setup: HomeSetup = HomeSetup()) {
    val aiAction: ((Card) -> Unit)? = if (aiOn) actions::aiCard else null
    var laterOpen by rememberSaveable { mutableStateOf(false) }
    // the calls-and-places model is there in the app, not in previews and screenshot tests
    val local = LocalCallsPlaces.current
    val naming = local?.let { m -> m.state.collectAsStateWithLifecycle().value.naming }
    val loops = LocalLoopsEntry.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        // one quiet line when a source looks stopped (D122): shown here, never pushed, with the one tap that may fix it
        setup.problem?.let { p -> item(key = "health") { ProblemRow(p, setup.labels, onFix = { actions.fixHealth(p) }, onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.healthNormal(q) } },
            onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.healthLeave(f) } }) } }
        setup.progress?.let { (done, total) -> item(key = "setup") { SetupCard(done, total, actions::openSetup, actions::dismissSetup) } }
        if (backupCard) item(key = "backup") { BackupCard(actions::openBackup, actions::dismissBackupCard) }
        if (naming != null && local != null) {
            item(key = "name-place") {
                NamePlaceCard(naming, onName = { name, label -> local.namePlace(naming.anchorItemId, name, label) }, onIgnore = { local.ignorePlace(naming.anchorItemId) })
            }
        }
        if (state.mattersCard) item(key = "matters") { MattersCard(actions::openMatters, actions::dismissMatters) }
        // what is open with people (D180): one row into the open loops screen
        loops?.let { e -> item(key = "loops") { LoopsEntryRow(e) } }
        if (state.loaded && state.forYouEmpty) {
            item(key = "empty") { OneLine(stringResource(if (state.empty) R.string.home_empty else R.string.home_for_you_empty)) }
        }
        if (state.cards.isNotEmpty()) {
            item(key = "cards-h") { Heading(stringResource(R.string.home_needs_you)) }
            items(state.cards, key = { "card-" + it.id }) { card -> RankedCard(card, state.ranked[RankKey.card(card)], actions, aiAction) }
        }
        if (state.dates.isNotEmpty()) {
            item(key = "dates-h") { Heading(stringResource(R.string.home_coming_up)) }
            items(state.dates, key = { "date-" + it.item.id }) { d ->
                val ranked = state.ranked[RankKey.date(d)]
                DateRow(d, d.item.id == selectedItemId, ranked, onFeedback = { s -> ranked?.let { actions.feedback(it, s) } }) { actions.openItem(d.item.id) }
            }
        }
        if (state.promises.isNotEmpty()) {
            item(key = "promises-h") { Heading(stringResource(R.string.home_promises)) }
            items(state.promises, key = { "promise-" + it.commitment.id }) { p -> PromiseRow(p, state.ranked[RankKey.promise(p)], actions) }
        }
        if (state.later.isNotEmpty()) {
            item(key = "later-h") {
                TextButton(onClick = { laterOpen = !laterOpen }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(if (laterOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                    Text(pluralStringResource(R.plurals.home_later, state.later.size, state.later.size), Modifier.padding(start = Spacing.s))
                }
            }
            if (laterOpen) items(state.later, key = { "later-" + it.id }) { card -> RankedCard(card, state.ranked[RankKey.card(card)], actions, aiAction) }
        }
    }
}

/** "Set up Engram" (D120): quiet, until nothing is needed; "Not now" puts it away for a week. */
@Composable
private fun SetupCard(done: Int, total: Int, onOpen: () -> Unit, onDismiss: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = Spacing.m, top = Spacing.m, end = Spacing.xs), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.Checklist, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.home_setup_title), style = MaterialTheme.typography.titleMedium)
                Text(pluralStringResource(R.plurals.home_setup_body, total, done, total), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_setup_dismiss)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.home_setup_open)) }
        }
    }
}

/** "Save your backup words" (D100): quiet, once, gone when saved or dismissed. */
@Composable
private fun BackupCard(onOpen: () -> Unit, onDismiss: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = Spacing.m, top = Spacing.m, end = Spacing.xs), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.backup_card_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.backup_card_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.backup_card_dismiss)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.backup_card_open)) }
        }
    }
}

/** "What matters to you?" (D170): quiet, after a few days of use, until something is set; "Not now" puts it away for a month. */
@Composable
private fun MattersCard(onOpen: () -> Unit, onDismiss: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = Spacing.m, top = Spacing.m, end = Spacing.xs), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.home_matters_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_matters_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_matters_dismiss)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.home_matters_open)) }
        }
    }
}

/** A card with its why line from the ranking (D170) and "Not important" / "More like this" in reach (D173). */
@Composable
private fun RankedCard(card: Card, ranked: Ranked?, actions: HomeActions, aiAction: ((Card) -> Unit)?) {
    val why = Why.line(LocalResources.current, ranked?.score)
    CardView(
        card, actions::cardAction, aiAction = aiAction, why = why,
        menu = ranked?.let { r -> { FeedbackMenu(card.title, onFeedback = { s -> actions.feedback(r, s) }) } },
    )
}

/** The two taps of feedback, behind one 48dp button named for the thing. */
@Composable
fun FeedbackMenu(title: String, onFeedback: (Signal) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.feedback_menu, title)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.feedback_not_important)) }, onClick = { open = false; onFeedback(Signal.LESS) },
                leadingIcon = { Icon(Icons.Outlined.ThumbDown, contentDescription = null) }, modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.feedback_more)) }, onClick = { open = false; onFeedback(Signal.MORE) },
                leadingIcon = { Icon(Icons.Outlined.ThumbUp, contentDescription = null) }, modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
        }
    }
}

@Composable
private fun DateRow(d: DateEntry, selected: Boolean, ranked: Ranked? = null, onFeedback: (Signal) -> Unit = {}, onClick: () -> Unit) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}.heightIn(min = 72.dp).padding(start = Spacing.m, end = if (ranked != null) 0.dp else Spacing.m, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.widthIn(min = 64.dp)) {
                    Column(Modifier.padding(horizontal = Spacing.s, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(Format.dayHeading(resources, Format.day(d.at)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1)
                        Text(Format.time(d.at), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(d.item.displayTitle().ifEmpty { stringResource(R.string.item_title) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        why ?: stringResource(R.string.home_date_reason, Format.dayHeading(resources, Format.day(d.savedAt))),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (ranked != null) FeedbackMenu(d.item.displayTitle().ifEmpty { stringResource(R.string.item_title) }, onFeedback)
        }
    }
}

@Composable
private fun PromiseRow(p: PromiseEntry, ranked: Ranked?, actions: HomeActions) {
    val resources = LocalResources.current
    val why = Why.line(resources, ranked?.score)
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = Spacing.m, end = Spacing.s, top = 12.dp, bottom = Spacing.xs)) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, enabled = p.item != null) { p.item?.let { actions.openItem(it.id) } }.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (p.toName != null) stringResource(R.string.home_promise_to, p.commitment.what, p.toName) else stringResource(R.string.home_promise, p.commitment.what),
                        style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val said = p.item?.createdAt
                    if (why != null) {
                        Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (said != null) {
                        Text(
                            stringResource(R.string.home_promise_reason, Format.dayHeading(resources, Format.day(said))),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { actions.promiseDone(p) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_done)) }
                if (ranked != null) FeedbackMenu(p.commitment.what, onFeedback = { s -> actions.feedback(ranked, s) })
            }
        }
    }
}

// ---- Everything ------------------------------------------------------------------------------------------------------------

@Composable
private fun Everything(state: HomeState, filter: FeedFilter, selectedItemId: String?, actions: HomeActions) {
    val resources = LocalResources.current
    val active = if (filter in state.filters) filter else FeedFilter.ALL
    val loops = LocalLoopsEntry.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (state.filters.size > 1) {
            item(key = "chips") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    items(state.filters) { f ->
                        FilterChip(active == f, onClick = { actions.filter(f) }, label = { Text(stringResource(f.labelRes())) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
                    }
                }
            }
        }
        if (active == FeedFilter.PEOPLE) {
            loops?.let { e -> item(key = "loops") { LoopsEntryRow(e, showWhenEmpty = true) } }
            items(state.people, key = { "person-" + it.id }) { p -> PersonRow(p) { actions.openPerson(p.id) } }
            return@LazyColumn
        }
        if (state.loaded && state.feed.isEmpty()) item(key = "empty") { OneLine(stringResource(R.string.home_empty)) }
        // one heading per day, even when the list is not strictly in time order (an import, a page that overlaps): a day twice would be
        // the same key twice, which LazyColumn does not allow
        for ((day, ofDay) in state.feed.groupBy { Format.day(it.createdAt) }) {
            item(key = "day-$day") { DayHeading(Format.dayHeading(resources, day)) { actions.openDay(day) } }
            for (item in ofDay) item(key = item.id) { FeedRow(item, onClick = { actions.openItem(item.id) }, selected = item.id == selectedItemId) }
        }
        if (!state.feedEnd) item(key = "more") {
            OutlinedButton(onClick = actions::loadMore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.home_show_more)) }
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
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}.heightIn(min = 64.dp).padding(horizontal = Spacing.m, vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.size(40.dp)) {
                Text(initialOf(p.name), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onTertiaryContainer, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            }
            Text(p.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
    }
}

// ---- search ------------------------------------------------------------------------------------------------------------------

@Composable
private fun SearchResults(query: String, found: SearchState, selectedItemId: String?, actions: HomeActions, ai: HomeAi) {
    val settled = found.key?.query == query.trim()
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
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                ai.ask?.let { run -> item(key = "ask") { AskPanel(run, actions) } }
                items(found.hits, key = { it.item.id }) { hit: SearchHit ->
                    FeedRow(hit.item, onClick = { actions.openItem(hit.item.id) }, selected = hit.item.id == selectedItemId, supporting = hit.snippet.replace("[", "").replace("]", "").ifBlank { null })
                }
                if (found.canLoadMore) item(key = "more") {
                    OutlinedButton(onClick = actions::searchMore, enabled = !found.loadingMore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
                        Text(stringResource(R.string.search_more))
                    }
                }
            }
        }
    }
}
