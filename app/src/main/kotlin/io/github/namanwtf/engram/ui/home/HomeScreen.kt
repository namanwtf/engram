package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.store.HomePerson
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.ItemRow
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.ui.common.initialOf
import io.github.namanwtf.engram.ui.state.HomeData
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant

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

/** The Home screen without its models: the greeting, the "ask" line, and the cards. Safe to draw with made-up [HomeData] in a test. */
@Composable
fun HomeContent(data: HomeData, askAtom: Boolean, selectedNoteId: String?, actions: HomeActions) {
    val margin = BlockDefaults.PageMargin
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = topInset + Spacing.s, bottom = BlockDefaults.BarClearance),
        verticalArrangement = Arrangement.spacedBy(BlockDefaults.Gap),
    ) {
        item("head") { Header(data, actions::settings) }
        item("lock") { LockChip() }
        item("ask") { AskPill(askAtom, actions::find) }

        if (data.failed) {
            item("err") { EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.error_load_title), stringResource(R.string.error_load_body)) }
            return@LazyColumn
        }
        if (data.empty) {
            item("empty") { EmptyState(Icons.Outlined.Inventory2, stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body)) }
            return@LazyColumn
        }

        if (data.people.isNotEmpty()) item("people") { PeopleCard(data, actions) }
        if (data.todos.isNotEmpty()) item("todos") { TodosCard(data, actions) }
        if (data.recent.isNotEmpty()) item("recent") { RecentCard(data, selectedNoteId, actions) }
        data.onThisDay?.let { d -> item("otd") { OnThisDayCard(d.title, d.yearsAgo, d.sameDayCount) { actions.openNote(d.itemId) } } }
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
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(greeting, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(top = 2.dp))
        }
        PageIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_title), onSettings)
    }
}

@Composable
private fun LockChip() {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.padding(horizontal = 4.dp).clip(CircleShape).background(colors.secondaryContainer).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        androidx.compose.material3.Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.primary, modifier = Modifier.size(14.dp))
        Text(stringResource(R.string.home_lock), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.primary)
    }
}

@Composable
private fun AskPill(askAtom: Boolean, onFind: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surface)
            .clickable(onClickLabel = stringResource(R.string.home_ask), onClick = onFind)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        androidx.compose.material3.Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.home_ask), fontSize = 15.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.weight(1f))
        if (askAtom) Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(colors.secondaryContainer).padding(horizontal = 8.dp, vertical = 3.dp),
        ) { Text(stringResource(R.string.ai_atom), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.primary) }
    }
}

@Composable
private fun CardHeader(text: String, onOpen: (() -> Unit)? = null, openLabel: String? = null) =
    SectionLabel(text, modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp), onOpen = onOpen, openLabel = openLabel)

private val AvatarColors = listOf(
    Color(0xFFE0556B), Color(0xFF4F8BD5), Color(0xFF6AA84F), Color(0xFFB06AD5), Color(0xFFC9872B), Color(0xFF2A9D8F),
)

@Composable
private fun PeopleCard(data: HomeData, actions: HomeActions) {
    val colors = MiuixTheme.colorScheme
    GroupCard {
        CardHeader(stringResource(R.string.home_card_people), onOpen = actions::openPeople, openLabel = stringResource(R.string.home_people_open))
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            data.people.take(5).forEachIndexed { i, p ->
                Box(
                    Modifier.offset(x = (i * -8).dp).size(40.dp).clip(CircleShape)
                        .background(AvatarColors[(p.name.hashCode() and 0x7fffffff) % AvatarColors.size])
                        .clickable(onClickLabel = p.name) { actions.openPerson(p.name) },
                    contentAlignment = Alignment.Center,
                ) { Text(initialOf(p.name), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        val nudge = peopleNudge(data.quiet)
        if (nudge != null) Text(
            nudge, fontSize = 13.sp, color = colors.onSurface,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
        )
    }
}

@Composable
private fun peopleNudge(quiet: List<HomePerson>): String? {
    if (quiet.isEmpty()) return null
    val names = quiet.joinToString(", ") { it.name }
    return pluralStringResource(R.plurals.home_people_nudge, quiet.size, quiet.size, names)
}

@Composable
private fun TodosCard(data: HomeData, actions: HomeActions) {
    GroupCard {
        val colors = MiuixTheme.colorScheme
        val count = if (data.openTodos > 0) pluralStringResource(R.plurals.home_todos_open, data.openTodos, data.openTodos) else stringResource(R.string.home_todos_clear)
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_card_todos).uppercase(), modifier = Modifier.weight(1f), fontSize = 12.sp,
                fontWeight = FontWeight.Medium, color = colors.onSurfaceVariantSummary,
            )
            Text(count, fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
        }
        data.todos.forEach { t ->
            val chip = todoChip(t.from)
            TaskRow(
                title = t.text,
                line = chip,
                checked = t.done,
                onClick = { actions.openNote(t.noteId.removePrefix("s_")) },
                onClickLabel = stringResource(R.string.home_todo_open),
                leading = { StatusDot(t.done) },
            )
        }
    }
}

@Composable
private fun todoChip(from: String): String? = when (from) {
    "person", "engram" -> null
    "atom" -> stringResource(R.string.home_todo_from, stringResource(R.string.ai_atom))
    else -> stringResource(R.string.home_todo_from, from)
}

@Composable
private fun StatusDot(done: Boolean) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier.size(20.dp).clip(RoundedCornerShape(7.dp))
            .background(if (done) colors.primary else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        if (done) androidx.compose.material3.Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(12.dp))
        else Box(Modifier.size(20.dp).clip(RoundedCornerShape(7.dp)).background(colors.surfaceContainerHighest))
    }
}

@Composable
private fun RecentCard(data: HomeData, selectedNoteId: String?, actions: HomeActions) {
    GroupCard {
        CardHeader(stringResource(R.string.home_card_recent), onOpen = actions::find, openLabel = stringResource(R.string.home_recent_open))
        data.recent.forEach { item ->
            ItemRow(item = item, onClick = { actions.openNote(item.id) }, selected = item.id == selectedNoteId, trailing = Format.ago(item.createdAt, data.now))
        }
    }
}

@Composable
private fun OnThisDayCard(title: String, yearsAgo: Int, sameDayCount: Int, onOpen: () -> Unit) {
    val brush = Brush.linearGradient(listOf(Color(0xFF4F5BD5), Color(0xFF7B63E6)))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(BlockDefaults.CardRadius)).background(brush)
            .clickable(onClickLabel = stringResource(R.string.home_on_this_day_open), onClick = onOpen)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.home_card_on_this_day).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.85f), modifier = Modifier.semantics { heading(); contentDescription = title },
        )
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
        val years = pluralStringResource(R.plurals.home_years_ago, yearsAgo, yearsAgo)
        val notes = pluralStringResource(R.plurals.home_on_this_day_notes, sameDayCount, sameDayCount)
        Text("$years · $notes", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
    }
}
