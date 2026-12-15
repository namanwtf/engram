package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AlarmOn
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.remind.ReminderBook
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.FoldRow
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SmallTitlePage
import io.github.namanwtf.engram.ui.common.displaySummary
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.extractionIcon
import io.github.namanwtf.engram.ui.common.firstLink
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.itemTitleRes
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.localTitle
import io.github.namanwtf.engram.ui.common.pictureId
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.ItemModel
import io.github.namanwtf.engram.ui.state.NotifyPrompt
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * One capture, the way a single capture is shown in the calm look (D211): its picture large on top with round corners, then its title
 * and summary, where it came from and when as pills (the date opens its day), what Engram found as pills, the capture itself (its
 * text, its voice, its call or stay) on white, then what can be done with it in one white card ("Remind me", "Add to calendar", "Open
 * link", "Share", "Edit", "Open in Atom"), "Why Engram noticed this" folded away as a quiet row, and "Forget this" in red at the end.
 */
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
    var atomNote by remember(itemId) { mutableStateOf(false) }
    // the note is shown once: after it, this screen shares at once even before the item is read again
    var atomNoteShown by remember { mutableStateOf(false) }
    val ready = (load as? ItemLoad.Ready)?.detail
    val prompt by actions.notifyPrompt.collectAsStateWithLifecycle()

    SmallTitlePage(title = stringResource(ready?.let { itemTitleRes(it.item.kind, it.extractions) } ?: R.string.item_title), onBack = onBack) {
        ReadableBox {
            when (load) {
                ItemLoad.Loading -> Unit
                ItemLoad.Failed -> LoadError(actions::retry)
                ItemLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.item_gone_title), stringResource(R.string.item_gone_body))
                is ItemLoad.Ready -> ItemBody(
                    load.detail, actions, onOpenPerson, whyOpenInitially, onOpenDay,
                    onEdit = { editing = true },
                    onForget = { forgetting = true },
                    // "Open in Atom" (D116): only when Atom is installed and checks out, and never for a sensitive item
                    onAtom = load.detail.atomPackage?.let { atom ->
                        {
                            val d = load.detail
                            if (d.atomNoteSeen || atomNoteShown) actions.openInAtom(d.item, atom, shareText(d.item)) else atomNote = true
                        }
                    },
                )
            }
        }
    }
    if (ready != null) {
        if (editing) EditItemDialog(ready.item, onSave = { t, s, x -> actions.saveEdit(ready.item, t, s, x); editing = false }, onDismiss = { editing = false })
        if (forgetting) {
            CalmConfirmDialog(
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
        CalmConfirmDialog(
            title = stringResource(R.string.ai_open_in_atom),
            text = stringResource(R.string.ai_open_in_atom_note),
            confirmLabel = stringResource(R.string.action_continue),
            onConfirm = { atomNote = false; atomNoteShown = true; if (atom != null) actions.openInAtom(ready.item, atom, shareText(ready.item)) },
            onDismiss = { atomNote = false },
        )
    }
    when (prompt) {
        NotifyPrompt.EXPLAIN -> CalmConfirmDialog(
            title = stringResource(R.string.remind_permission_title), text = stringResource(R.string.remind_permission_body),
            confirmLabel = stringResource(R.string.action_continue), onConfirm = actions::notifyContinue, onDismiss = actions::notifyDismiss,
        )
        NotifyPrompt.SETTINGS -> CalmConfirmDialog(
            title = stringResource(R.string.remind_settings_title), text = stringResource(R.string.remind_settings_body),
            confirmLabel = stringResource(R.string.action_open_settings), onConfirm = actions::notifyContinue, onDismiss = actions::notifyDismiss,
        )
        null -> Unit
    }
}

/** What "Share" hands over: the item's words only (never a file of the memory). */
private fun shareText(item: Item): String =
    listOf(item.displayTitle(), item.text.trim()).filter { it.isNotBlank() }.distinct().joinToString("\n\n").ifBlank { item.recognized.joinToString("\n") { it.text } }

private val margin = BlockDefaults.PageMargin

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ItemBody(
    d: ItemDetail, actions: ItemActions, onOpenPerson: (String) -> Unit, whyOpenInitially: Boolean, onOpenDay: ((java.time.LocalDate) -> Unit)?,
    onEdit: () -> Unit, onForget: () -> Unit, onAtom: (() -> Unit)?,
) {
    val item = d.item
    var whyOpen by rememberSaveable(item.id) { mutableStateOf(whyOpenInitially) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = margin, end = margin, top = Spacing.xs, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(BlockDefaults.Gap),
    ) {
        item.pictureId()?.let { pic ->
            AttachmentPicture(
                pic, maxPx = 1600, contentDescription = stringResource(R.string.item_picture), scale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).clip(RoundedCornerShape(24.dp)),
            )
        }
        ScreenshotImageSection(d, actions)
        // the title, the summary, and where and when as pills
        Column(Modifier.padding(horizontal = 4.dp, vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            val title = localTitle(item) ?: item.displayTitle()
            if (title.isNotBlank()) MiuixText(title, fontSize = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            val summary = if (LocalOnly.isLocalOnly(item)) "" else item.displaySummary()
            if (summary.isNotBlank() && item.kind != ItemKind.VOICE) MiuixText(summary, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            // the date opens its day (D153): a calendar event's own day, anything else the day it was kept
            val event = item.kind == ItemKind.EVENT && item.source == CaptureSource.CALENDAR && item.dueAt != null
            val shownAt = if (event) item.dueAt!! else item.createdAt
            val facts = d.extractions.filter { it.userState != UserState.REJECTED && it.kind != "question" && it.kind != "promise" }.distinctBy { it.value }.take(6)
            FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillChip(stringResource(item.source.labelRes()), icon = item.source.icon())
                // a calendar event is said by when it starts, the day it opens (not when it was read from the calendar)
                if (onOpenDay != null) {
                    LinkPill(Format.dateTime(shownAt), onClick = { onOpenDay(Format.day(shownAt)) }, onClickLabel = stringResource(R.string.daypage_open_this_day))
                } else PillChip(Format.dateTime(shownAt))
                // what Engram found, at a glance; each with its reason and corrections under "Why Engram noticed this"
                for (f in facts) PillChip(f.value, icon = extractionIcon(f.kind))
            }
        }
        when {
            item.kind == ItemKind.VOICE -> VoiceSection(d, actions)
            LocalOnly.isLocalOnly(item) -> CallStaySection(item)
            item.text.isNotBlank() && item.text.trim() != item.displayTitle() -> GroupCard {
                SelectionContainer { MiuixText(item.text, fontSize = 16.sp, modifier = Modifier.padding(16.dp)) }
            }
        }
        TextFromImageSection(d, actions)
        GroupCard {
            QuickActions(d, actions)
            CardRow(stringResource(R.string.action_share), onClick = { actions.share(shareText(item)) }, icon = Icons.Outlined.Share)
            CardRow(stringResource(R.string.item_edit), onClick = onEdit, icon = Icons.Outlined.Edit)
            if (onAtom != null) CardRow(stringResource(R.string.ai_open_in_atom), onClick = onAtom, icon = Icons.Outlined.AutoAwesome)
        }
        GroupCard {
            FoldRow(stringResource(R.string.item_why), open = whyOpen, onToggle = { whyOpen = !whyOpen }) {
                RowDivider()
                Column(Modifier.padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    ItemMeta(item, actions)
                    FactsSection(d, actions)
                    CommitmentsSection(d, actions)
                    LinksSection(d, actions, onOpenPerson)
                    AttachmentsSection(item)
                }
            }
        }
        GroupCard { CardRow(stringResource(R.string.item_forget), onClick = onForget, icon = Icons.Outlined.DeleteOutline, destructive = true) }
    }
}

/**
 * The one-tap actions on what was found in it, as rows of the actions card (D104: nothing happens without the tap): the calendar's own
 * new-event screen, a reminder (with its choices, or the one set, which a tap cancels), the link.
 */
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
    if (start != null) {
        CardRow(stringResource(R.string.action_add_to_calendar), onClick = { actions.addToCalendar(item.displayTitle(), start) }, icon = Icons.Outlined.Event)
    }
    Box {
        if (reminder == null) {
            CardRow(stringResource(R.string.action_remind), onClick = { remindMenu = true }, icon = Icons.Outlined.NotificationsNone, chevron = true)
        } else {
            CardRow(
                stringResource(R.string.remind_on, Format.when_(resources, reminder)), onClick = { actions.cancelReminder(item) },
                icon = Icons.Outlined.AlarmOn, accent = true,
            )
        }
        DropdownMenu(expanded = remindMenu, onDismissRequest = { remindMenu = false }, shape = RoundedCornerShape(16.dp)) {
            val c = ReminderBook.choices(System.currentTimeMillis(), ZoneId.systemDefault())
            c.laterToday?.let { at ->
                MenuChoice(stringResource(R.string.remind_later_today, Format.time(at))) { remindMenu = false; actions.remind(item, at) }
            }
            MenuChoice(stringResource(R.string.remind_tomorrow, Format.time(c.tomorrow))) { remindMenu = false; actions.remind(item, c.tomorrow) }
            MenuChoice(stringResource(R.string.remind_next_week, Format.dayHeading(resources, Format.day(c.nextWeek)))) { remindMenu = false; actions.remind(item, c.nextWeek) }
        }
    }
    if (link != null) CardRow(stringResource(R.string.action_open_link), onClick = { actions.openLink(link) }, icon = Icons.AutoMirrored.Outlined.OpenInNew)
}

@Composable
private fun MenuChoice(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick, modifier = Modifier.heightIn(min = Spacing.minTouch))
}

/** Edit the title, the one-line summary and the text. What the person writes here is kept as theirs (D103). */
@Composable
fun EditItemDialog(item: Item, onSave: (title: String, summary: String, text: String) -> Unit, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(item.title.ifBlank { item.autoTitle }) }
    var summary by remember { mutableStateOf(item.summary ?: item.autoSummary) }
    var text by remember { mutableStateOf(item.text) }
    CalmDialog(
        title = stringResource(R.string.item_edit),
        onDismiss = onDismiss,
        buttons = listOf(
            DialogButton(stringResource(R.string.action_cancel), onDismiss),
            DialogButton(stringResource(R.string.action_save), {
                // the rules' own title, left as it was, is not turned into the person's title
                val t = if (item.title.isBlank() && title.trim() == item.autoTitle.trim()) "" else title
                val s = if (item.summary == null && summary.trim() == item.autoSummary.trim()) "" else summary
                onSave(t, s, text)
            }, primary = true),
        ),
    ) {
        CalmTextField(title, { title = it }, label = stringResource(R.string.edit_title_label), singleLine = true, floatingLabel = true)
        CalmTextField(summary, { summary = it }, label = stringResource(R.string.edit_summary_label), singleLine = true, floatingLabel = true)
        if (item.kind != ItemKind.VOICE) {
            CalmTextField(text, { text = it }, label = stringResource(R.string.edit_text_label), minLines = 4, floatingLabel = true, modifier = Modifier.heightIn(min = 120.dp))
        }
    }
}
