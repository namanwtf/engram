package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.store.HomePerson
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ItemRow
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.ui.common.initialOf
import io.github.namanwtf.engram.ui.state.HomeData
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.LocalTime

/** What a tap on the Home screen does. Kept as an interface so [HomeContent] can be drawn on its own for the screenshot tests. */
interface HomeActions {
    fun settings() {}
    fun find() {}
    fun openPeople() {}
    fun openNote(itemId: String) {}
    fun openPerson(name: String) {}
}

/** The Home screen (D445, the start screen): reads its cards once on open, draws them, and never works in the background. */
@Composable
fun HomeScreen(models: SessionModels, selectedNoteId: String?, onSettings: () -> Unit, onFind: () -> Unit, onOpenPeople: () -> Unit, onOpenNote: (String) -> Unit, onOpenPerson: (String) -> Unit) {
    val data by models.home.state.collectAsStateWithLifecycle()
    val ai by models.ai.settings.collectAsStateWithLifecycle()
    val actions = object : HomeActions {
        override fun settings() = onSettings()
        override fun find() = onFind()
        override fun openPeople() = onOpenPeople()
        override fun openNote(itemId: String) = onOpenNote(itemId)
        override fun openPerson(name: String) = onOpenPerson(name)
    }
    HomeContent(data, askAtom = ai.on, selectedNoteId = selectedNoteId, actions = actions)
}

/**
 * The Home screen without its models: the greeting, the "ask" field and the cards, in the app's HyperOS vocabulary (D445) — a grey
 * section title ([GroupTitle]) over a white card of rows ([SettingsGroup]), the same shapes the Settings and Notes screens use. Safe to
 * draw with made-up [HomeData] in a test.
 */
@Composable
fun HomeContent(data: HomeData, askAtom: Boolean, selectedNoteId: String?, actions: HomeActions) {
    val margin = BlockDefaults.PageMargin
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = topInset + Spacing.s, bottom = BlockDefaults.BarClearance),
    ) {
        item("head") { Header(data, actions::settings) }
        item("ask") { AskField(askAtom, actions::find) }

        if (data.failed) {
            item("err") { EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.error_load_title), stringResource(R.string.error_load_body)) }
            return@LazyColumn
        }
        if (data.empty) {
            item("empty") { EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body)) }
            return@LazyColumn
        }

        if (data.events.isNotEmpty()) item("today") { TodayGroup(data, actions) }
        if (data.people.isNotEmpty()) item("people") { PeopleGroup(data, actions, first = data.events.isEmpty()) }
        if (data.todos.isNotEmpty()) item("todos") { TodosGroup(data, actions) }
        if (data.recent.isNotEmpty()) item("recent") { RecentGroup(data, selectedNoteId, actions) }
        data.onThisDay?.let { d -> item("otd") { OnThisDayGroup(d.title, d.yearsAgo, d.sameDayCount) { actions.openNote(d.itemId) } } }

        // the quiet reassurance that drew the owner here: on this phone, nothing leaves it. A plain footnote, no badge.
        item("lock") { Footnote(stringResource(R.string.home_lock), center = true, modifier = Modifier.padding(top = Spacing.l)) }
    }
}

@Composable
private fun Header(data: HomeData, onSettings: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val hour = if (data.now == 0L) 9 else Instant.ofEpochMilli(data.now).atZone(Format.clock.zone).hour
    val greeting = stringResource(
        when {
            hour < 12 -> R.string.home_greeting_morning
            hour < 17 -> R.string.home_greeting_afternoon
            else -> R.string.home_greeting_evening
        },
    )
    val date = if (data.now == 0L) "" else Format.date(data.now)
    val sub = if (data.newToday > 0) "$date · " + pluralStringResource(R.plurals.home_new_today, data.newToday, data.newToday) else date
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(greeting, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(top = 3.dp))
        }
        PageIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_title), onSettings)
    }
}

/** The search entry: a HyperOS search field that opens the Notes screen's search; a quiet "Atom" tag when Atom's AI is on. */
@Composable
private fun AskField(askAtom: Boolean, onFind: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(50)).background(colors.surfaceContainer)
            .clickable(onClickLabel = stringResource(R.string.home_ask), onClick = onFind)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.home_ask), fontSize = 15.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.weight(1f))
        if (askAtom) Text(stringResource(R.string.ai_atom), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.primary)
    }
}

/**
 * "Today" (D454): the day's calendar events, earliest first, each opening its note; the start time (or "All day") on the right. Read
 * once on open from events Engram already synced — no new permission, no network, no background. Hidden when there is none.
 */
@Composable
private fun TodayGroup(data: HomeData, actions: HomeActions) {
    SettingsGroup(title = stringResource(R.string.home_card_today), first = true) {
        data.events.forEach { e ->
            val due = e.dueAt
            // an all-day event is stored starting at local midnight (CalendarMapping): show "All day", not "12:00 AM"
            val at = when {
                due == null -> null
                Instant.ofEpochMilli(due).atZone(Format.clock.zone).toLocalTime() == LocalTime.MIDNIGHT -> stringResource(R.string.home_today_all_day)
                else -> Format.time(due)
            }
            ItemRow(item = e, onClick = { actions.openNote(e.id) }, trailing = at)
        }
    }
}

@Composable
private fun PeopleGroup(data: HomeData, actions: HomeActions, first: Boolean = true) {
    SettingsGroup(title = stringResource(R.string.home_card_people), footer = peopleNudge(data.quiet), first = first) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            data.people.take(5).forEach { p -> Avatar(p.name) { actions.openPerson(p.name) } }
        }
        ArrowRow(title = stringResource(R.string.home_people_open), onClick = actions::openPeople)
    }
}

@Composable
private fun Avatar(name: String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    // a 48 dp touch target (Spacing.minTouch) around a 42 dp circle; the whole node is one TalkBack button that says the person's name
    Box(
        Modifier.size(Spacing.minTouch).clip(CircleShape)
            .clickable(onClickLabel = stringResource(R.string.home_person_open), onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
            Text(initialOf(name), color = colors.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun peopleNudge(quiet: List<HomePerson>): String? {
    if (quiet.isEmpty()) return null
    val names = quiet.joinToString(", ") { it.name }
    return pluralStringResource(R.plurals.home_people_nudge, quiet.size, quiet.size, names)
}

@Composable
private fun TodosGroup(data: HomeData, actions: HomeActions) {
    val count = if (data.openTodos > 0) pluralStringResource(R.plurals.home_todos_open, data.openTodos, data.openTodos) else stringResource(R.string.home_todos_clear)
    SettingsGroup(title = stringResource(R.string.home_card_todos), footer = count) {
        data.todos.forEach { t ->
            val line = when (t.id) {
                in data.overdueTodoIds -> stringResource(R.string.home_todo_overdue)
                in data.dueTodayTodoIds -> stringResource(R.string.home_todo_due_today)
                else -> todoChip(t.from)
            }
            TaskRow(
                title = t.text,
                line = line,
                checked = t.done,
                onClick = { actions.openNote(t.noteId.removePrefix("s_")) },
                onClickLabel = stringResource(R.string.home_todo_open),
                leading = { TaskDot(t.done) },
            )
        }
    }
}

/**
 * The to-do circle on Home: a status mark only (open = ring, done = filled tick), never a tick path — the row opens the note (D445). It
 * says "Done" or "To do" to TalkBack, since the strike-through and colour are visual only.
 */
@Composable
private fun TaskDot(done: Boolean) {
    val colors = MiuixTheme.colorScheme
    val state = stringResource(if (done) R.string.home_todo_state_done else R.string.home_todo_state_open)
    val mark = Modifier.semantics { contentDescription = state }
    if (done) Box(mark.size(22.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(16.dp))
    } else Box(mark.size(22.dp).border(1.5.dp, colors.onSurfaceVariantSummary, CircleShape))
}

@Composable
private fun todoChip(from: String): String? = when (from) {
    "person", "engram" -> null
    "atom" -> stringResource(R.string.home_todo_from, stringResource(R.string.ai_atom))
    else -> stringResource(R.string.home_todo_from, from)
}

@Composable
private fun RecentGroup(data: HomeData, selectedNoteId: String?, actions: HomeActions) {
    SettingsGroup(title = stringResource(R.string.home_card_recent)) {
        data.recent.forEach { item ->
            ItemRow(item = item, onClick = { actions.openNote(item.id) }, selected = item.id == selectedNoteId, trailing = Format.ago(item.createdAt, data.now))
        }
        ArrowRow(title = stringResource(R.string.home_recent_open), onClick = actions::find)
    }
}

@Composable
private fun OnThisDayGroup(title: String, yearsAgo: Int, sameDayCount: Int, onOpen: () -> Unit) {
    val years = pluralStringResource(R.plurals.home_years_ago, yearsAgo, yearsAgo)
    val notes = pluralStringResource(R.plurals.home_on_this_day_notes, sameDayCount, sameDayCount)
    SettingsGroup(title = stringResource(R.string.home_card_on_this_day)) {
        ArrowRow(title = title, summary = "$years · $notes", onClick = onOpen)
    }
}
