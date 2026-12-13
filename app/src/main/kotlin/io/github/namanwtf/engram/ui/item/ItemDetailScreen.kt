package io.github.namanwtf.engram.ui.item

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AlarmOn
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.remind.ReminderBook
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.localTitle
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.displaySummary
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.firstLink
import io.github.namanwtf.engram.ui.common.itemTitleRes
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.pictureId
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.ItemModel
import io.github.namanwtf.engram.ui.state.NotifyPrompt
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.ZoneId

/** One capture: its content first, one-tap actions on what was found in it, and "Why Engram noticed this" folded away. */
@Composable
fun ItemDetailScreen(
    itemId: String, model: ItemModel, onBack: (() -> Unit)?, onOpenPerson: (String) -> Unit, onGone: () -> Unit,
    onOpenDay: ((java.time.LocalDate) -> Unit)? = null,
) {
    val load by remember(itemId) { model.detail(itemId) }.collectAsStateWithLifecycle(initialValue = ItemLoad.Loading)
    ItemDetailContent(itemId, load, model, onBack, onOpenPerson, onGone, onOpenDay = onOpenDay)
}

@Composable
fun ItemDetailContent(
    itemId: String,
    load: ItemLoad,
    actions: ItemActions,
    onBack: (() -> Unit)?,
    onOpenPerson: (String) -> Unit,
    onGone: () -> Unit,
    whyOpenInitially: Boolean = false,
    onOpenDay: ((java.time.LocalDate) -> Unit)? = null,
) {
    var editing by remember(itemId) { mutableStateOf(false) }
    var forgetting by remember(itemId) { mutableStateOf(false) }
    var moreMenu by remember(itemId) { mutableStateOf(false) }
    var atomNote by remember(itemId) { mutableStateOf(false) }
    // the note is shown once: after it, this screen shares at once even before the item is read again
    var atomNoteShown by remember { mutableStateOf(false) }
    val ready = (load as? ItemLoad.Ready)?.detail
    val prompt by actions.notifyPrompt.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        ScreenFrame(
            title = stringResource(ready?.let { itemTitleRes(it.item.kind, it.extractions) } ?: R.string.item_title),
            onBack = onBack,
            modifier = Modifier.weight(1f),
        ) {
            ReadableBox {
                when (load) {
                    ItemLoad.Loading -> Unit
                    ItemLoad.Failed -> LoadError(actions::retry)
                    ItemLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.item_gone_title), stringResource(R.string.item_gone_body))
                    is ItemLoad.Ready -> ItemBody(load.detail, actions, onOpenPerson, whyOpenInitially, onOpenDay)
                }
            }
        }
        if (ready != null) {
            BottomAppBar {
                BarAction(Icons.Outlined.Share, R.string.action_share, Modifier.weight(1f)) { actions.share(shareText(ready.item)) }
                BarAction(Icons.Outlined.Edit, R.string.item_edit, Modifier.weight(1f)) { editing = true }
                BarAction(Icons.Outlined.DeleteOutline, R.string.item_forget, Modifier.weight(1f)) { forgetting = true }
                // "Open in Atom" (D116): only when Atom is installed and checks out, and never for a sensitive item
                val atom = ready.atomPackage
                if (atom != null) {
                    Box(Modifier.weight(1f)) {
                        BarAction(Icons.Outlined.MoreVert, R.string.item_more, Modifier.fillMaxWidth()) { moreMenu = true }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.ai_open_in_atom)) },
                                onClick = {
                                    moreMenu = false
                                    if (ready.atomNoteSeen || atomNoteShown) actions.openInAtom(ready.item, atom, shareText(ready.item)) else atomNote = true
                                },
                                modifier = Modifier.heightIn(min = Spacing.minTouch),
                            )
                        }
                    }
                }
            }
        }
    }
    if (ready != null) {
        if (editing) EditItemDialog(ready.item, onSave = { t, s, x -> actions.saveEdit(ready.item, t, s, x); editing = false }, onDismiss = { editing = false })
        if (forgetting) {
            ConfirmDialog(
                title = stringResource(R.string.item_forget_title),
                text = stringResource(R.string.item_forget_body),
                confirmLabel = stringResource(R.string.action_forget),
                destructive = true,
                onConfirm = { forgetting = false; actions.forget(itemId, onGone) },
                onDismiss = { forgetting = false },
            )
        }
    }
    if (ready != null && atomNote) {
        val atom = ready.atomPackage
        ConfirmDialog(
            title = stringResource(R.string.ai_open_in_atom),
            text = stringResource(R.string.ai_open_in_atom_note),
            confirmLabel = stringResource(R.string.action_continue),
            onConfirm = { atomNote = false; atomNoteShown = true; if (atom != null) actions.openInAtom(ready.item, atom, shareText(ready.item)) },
            onDismiss = { atomNote = false },
        )
    }
    when (prompt) {
        NotifyPrompt.EXPLAIN -> ConfirmDialog(
            title = stringResource(R.string.remind_permission_title), text = stringResource(R.string.remind_permission_body),
            confirmLabel = stringResource(R.string.action_continue), onConfirm = actions::notifyContinue, onDismiss = actions::notifyDismiss,
        )
        NotifyPrompt.SETTINGS -> ConfirmDialog(
            title = stringResource(R.string.remind_settings_title), text = stringResource(R.string.remind_settings_body),
            confirmLabel = stringResource(R.string.action_open_settings), onConfirm = actions::notifyContinue, onDismiss = actions::notifyDismiss,
        )
        null -> Unit
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 56.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null)
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** What "Share" hands over: the item's words only (never a file of the memory). */
private fun shareText(item: Item): String =
    listOf(item.displayTitle(), item.text.trim()).filter { it.isNotBlank() }.distinct().joinToString("\n\n").ifBlank { item.recognized.joinToString("\n") { it.text } }

@Composable
private fun ItemBody(d: ItemDetail, actions: ItemActions, onOpenPerson: (String) -> Unit, whyOpenInitially: Boolean, onOpenDay: ((java.time.LocalDate) -> Unit)?) {
    val item = d.item
    var whyOpen by rememberSaveable(item.id) { mutableStateOf(whyOpenInitially) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        item.pictureId()?.let { pic ->
            AttachmentPicture(
                pic, maxPx = 1600, contentDescription = stringResource(R.string.item_picture), scale = ContentScale.FillWidth,
                modifier = Modifier.padding(horizontal = Spacing.m).fillMaxWidth().heightIn(min = 160.dp).clip(RoundedCornerShape(20.dp)),
            )
        }
        ScreenshotImageSection(d, actions)
        Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            val title = localTitle(item) ?: item.displayTitle()
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            val summary = if (LocalOnly.isLocalOnly(item)) "" else item.displaySummary()
            if (summary.isNotBlank() && item.kind != ItemKind.VOICE) Text(summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // the date opens its day (D153): a calendar event's own day, anything else the day it was kept
            val event = item.kind == ItemKind.EVENT && item.source == CaptureSource.CALENDAR && item.dueAt != null
            val shownAt = if (event) item.dueAt!! else item.createdAt
            val openLabel = stringResource(R.string.daypage_open_this_day)
            Text(
                // a calendar event is said by when it starts, the day it opens (not when it was read from the calendar)
                stringResource(item.source.labelRes()) + " · " + Format.dateTime(shownAt),
                style = MaterialTheme.typography.labelLarge,
                color = if (onOpenDay != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (onOpenDay == null) Modifier else Modifier
                    .heightIn(min = Spacing.minTouch)
                    .clickable(role = Role.Button, onClickLabel = openLabel) { onOpenDay(Format.day(shownAt)) }
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }
        if (item.kind == ItemKind.VOICE) VoiceSection(d, actions)
        else if (LocalOnly.isLocalOnly(item)) CallStaySection(item)
        else if (item.text.isNotBlank() && item.text.trim() != item.displayTitle()) {
            SelectionContainer { Text(item.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = Spacing.m)) }
        }
        TextFromImageSection(d, actions)
        QuickActions(d, actions)

        HorizontalDivider(Modifier.padding(horizontal = Spacing.m))
        val state = stringResource(if (whyOpen) R.string.state_open else R.string.state_closed)
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { whyOpen = !whyOpen }.heightIn(min = 56.dp).padding(horizontal = Spacing.m)
                .semantics(mergeDescendants = true) { stateDescription = state },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.item_why), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(if (whyOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(whyOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                ItemMeta(item, actions)
                FactsSection(d, actions)
                CommitmentsSection(d, actions)
                LinksSection(d, actions, onOpenPerson)
                AttachmentsSection(item)
            }
        }
        Spacer(Modifier.height(Spacing.m))
    }
}

/** One tap each, and nothing happens without it (D104): the calendar's own new-event screen, a reminder, the link. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun QuickActions(d: ItemDetail, actions: ItemActions) {
    val item = d.item
    val resources = LocalResources.current
    val kept = d.extractions.filter { it.userState != UserState.REJECTED }
    val booking = kept.firstOrNull { it.kind == "booking" }
    val start = booking?.attrs?.get(BookingAttrs.START)?.toLongOrNull() ?: booking?.epochMs ?: item.dueAt ?: kept.firstOrNull { it.kind == "date" }?.epochMs
    val link = item.firstLink()
    val reminder = d.reminderAt
    var remindMenu by remember { mutableStateOf(false) }
    FlowRow(Modifier.padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (start != null) {
            AssistChip(
                onClick = { actions.addToCalendar(item.displayTitle(), start) },
                label = { Text(stringResource(R.string.action_add_to_calendar)) },
                leadingIcon = { Icon(Icons.Outlined.Event, contentDescription = null, Modifier.padding(0.dp)) },
                modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
        }
        Box {
            AssistChip(
                onClick = { if (reminder == null) remindMenu = true else actions.cancelReminder(item) },
                label = {
                    Text(if (reminder == null) stringResource(R.string.action_remind) else stringResource(R.string.remind_on, Format.when_(resources, reminder)))
                },
                leadingIcon = { Icon(if (reminder == null) Icons.Outlined.NotificationsNone else Icons.Outlined.AlarmOn, contentDescription = null) },
                colors = if (reminder != null) AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else AssistChipDefaults.assistChipColors(),
                modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
            DropdownMenu(expanded = remindMenu, onDismissRequest = { remindMenu = false }) {
                val c = ReminderBook.choices(System.currentTimeMillis(), ZoneId.systemDefault())
                c.laterToday?.let { at ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.remind_later_today, Format.time(at))) }, onClick = { remindMenu = false; actions.remind(item, at) })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.remind_tomorrow, Format.time(c.tomorrow))) }, onClick = { remindMenu = false; actions.remind(item, c.tomorrow) })
                DropdownMenuItem(text = { Text(stringResource(R.string.remind_next_week, Format.dayHeading(resources, Format.day(c.nextWeek)))) }, onClick = { remindMenu = false; actions.remind(item, c.nextWeek) })
            }
        }
        if (link != null) {
            AssistChip(
                onClick = { actions.openLink(link) },
                label = { Text(stringResource(R.string.action_open_link)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                modifier = Modifier.heightIn(min = Spacing.minTouch),
            )
        }
    }
}

/** Edit the title, the one-line summary and the text. What the person writes here is kept as theirs (D103). */
@Composable
fun EditItemDialog(item: Item, onSave: (title: String, summary: String, text: String) -> Unit, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(item.title.ifBlank { item.autoTitle }) }
    var summary by remember { mutableStateOf(item.summary ?: item.autoSummary) }
    var text by remember { mutableStateOf(item.text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.item_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.edit_title_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(summary, { summary = it }, label = { Text(stringResource(R.string.edit_summary_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (item.kind != ItemKind.VOICE) {
                    OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.edit_text_label)) }, minLines = 4, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // the rules' own title, left as it was, is not turned into the person's title
                val t = if (item.title.isBlank() && title.trim() == item.autoTitle.trim()) "" else title
                val s = if (item.summary == null && summary.trim() == item.autoSummary.trim()) "" else summary
                onSave(t, s, text)
            }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}
