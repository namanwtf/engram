package io.github.namanwtf.engram.ui.day

import android.content.res.Resources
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.day.Day
import io.github.namanwtf.engram.core.day.DayEntry
import io.github.namanwtf.engram.core.day.DayPhrases
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.callTitle
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.common.stayTitle
import io.github.namanwtf.engram.ui.common.timeRange
import io.github.namanwtf.engram.ui.home.FeedRow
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
import kotlin.math.abs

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

    ScreenFrame(
        title = heading,
        onBack = onBack,
        actions = {
            // a note is about something that happened: not for a day still to come
            if (!date.isAfter(today)) {
                IconButton(onClick = { noting = true }) { Icon(Icons.Outlined.EditNote, contentDescription = stringResource(R.string.daypage_add_note)) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.daypage_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.daypage_delete_hour)) },
                        onClick = { menu = false; deletingHour = true },
                        modifier = Modifier.heightIn(min = Spacing.minTouch),
                    )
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
                DayLoad.Loading -> Box(Modifier.fillMaxSize().then(swipe), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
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
                }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_done)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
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
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(stringResource(R.string.daypage_not_mine_title)) },
            text = { Text(stringResource(R.string.daypage_not_mine_body)) },
            confirmButton = {
                TextButton(onClick = { actions.notMine(id); forgetting = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_forget), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { forgetting = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    forgettingStay?.let { stay ->
        AlertDialog(
            onDismissRequest = { forgettingStay = null },
            title = { Text(stringResource(R.string.daypage_not_mine_title)) },
            text = { Text(stringResource(R.string.daypage_not_mine_stay_body)) },
            confirmButton = {
                TextButton(onClick = { actions.notMine(stay); forgettingStay = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { forgettingStay = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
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

@Composable
private fun DateBar(date: LocalDate, heading: String, onMove: (LocalDate) -> Unit, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(date.minusDays(1)) }) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.daypage_previous))
        }
        // the picker button says what it does, with the day it shows
        val pick = stringResource(R.string.daypage_pick_current, heading)
        TextButton(
            onClick = onPick,
            modifier = Modifier.weight(1f).heightIn(min = Spacing.minTouch).semantics { contentDescription = pick },
        ) {
            Icon(Icons.Outlined.Today, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(date), modifier = Modifier.padding(start = Spacing.s),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { onMove(date.plusDays(1)) }) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.daypage_next))
        }
    }
}

@Composable
private fun DayBody(
    load: DayLoad.Ready, selectedItemId: String?, onPerson: (key: String?, entityId: String?) -> Unit, onOpenPerson: (String) -> Unit,
    actions: RowActions, modifier: Modifier,
) {
    val day = load.day
    val resources = LocalResources.current
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        item(key = "summary") {
            Text(
                day.summary.sentence(ResourcePhrases(resources)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s).semantics { heading() },
            )
        }
        if (day.people.isNotEmpty()) item(key = "people") { People(day, load.person, onPerson, onOpenPerson) }
        if (day.notes.isNotEmpty()) {
            item(key = "notes") { SectionHeader(stringResource(R.string.daypage_notes)) }
            items(day.notes, key = { "note:" + it.id }) { n ->
                CaptureRow(n, n.id == selectedItemId, actions, Modifier.padding(horizontal = Spacing.m))
            }
        }
        if (day.isEmpty) {
            item(key = "empty") { EmptyState(Icons.Outlined.Today, stringResource(R.string.daypage_nothing), stringResource(R.string.daypage_empty_body)) }
        }
        items(day.entries, key = { it.key }) { e ->
            when (e) {
                is DayEntry.Stay -> StayRow(e, e.itemId == selectedItemId, actions)
                is DayEntry.Gap -> GapRow(e)
                is DayEntry.Meeting -> MeetingRow(e, e.item.id == selectedItemId, actions)
                is DayEntry.Call -> CallRow(e, e.itemId == selectedItemId, actions)
                is DayEntry.Notifications -> NotificationsRow(e, load.apps[e.app] ?: e.app, selectedItemId, actions)
                is DayEntry.Capture -> TimeRow(Format.time(e.start)) { CaptureRow(e.item, e.item.id == selectedItemId, actions) }
                is DayEntry.Promise -> PromiseRow(e, actions)
                is DayEntry.Reminder -> LineRow(Format.time(e.start), stringResource(R.string.daypage_reminder, e.item.displayTitle()), null, e.item.id == selectedItemId) {
                    actions.open(e.item.id)
                }
                is DayEntry.Due -> LineRow(Format.time(e.start), stringResource(R.string.daypage_due, e.item.displayTitle()), null, e.item.id == selectedItemId) {
                    actions.open(e.item.id)
                }
            }
        }
    }
}

/** The people of the day as chips: a tap shows only what involves them; when they are in the people graph, their page is a tap away. */
@Composable
private fun People(day: Day, person: String?, onPerson: (key: String?, entityId: String?) -> Unit, onOpenPerson: (String) -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SectionHeader(stringResource(R.string.daypage_people), Modifier)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            for (p in day.people) {
                FilterChip(
                    selected = p.key == person,
                    onClick = { if (p.key == person) onPerson(null, null) else onPerson(p.key, p.entityId) },
                    label = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.heightIn(min = Spacing.minTouch),
                )
            }
        }
        val chosen = day.people.firstOrNull { it.key == person }
        if (chosen != null) {
            Text(stringResource(R.string.daypage_filtered, chosen.name), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                TextButton(onClick = { onPerson(null, null) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.daypage_show_everyone)) }
                chosen.entityId?.let { id ->
                    TextButton(onClick = { onOpenPerson(id) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.daypage_open_person, chosen.name)) }
                }
            }
        }
    }
}

/** A row of the timeline: the time at the start, the entry after it. */
@Composable
private fun TimeRow(time: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.Top) {
        Text(
            time, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp).padding(top = 14.dp), maxLines = 2,
        )
        Box(Modifier.weight(1f)) { content() }
    }
}

/** One plain line that opens what it is about, with an optional second line and a menu. */
@Composable
private fun LineRow(
    time: String, title: String, supporting: String?, selected: Boolean, emphasis: Boolean = false,
    menu: (@Composable (close: () -> Unit) -> Unit)? = null, onClick: () -> Unit,
) {
    TimeRow(time) {
        val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        androidx.compose.material3.Surface(shape = MaterialTheme.shapes.medium, color = bg, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}
                        .heightIn(min = Spacing.minTouch).padding(horizontal = Spacing.m, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        title, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = if (emphasis) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                    if (!supporting.isNullOrBlank()) {
                        Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (menu != null) RowMenu(title, menu)
            }
        }
    }
}

@Composable
private fun RowMenu(about: String, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.daypage_row_more, about)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick, modifier = Modifier.heightIn(min = Spacing.minTouch))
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
    LineRow(Format.time(e.start), title, notes, selected, menu = { close ->
        MenuItem(name) { close(); actions.nameStay(e) }
        MenuItem(notMine) { close(); actions.notMineStay(e) }
    }) { actions.open(e.itemId) }
}

@Composable
private fun GapRow(e: DayEntry.Gap) {
    val length = durationText((e.end - e.start) / 1000)
    TimeRow(Format.time(e.start)) {
        Text(
            stringResource(if (e.moving) R.string.daypage_moving else R.string.daypage_unknown, length),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.heightIn(min = 40.dp).padding(horizontal = Spacing.m, vertical = 10.dp),
        )
    }
}

@Composable
private fun MeetingRow(e: DayEntry.Meeting, selected: Boolean, actions: RowActions) {
    val time = if (e.allDay) stringResource(R.string.daypage_all_day) else timeRange(e.start, e.end)
    val with = if (e.attendees.isEmpty()) null else stringResource(R.string.daypage_with, ResourcePhrases(LocalResources.current).list(e.attendees))
    val edit = stringResource(R.string.item_edit)
    val notMine = stringResource(R.string.daypage_not_mine)
    LineRow(
        if (e.allDay) stringResource(R.string.daypage_all_day) else Format.time(e.start),
        e.item.displayTitle(),
        listOfNotNull(if (e.startsBefore) stringResource(R.string.daypage_began_before) else null, time, e.location.ifBlank { null }, with).joinToString(" · "),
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
    LineRow(Format.time(e.start), callTitle(e.call), null, selected, emphasis = e.call.missed, menu = { close ->
        MenuItem(change) { close(); actions.nameCall(e) }
        MenuItem(notMine) { close(); actions.notMine(e.itemId) }
    }) { actions.open(e.itemId) }
}

/** "WhatsApp: 12 messages, 3 people", opened to the notifications themselves. One notification is shown as itself. */
@Composable
private fun NotificationsRow(e: DayEntry.Notifications, app: String, selectedItemId: String?, actions: RowActions) {
    if (e.count == 1) {
        val item = e.items.first()
        TimeRow(Format.time(e.start)) { CaptureRow(item, item.id == selectedItemId, actions) }
        return
    }
    var open by rememberSaveable(e.key) { mutableStateOf(false) }
    val messages = pluralStringResource(R.plurals.daypage_messages, e.count, e.count)
    val title = if (e.senders.size >= 2) {
        stringResource(R.string.daypage_notifications, app, messages, pluralStringResource(R.plurals.daypage_people_count, e.senders.size, e.senders.size))
    } else stringResource(R.string.daypage_notifications_one_person, app, messages)
    val state = stringResource(if (open) R.string.daypage_expanded else R.string.daypage_collapsed)
    Column {
        TimeRow(Format.time(e.start)) {
            androidx.compose.material3.Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.toggleable(open, role = Role.Button) { open = it }.semantics(mergeDescendants = true) { stateDescription = state }
                        .heightIn(min = Spacing.minTouch).padding(horizontal = Spacing.m, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (e.senders.isNotEmpty()) {
                            Text(
                                ResourcePhrases(LocalResources.current).list(e.senders.take(4)), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                }
            }
        }
        if (open) {
            Column(Modifier.padding(start = 64.dp + Spacing.m, top = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (item in e.items) CaptureRow(item, item.id == selectedItemId, actions, Modifier.padding(end = Spacing.m))
            }
        }
    }
}

/** Anything kept that day, with its picture; its menu edits it or takes it out of the day. */
@Composable
private fun CaptureRow(item: Item, selected: Boolean, actions: RowActions, modifier: Modifier = Modifier) {
    val about = item.displayTitle()
    val edit = stringResource(R.string.item_edit)
    val notMine = stringResource(R.string.daypage_not_mine)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FeedRow(item, onClick = { actions.open(item.id) }, modifier = Modifier.weight(1f), selected = selected)
        RowMenu(about) { close ->
            MenuItem(edit) { close(); actions.edit(item) }
            MenuItem(notMine) { close(); actions.notMine(item.id) }
        }
    }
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
        c.dueAt?.let { if (e.due || e.made) stringResource(R.string.daypage_promise_due, Format.dateTime(it)) else null },
        if (c.state == "done") stringResource(R.string.daypage_promise_done) else null,
    ).joinToString(" · ")
    LineRow(Format.time(e.start), title, line, selected = false) { actions.open(c.itemId) }
}

@Composable
private fun NoteDialog(heading: String, past: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // not saved with the Activity: what is typed is memory text, kept only while the dialog is open
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.daypage_note_title, heading)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(
                    text, { text = it.take(4_000) }, label = { Text(stringResource(R.string.daypage_note_hint)) }, minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (past) Text(stringResource(R.string.daypage_note_past), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank(), modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.daypage_delete_hour)) },
        text = {
            if (hours.isEmpty()) Text(stringResource(R.string.daypage_delete_hour_none))
            else Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.daypage_delete_hour_body), style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(hours, key = { it.from }) { h ->
                        Row(
                            Modifier.fillMaxWidth().selectable(h.from == picked, role = Role.RadioButton) { picked = h.from }.heightIn(min = Spacing.minTouch),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = h.from == picked, onClick = null)
                            Text(timeRange(h.from, h.to), modifier = Modifier.padding(start = Spacing.s))
                        }
                    }
                }
                CheckRow(stringResource(R.string.daypage_delete_calls), calls, enabled = hour?.calls != false) { calls = it }
                CheckRow(stringResource(R.string.daypage_delete_places), places, enabled = hour?.places != false) { places = it }
            }
        },
        confirmButton = {
            val doCalls = calls && hour?.calls == true
            val doPlaces = places && hour?.places == true
            TextButton(
                onClick = { hour?.let { onDelete(it.from, it.to, doCalls, doPlaces) } },
                enabled = hour != null && (doCalls || doPlaces), modifier = Modifier.heightIn(min = Spacing.minTouch),
            ) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun CheckRow(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked && enabled, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).heightIn(min = Spacing.minTouch),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked && enabled, onCheckedChange = null, enabled = enabled)
        Text(text, modifier = Modifier.padding(start = Spacing.s))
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
