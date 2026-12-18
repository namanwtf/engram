package io.github.namanwtf.engram.ui.day

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallMissed
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Handshake
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.day.Day
import io.github.namanwtf.engram.core.day.DayEntry
import io.github.namanwtf.engram.core.day.DayPhrases
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CaptureRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PageHeadline
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.SoftBadge
import io.github.namanwtf.engram.ui.common.callTitle
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.common.stayTitle
import io.github.namanwtf.engram.ui.common.timeRange
import io.github.namanwtf.engram.ui.item.EditItemDialog
import io.github.namanwtf.engram.ui.item.NameDialog
import io.github.namanwtf.engram.ui.state.DayActions
import io.github.namanwtf.engram.ui.state.DayLoad
import io.github.namanwtf.engram.ui.state.DayModel
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The Day page (D150 to D154): one date as a single timeline, read when shown. Arrows, a swipe and a date picker move between days; the
 * people of the day filter it; what is shown can be corrected here, through the same store calls as everywhere else.
 */
@Composable
fun DayScreen(
    date: LocalDate,
    person: String?,
    personId: String?,
    model: DayModel,
    selectedItemId: String?,
    onBack: (() -> Unit)?,
    onMove: (LocalDate) -> Unit,
    onPerson: (key: String?, entityId: String?) -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // the state is kept across a change of filter (produceState keeps its value), so the day as it was stays on screen meanwhile
    val load by produceState<DayLoad>(DayLoad.Loading, date, person, personId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.day(date, person, personId).collect { value = it } }
    }
    DayContent(date, load, model, selectedItemId, onPerson, onBack, onMove, onOpenItem, onOpenPerson)
}

/**
 * The Day page without its model (D214): the large title of the day, a bar to move between days, the sentence of the day, its people,
 * and the timeline in white cards under the hour each part began. The screenshot tests draw it with made-up days.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayContent(
    date: LocalDate,
    load: DayLoad,
    actions: DayActions,
    selectedItemId: String?,
    onPerson: (key: String?, entityId: String?) -> Unit,
    onBack: (() -> Unit)?,
    onMove: (LocalDate) -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
) {
    val resources = LocalResources.current
    val heading = Format.dayHeading(resources, date)
    val today = LocalDate.now(Format.clock)
    val ready = load as? DayLoad.Ready
    var noting by rememberSaveable(date) { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var deletingHour by rememberSaveable(date) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var forgetting by remember { mutableStateOf<String?>(null) }
    var forgettingStay by remember { mutableStateOf<DayEntry.Stay?>(null) }
    var namingStay by remember { mutableStateOf<DayEntry.Stay?>(null) }
    var namingCall by remember { mutableStateOf<DayEntry.Call?>(null) }
    val open by rememberUpdatedState(onOpenItem)
    val rowActions = remember {
        RowActions(
            open = { open(it) }, edit = { editing = it }, notMine = { forgetting = it }, notMineStay = { forgettingStay = it },
            nameStay = { namingStay = it }, nameCall = { namingCall = it },
        )
    }

    LargeTitlePage(
        title = heading,
        onBack = onBack,
        actions = {
            // a note is about something that happened: not for a day still to come
            if (!date.isAfter(today)) PageIconButton(Icons.Outlined.EditNote, stringResource(R.string.daypage_add_note), { noting = true })
            Box {
                PageIconButton(Icons.Outlined.MoreVert, stringResource(R.string.daypage_more), { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuItem(stringResource(R.string.daypage_delete_hour)) { menu = false; deletingHour = true }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            DateBar(date, heading, onMove, onPick = { picking = true })
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val swipe = Modifier.pointerInput(date, rtl) {
                var dx = 0f
                val far = 96.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragCancel = { dx = 0f },
                    onDragEnd = {
                        // a swipe towards the start of the line goes forward, as a page is turned
                        val forward = if (rtl) dx > 0 else dx < 0
                        if (abs(dx) > far) onMove(if (forward) date.plusDays(1) else date.minusDays(1))
                        dx = 0f
                    },
                ) { _, amount -> dx += amount }
            }
            when (load) {
                DayLoad.Loading -> Box(Modifier.fillMaxSize().then(swipe), contentAlignment = Alignment.Center) { InfiniteProgressIndicator() }
                DayLoad.Failed -> LoadError(onRetry = actions::retry, modifier = swipe)
                is DayLoad.Ready -> DayBody(load, selectedItemId, onPerson, onOpenPerson, rowActions, Modifier.fillMaxSize().then(swipe))
            }
        }
    }

    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    // the picker speaks in midnights of UTC
                    state.selectedDateMillis?.let { onMove(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { androidx.compose.material3.Text(stringResource(R.string.action_done)) }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { androidx.compose.material3.Text(stringResource(R.string.action_cancel)) }
            },
        ) { DatePicker(state) }
    }
    if (noting) NoteDialog(heading, past = date.isBefore(today), onSave = { actions.addNote(date, it); noting = false }, onDismiss = { noting = false })
    if (deletingHour) DeleteHourDialog(ready?.whole, onDismiss = { deletingHour = false }) { from, to, calls, places ->
        actions.deleteHour(from, to, calls, places); deletingHour = false
    }
    editing?.let { item ->
        EditItemDialog(item, onSave = { t, s, x -> actions.edit(item, t, s, x); editing = null }, onDismiss = { editing = null })
    }
    forgetting?.let { id ->
        CalmConfirmDialog(
            title = stringResource(R.string.daypage_not_mine_title), text = stringResource(R.string.daypage_not_mine_body),
            confirmLabel = stringResource(R.string.action_forget), onConfirm = { actions.notMine(id); forgetting = null },
            onDismiss = { forgetting = null }, destructive = true,
        )
    }
    forgettingStay?.let { stay ->
        CalmConfirmDialog(
            title = stringResource(R.string.daypage_not_mine_title), text = stringResource(R.string.daypage_not_mine_stay_body),
            confirmLabel = stringResource(R.string.action_delete), onConfirm = { actions.notMine(stay); forgettingStay = null },
            onDismiss = { forgettingStay = null }, destructive = true,
        )
    }
    namingStay?.let { s ->
        NameDialog(stringResource(R.string.name_place_title), s.stay.placeName.orEmpty(), withLabels = true, onDismiss = { namingStay = null }) { name, label ->
            actions.namePlace(s, name, label); namingStay = null
        }
    }
    namingCall?.let { c ->
        NameDialog(stringResource(R.string.call_name_title), c.call.name.orEmpty(), withLabels = false, onDismiss = { namingCall = null }) { name, _ ->
            actions.renameCall(c.itemId, name); namingCall = null
        }
    }
}

/** What a row's menu can do; the dialogs are the screen's. */
private class RowActions(
    val open: (String) -> Unit,
    val edit: (Item) -> Unit,
    val notMine: (String) -> Unit,
    /** A stay: only its time in this day goes. */
    val notMineStay: (DayEntry.Stay) -> Unit,
    val nameStay: (DayEntry.Stay) -> Unit,
    val nameCall: (DayEntry.Call) -> Unit,
)

/** The day before, the date as a pill that opens the date picker (it says the day it shows), the day after. */
@Composable
private fun DateBar(date: LocalDate, heading: String, onMove: (LocalDate) -> Unit, onPick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = BlockDefaults.PageMargin - 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PageIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.daypage_previous), { onMove(date.minusDays(1)) })
        val pick = stringResource(R.string.daypage_pick_current, heading)
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            // the whole date when it fits; in a narrow pane or at a large font size, the short one ("Dec 11, 2026")
            val style = if (maxWidth < 260.dp || largeFont()) FormatStyle.MEDIUM else FormatStyle.FULL
            Row(
                Modifier.heightIn(min = Spacing.minTouch).clip(CircleShape).background(colors.surfaceContainer)
                    .clickable(role = Role.Button, onClick = onPick).semantics { contentDescription = pick }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Today, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                Text(
                    DateTimeFormatter.ofLocalizedDate(style).format(date), fontSize = 15.sp, color = colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PageIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.daypage_next), { onMove(date.plusDays(1)) })
    }
}


@Composable
private fun DayBody(
    load: DayLoad.Ready, selectedItemId: String?, onPerson: (key: String?, entityId: String?) -> Unit, onOpenPerson: (String) -> Unit,
    actions: RowActions, modifier: Modifier,
) {
    val day = load.day
    val resources = LocalResources.current
    val card = MiuixTheme.colorScheme.surfaceContainer
    val blocks = remember(day.entries, day.window) { timelineBlocks(day.entries, day.window.zone) }
    LazyColumn(modifier, contentPadding = PaddingValues(start = BlockDefaults.PageMargin, end = BlockDefaults.PageMargin, top = 8.dp, bottom = 32.dp)) {
        item(key = "summary") {
            PageHeadline(AnnotatedString(day.summary.sentence(ResourcePhrases(resources))), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp))
        }
        if (day.people.isNotEmpty()) item(key = "people") { People(day, load.person, onPerson, onOpenPerson) }
        if (day.notes.isNotEmpty()) {
            item(key = "notes") { SectionLabel(stringResource(R.string.daypage_notes), Modifier.padding(top = 8.dp)) }
            itemsIndexedSlices(day.notes, key = { "note:" + it.id }) { i, n ->
                Column(Modifier.cardSlice(i, day.notes.size, card)) {
                    if (i > 0) RowDivider(start = 74.dp)
                    DayCaptureRow(n, n.id == selectedItemId, actions)
                }
            }
        }
        if (day.isEmpty) item(key = "empty") { EmptyDay(Modifier.padding(top = 8.dp)) }
        items(blocks, key = { it.key }) { b ->
            when (b) {
                is TimeBlock.Hour -> SectionLabel(b.at?.let { Format.time(it) } ?: stringResource(R.string.daypage_all_day), Modifier.padding(top = 8.dp))
                is TimeBlock.Quiet -> GapRow(b.gap)
                is TimeBlock.Entry -> Column(Modifier.cardSlice(b.index, b.count, card)) {
                    if (b.index > 0) RowDivider(start = 66.dp)
                    EntryRow(b.entry, load, selectedItemId, actions)
                }
            }
        }
    }
}

/** [items] with the index of each, for the rows of a card drawn row by row. */
private inline fun <T> androidx.compose.foundation.lazy.LazyListScope.itemsIndexedSlices(
    list: List<T>, noinline key: (T) -> Any, crossinline content: @Composable (Int, T) -> Unit,
) {
    items(list.size, key = { key(list[it]) }) { i -> content(i, list[i]) }
}

@Composable
private fun EntryRow(e: DayEntry, load: DayLoad.Ready, selectedItemId: String?, actions: RowActions) {
    when (e) {
        is DayEntry.Stay -> StayRow(e, e.itemId == selectedItemId, actions)
        is DayEntry.Gap -> GapRow(e)
        is DayEntry.Meeting -> MeetingRow(e, e.item.id == selectedItemId, actions)
        is DayEntry.Call -> CallRow(e, e.itemId == selectedItemId, actions)
        is DayEntry.Notifications -> NotificationsRow(e, load.apps[e.app] ?: e.app, selectedItemId, actions)
        is DayEntry.Capture -> DayCaptureRow(e.item, e.item.id == selectedItemId, actions)
        is DayEntry.Promise -> PromiseRow(e, actions)
        is DayEntry.Reminder -> TimelineRow(
            Icons.Outlined.Alarm, stringResource(R.string.daypage_reminder, e.item.displayTitle()), null, listOf(Format.time(e.start) to null),
            e.item.id == selectedItemId,
        ) { actions.open(e.item.id) }
        is DayEntry.Due -> TimelineRow(
            Icons.Outlined.Event, stringResource(R.string.daypage_due, e.item.displayTitle()), null, listOf(Format.time(e.start) to null),
            e.item.id == selectedItemId,
        ) { actions.open(e.item.id) }
    }
}

/** A piece of the timeline: the label of an hour, one row of a white card (the [index]th of [count] in a row), or a quiet gap between cards. */
internal sealed interface TimeBlock {
    val key: String

    /** [at]: the start of the hour; null for what lasts all day. */
    data class Hour(val at: Long?, override val key: String) : TimeBlock
    data class Entry(val entry: DayEntry, val index: Int, val count: Int) : TimeBlock { override val key get() = entry.key }
    data class Quiet(val gap: DayEntry.Gap) : TimeBlock { override val key get() = gap.key }
}

/**
 * The timeline of a day as the page draws it: a label for each clock hour in which something begins (all-day meetings under "All
 * day"), the entries of the hour in one white card, and a time that is not known or spent moving as a quiet line between cards.
 */
internal fun timelineBlocks(entries: List<DayEntry>, zone: java.time.ZoneId): List<TimeBlock> {
    val out = ArrayList<TimeBlock>()
    var run = ArrayList<DayEntry>()
    fun flush() {
        run.forEachIndexed { i, e -> out += TimeBlock.Entry(e, i, run.size) }
        run = ArrayList()
    }
    var started = false
    var last: Long? = null
    for (e in entries) {
        val hour = if (e is DayEntry.Meeting && e.allDay) null
        else Instant.ofEpochMilli(e.start).atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
        if (!started || hour != last) {
            flush()
            // an hour can come back when the list is not strictly in time order: its label still needs a key of its own
            out += TimeBlock.Hour(hour, "h:${hour ?: "all"}:${out.size}")
            started = true
            last = hour
        }
        if (e is DayEntry.Gap) { flush(); out += TimeBlock.Quiet(e) } else run += e
    }
    flush()
    return out
}

/** Nothing on this day: a soft badge and what a day shows, in a white card under the headline that says so. */
@Composable
private fun EmptyDay(modifier: Modifier = Modifier) {
    GroupCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // the headline above already says "Nothing kept on this day"
            SoftBadge(Icons.Outlined.Today, size = 48.dp)
            Text(
                stringResource(R.string.daypage_empty_body), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** The people of the day as pills: a tap shows only what involves them; when they are in the people graph, their page is a tap away. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun People(day: Day, person: String?, onPerson: (key: String?, entityId: String?) -> Unit, onOpenPerson: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        SectionLabel(stringResource(R.string.daypage_people))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in day.people) {
                PillChip(
                    p.name, icon = Icons.Outlined.Person, selected = p.key == person, onPage = true,
                    onClick = { if (p.key == person) onPerson(null, null) else onPerson(p.key, p.entityId) },
                )
            }
        }
        val chosen = day.people.firstOrNull { it.key == person }
        if (chosen != null) {
            Text(
                stringResource(R.string.daypage_filtered, chosen.name), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            FlowRow {
                QuietTextButton(stringResource(R.string.daypage_show_everyone), { onPerson(null, null) })
                chosen.entityId?.let { id -> QuietTextButton(stringResource(R.string.daypage_open_person, chosen.name), { onOpenPerson(id) }) }
            }
        }
    }
}

/**
 * One row of a timeline card: its kind's icon in a soft round badge, the [title], a grey [line], small pills (the time, how long, the
 * place) and a "more" menu. The words are one tap target that opens what the row is about; [emphasis]: a missed call, in red.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TimelineRow(
    icon: ImageVector, title: String, line: String?, pills: List<Pair<String, ImageVector?>>, selected: Boolean, emphasis: Boolean = false,
    menu: (@Composable (close: () -> Unit) -> Unit)? = null, onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(if (selected) colors.tertiaryContainer else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}
                .heightIn(min = 64.dp).padding(start = 16.dp, end = if (menu != null) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(if (emphasis) colors.errorContainer else colors.secondaryVariant),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = if (emphasis) colors.error else colors.onSurfaceSecondary, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 16.sp, color = if (emphasis) colors.error else colors.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!line.isNullOrBlank()) Text(line, fontSize = 13.sp, color = colors.onSurfaceVariantSummary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (pills.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((text, pillIcon) in pills) PillChip(text, icon = pillIcon)
                    }
                }
            }
        }
        if (menu != null) RowMenu(title, menu)
    }
}

@Composable
private fun RowMenu(about: String, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PageIconButton(Icons.Outlined.MoreVert, stringResource(R.string.daypage_row_more, about), { open = true }, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { androidx.compose.material3.Text(text) }, onClick = onClick, modifier = Modifier.heightIn(min = Spacing.minTouch))
}

@Composable
private fun StayRow(e: DayEntry.Stay, selected: Boolean, actions: RowActions) {
    // the stay as it lies in this day: cut at midnight, and said so
    val title = stayTitle(e.stay.copy(arrivedAt = e.start, leftAt = e.end))
    val notes = listOfNotNull(
        if (e.startsBefore) stringResource(R.string.daypage_began_before) else null,
        if (e.endsAfter) stringResource(R.string.daypage_goes_on) else null,
    ).joinToString(" · ")
    val name = stringResource(if (e.stay.placeName != null) R.string.action_rename_place else R.string.action_name_place)
    val notMine = stringResource(R.string.daypage_not_mine)
    TimelineRow(
        Icons.Outlined.Place, title, notes, listOf(durationText((e.end - e.start) / 1000) to Icons.Outlined.Schedule), selected,
        menu = { close ->
            MenuItem(name) { close(); actions.nameStay(e) }
            MenuItem(notMine) { close(); actions.notMineStay(e) }
        },
    ) { actions.open(e.itemId) }
}

/** Time that is not known, or spent moving: a quiet grey line on the page between the cards, not a card of its own. */
@Composable
private fun GapRow(e: DayEntry.Gap) {
    val length = durationText((e.end - e.start) / 1000)
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 2.dp, height = 24.dp).clip(RoundedCornerShape(1.dp)).background(MiuixTheme.colorScheme.dividerLine))
        Text(
            stringResource(if (e.moving) R.string.daypage_moving else R.string.daypage_unknown, length),
            fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 26.dp),
        )
    }
}

@Composable
private fun MeetingRow(e: DayEntry.Meeting, selected: Boolean, actions: RowActions) {
    val time = if (e.allDay) stringResource(R.string.daypage_all_day) else timeRange(e.start, e.end)
    val with = if (e.attendees.isEmpty()) null else stringResource(R.string.daypage_with, ResourcePhrases(LocalResources.current).list(e.attendees))
    val edit = stringResource(R.string.item_edit)
    val notMine = stringResource(R.string.daypage_not_mine)
    TimelineRow(
        Icons.Outlined.Event,
        e.item.displayTitle(),
        listOfNotNull(if (e.startsBefore) stringResource(R.string.daypage_began_before) else null, with).joinToString(" · "),
        listOfNotNull(time to Icons.Outlined.Schedule, e.location.ifBlank { null }?.let { it to Icons.Outlined.Place }),
        selected,
        menu = { close ->
            MenuItem(edit) { close(); actions.edit(e.item) }
            MenuItem(notMine) { close(); actions.notMine(e.item.id) }
        },
    ) { actions.open(e.item.id) }
}

@Composable
private fun CallRow(e: DayEntry.Call, selected: Boolean, actions: RowActions) {
    val change = stringResource(R.string.action_change_name)
    val notMine = stringResource(R.string.daypage_not_mine)
    TimelineRow(
        if (e.call.missed) Icons.Outlined.CallMissed else Icons.Outlined.Call, callTitle(e.call), null, listOf(Format.time(e.start) to null),
        selected, emphasis = e.call.missed,
        menu = { close ->
            MenuItem(change) { close(); actions.nameCall(e) }
            MenuItem(notMine) { close(); actions.notMine(e.itemId) }
        },
    ) { actions.open(e.itemId) }
}

/** "WhatsApp: 12 messages, 3 people", opened to the notifications themselves, in the same card. One notification is shown as itself. */
@Composable
private fun NotificationsRow(e: DayEntry.Notifications, app: String, selectedItemId: String?, actions: RowActions) {
    if (e.count == 1) {
        val item = e.items.first()
        DayCaptureRow(item, item.id == selectedItemId, actions)
        return
    }
    val colors = MiuixTheme.colorScheme
    var open by rememberSaveable(e.key) { mutableStateOf(false) }
    val messages = pluralStringResource(R.plurals.daypage_messages, e.count, e.count)
    val title = if (e.senders.size >= 2) {
        stringResource(R.string.daypage_notifications, app, messages, pluralStringResource(R.plurals.daypage_people_count, e.senders.size, e.senders.size))
    } else stringResource(R.string.daypage_notifications_one_person, app, messages)
    val state = stringResource(if (open) R.string.daypage_expanded else R.string.daypage_collapsed)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().toggleable(open, role = Role.Button) { open = it }.semantics(mergeDescendants = true) { stateDescription = state }
                .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(colors.secondaryVariant), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Notifications, contentDescription = null, tint = colors.onSurfaceSecondary, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (e.senders.isNotEmpty()) {
                    Text(
                        ResourcePhrases(LocalResources.current).list(e.senders.take(4)), fontSize = 13.sp, color = colors.onSurfaceVariantSummary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = colors.onSurfaceVariantSummary)
        }
        if (open) {
            for (item in e.items) {
                RowDivider(start = 66.dp)
                DayCaptureRow(item, item.id == selectedItemId, actions, Modifier.padding(start = 50.dp))
            }
        }
    }
}

/** Anything kept that day, with its picture; its menu edits it or takes it out of the day. */
@Composable
private fun DayCaptureRow(item: Item, selected: Boolean, actions: RowActions, modifier: Modifier = Modifier) {
    val about = item.displayTitle()
    val edit = stringResource(R.string.item_edit)
    val notMine = stringResource(R.string.daypage_not_mine)
    CaptureRow(item, onClick = { actions.open(item.id) }, modifier = modifier, selected = selected, trailing = {
        RowMenu(about) { close ->
            MenuItem(edit) { close(); actions.edit(item) }
            MenuItem(notMine) { close(); actions.notMine(item.id) }
        }
    })
}

@Composable
private fun PromiseRow(e: DayEntry.Promise, actions: RowActions) {
    val c = e.commitment
    val title = when {
        e.mine && e.toName != null -> stringResource(R.string.daypage_promise_mine_to, c.what, e.toName!!)
        e.mine -> stringResource(R.string.daypage_promise_mine, c.what)
        e.toName != null -> stringResource(R.string.daypage_promise_theirs, c.what, e.toName!!)
        else -> stringResource(R.string.daypage_promise_to_you, c.what)
    }
    val line = listOfNotNull(
        if (e.made) stringResource(R.string.daypage_promise_made) else null,
        c.dueAt?.let { if (e.due || e.made) stringResource(R.string.daypage_promise_due, Format.dueFull(it, c.dueDayOnly)) else null },
        if (c.state == "done") stringResource(R.string.daypage_promise_done) else null,
    ).joinToString(" · ")
    // a promise due on this day with no time has no time pill (D315): its place is the day's start, not "00:00"
    val pills = if (!e.made && c.dueDayOnly) emptyList() else listOf(Format.time(e.start) to null)
    TimelineRow(Icons.Outlined.Handshake, title, line, pills, selected = false) { actions.open(c.itemId) }
}

@Composable
private fun NoteDialog(heading: String, past: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // not saved with the Activity: what is typed is memory text, kept only while the dialog is open
    var text by remember { mutableStateOf("") }
    CalmDialog(
        title = stringResource(R.string.daypage_note_title, heading),
        onDismiss = onDismiss,
        buttons = listOf(
            DialogButton(stringResource(R.string.action_cancel), onDismiss),
            DialogButton(stringResource(R.string.action_save), { onSave(text) }, primary = true, enabled = text.isNotBlank()),
        ),
    ) {
        CalmTextField(text, { text = it.take(4_000) }, label = stringResource(R.string.daypage_note_hint), minLines = 3)
        if (past) Text(stringResource(R.string.daypage_note_past), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/**
 * Delete an hour of places and calls (D144's delete, from the day): the hours of the day, up to now, that hold a stay or a call; then
 * calls, places or both. A stay that crosses the hour is cut by the store, not lost.
 */
@Composable
private fun DeleteHourDialog(day: Day?, onDismiss: () -> Unit, onDelete: (from: Long, to: Long, calls: Boolean, places: Boolean) -> Unit) {
    val now = Format.clock.millis()
    val hours = remember(day, now / 60_000) { hoursOf(day, now) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var calls by rememberSaveable { mutableStateOf(true) }
    var places by rememberSaveable { mutableStateOf(true) }
    val hour = hours.firstOrNull { it.from == picked }
    val doCalls = calls && hour?.calls == true
    val doPlaces = places && hour?.places == true
    val cancel = DialogButton(stringResource(R.string.action_cancel), onDismiss)
    if (hours.isEmpty()) {
        CalmDialog(stringResource(R.string.daypage_delete_hour), onDismiss, listOf(cancel), text = stringResource(R.string.daypage_delete_hour_none))
        return
    }
    CalmDialog(
        title = stringResource(R.string.daypage_delete_hour),
        text = stringResource(R.string.daypage_delete_hour_body),
        onDismiss = onDismiss,
        buttons = listOf(
            cancel,
            DialogButton(
                stringResource(R.string.action_delete), { hour?.let { onDelete(it.from, it.to, doCalls, doPlaces) } },
                destructive = true, enabled = hour != null && (doCalls || doPlaces),
            ),
        ),
    ) {
        val colors = MiuixTheme.colorScheme
        // one choice of many: TalkBack hears the hours as one group of radio buttons
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.secondaryVariant).selectableGroup()) {
            for (h in hours) {
                val chosen = h.from == picked
                Row(
                    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton) { picked = h.from }
                        .background(if (chosen) colors.tertiaryContainer else Color.Transparent)
                        .heightIn(min = Spacing.minTouch).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(timeRange(h.from, h.to), fontSize = 16.sp, color = if (chosen) colors.onTertiaryContainer else colors.onSurface, modifier = Modifier.weight(1f))
                    if (chosen) Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.onTertiaryContainer, modifier = Modifier.size(20.dp))
                }
            }
        }
        CheckRow(stringResource(R.string.daypage_delete_calls), calls, enabled = hour?.calls != false) { calls = it }
        CheckRow(stringResource(R.string.daypage_delete_places), places, enabled = hour?.places != false) { places = it }
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked && enabled, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = Spacing.minTouch).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, fontSize = 16.sp, modifier = Modifier.weight(1f),
            color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Checkbox(state = ToggleableState(checked && enabled), onClick = null, enabled = enabled)
    }
}

/** One hour of a day that can be deleted: which of calls and places it holds. */
internal data class DeletableHour(val from: Long, val to: Long, val calls: Boolean, val places: Boolean)

/** The clock hours of [day] that have begun by [now] and hold a call or a stay. Across a change of clock time an hour is still an hour. */
internal fun hoursOf(day: Day?, now: Long): List<DeletableHour> {
    if (day == null) return emptyList()
    val w = day.window
    val out = ArrayList<DeletableHour>()
    var from = w.from
    while (from < w.to && from < now) {
        val to = from + 3_600_000L
        val calls = day.entries.any { it is DayEntry.Call && it.start >= from && it.start < to }
        val places = day.entries.any { it is DayEntry.Stay && it.start < to && it.end > from }
        if (calls || places) out += DeletableHour(from, to, calls, places)
        from = to
    }
    return out
}

/** The header sentence from the app's strings, so it follows the phone's language. */
internal class ResourcePhrases(private val r: Resources) : DayPhrases {
    fun list(xs: List<String>): String = when (xs.size) {
        0 -> ""
        1 -> xs[0]
        else -> r.getString(R.string.daypage_list_and, xs.dropLast(1).joinToString(r.getString(R.string.daypage_list_comma)), xs.last())
    }

    override fun places(named: List<String>, others: Int): String =
        if (named.isEmpty()) r.getQuantityString(R.plurals.daypage_places_count, others, others)
        else r.getString(R.string.daypage_at, list(if (others > 0) named + r.getQuantityString(R.plurals.daypage_other_places, others, others) else named))

    override fun met(names: List<String>, more: Int): String =
        r.getString(R.string.daypage_met, list(if (more > 0) names + r.getQuantityString(R.plurals.daypage_others, more, more) else names))

    override fun calls(n: Int, missed: Int): String =
        if (missed > 0) r.getQuantityString(R.plurals.daypage_calls_missed, n, n, missed) else r.getQuantityString(R.plurals.daypage_calls, n, n)

    override fun promises(n: Int): String = r.getQuantityString(R.plurals.daypage_promises, n, n)

    override fun kept(n: Int): String = r.getQuantityString(R.plurals.daypage_kept, n, n)

    override fun nothing(): String = r.getString(R.string.daypage_nothing)
}
