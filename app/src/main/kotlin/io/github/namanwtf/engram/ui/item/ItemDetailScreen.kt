package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.FoldRow
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.SmallTitlePage
import io.github.namanwtf.engram.ui.common.displaySummary
import io.github.namanwtf.engram.ui.common.summaryByAtom
import io.github.namanwtf.engram.ai.DigestQueueState
import kotlinx.coroutines.flow.StateFlow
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
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * One capture, the way Essential Space shows one (D280): its picture large on top with round corners; its title (24 sp) with where it
 * came from, when, and what Engram found as pills (a name searches for it, D340); SUMMARY; TO-DOS (D281); the capture itself as YOUR NOTE (its
 * text, its voice, or its call or stay); one row of the actions that apply as pills ("Add to calendar", "Remind me", "Open link");
 * then, folded away, "Text from image" (D283) and "Why Engram noticed this". "Share", "Edit", "Open in Atom", "Keep this image" and
 * "Forget this" (in red) are in the ⋮ menu of the top bar; each keeps its confirmation.
 */
@Composable
fun ItemDetailScreen(
    itemId: String, model: ItemModel, digests: StateFlow<DigestQueueState>, onBack: (() -> Unit)?, onSearch: (String) -> Unit, onGone: () -> Unit,
) {
    val load by remember(itemId) { model.detail(itemId) }.collectAsStateWithLifecycle(initialValue = ItemLoad.Loading)
    val queue by digests.collectAsStateWithLifecycle()
    ItemDetailContent(itemId, load, model, onBack, onSearch, onGone, summarising = queue.doing == itemId)
}

@Composable
fun ItemDetailContent(
    itemId: String,
    load: ItemLoad,
    actions: ItemActions,
    onBack: (() -> Unit)?,
    onSearch: (String) -> Unit,
    onGone: () -> Unit,
    whyOpenInitially: Boolean = false,
    textOpenInitially: Boolean = false,
    /** Atom is writing this capture's digest right now (D390): "Summarising…" under its summary. */
    summarising: Boolean = false,
) {
    var editing by remember(itemId) { mutableStateOf(false) }
    var forgetting by remember(itemId) { mutableStateOf(false) }
    var atomNote by remember(itemId) { mutableStateOf(false) }
    // the note is shown once: after it, this screen shares at once even before the item is read again
    var atomNoteShown by remember { mutableStateOf(false) }
    val ready = (load as? ItemLoad.Ready)?.detail
    val prompt by actions.notifyPrompt.collectAsStateWithLifecycle()
    // "Open in Atom" (D116): only when Atom is installed and checks out, and never for a sensitive item
    val onAtom: (() -> Unit)? = ready?.atomPackage?.let { atom ->
        { if (ready.atomNoteSeen || atomNoteShown) actions.openInAtom(ready.item, atom, shareText(ready.item)) else atomNote = true }
    }

    SmallTitlePage(
        title = stringResource(ready?.let { itemTitleRes(it.item.kind, it.extractions) } ?: R.string.item_title),
        onBack = onBack,
        actions = {
            if (ready != null) ItemMenu(ready, actions, onEdit = { editing = true }, onForget = { forgetting = true }, onAtom = onAtom)
        },
    ) {
        ReadableBox {
            when (load) {
                ItemLoad.Loading -> Unit
                ItemLoad.Failed -> LoadError(actions::retry)
                ItemLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.item_gone_title), stringResource(R.string.item_gone_body))
                is ItemLoad.Ready -> ItemBody(load.detail, actions, onSearch, whyOpenInitially, textOpenInitially, summarising)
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

/** Text that someone or something else wrote (a shared page, a message, a calendar entry), not the person's own note. */
private val othersText = setOf(CaptureSource.SHARE, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.CLIPBOARD, CaptureSource.LINK, CaptureSource.IMPORT)

/**
 * The ⋮ of the top bar (D280): the actions on the capture itself. "Forget this" is last and in red, and asks first; "Keep this image"
 * (a watcher's screenshot whose image is still there, D190) says in a message what it did.
 */
@Composable
private fun ItemMenu(d: ItemDetail, actions: ItemActions, onEdit: () -> Unit, onForget: () -> Unit, onAtom: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    val kept = d.image?.kept == true
    Box {
        PageIconButton(Icons.Outlined.MoreVert, stringResource(R.string.item_menu), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            MenuChoice(stringResource(R.string.action_share), Icons.Outlined.Share) { open = false; actions.share(shareText(d.item)) }
            MenuChoice(stringResource(R.string.item_edit), Icons.Outlined.Edit) { open = false; onEdit() }
            if (onAtom != null) MenuChoice(stringResource(R.string.ai_open_in_atom), Icons.Outlined.AutoAwesome) { open = false; onAtom() }
            if (canKeepImage(d)) {
                MenuChoice(stringResource(if (kept) R.string.item_keep_image_off else R.string.shots_keep_image), Icons.Outlined.PushPin) {
                    open = false; actions.keepImage(d.item.id, !kept)
                }
            }
            MenuChoice(stringResource(R.string.item_forget), Icons.Outlined.DeleteOutline, destructive = true) { open = false; onForget() }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ItemBody(
    d: ItemDetail, actions: ItemActions, onSearch: (String) -> Unit, whyOpenInitially: Boolean, textOpenInitially: Boolean, summarising: Boolean,
) {
    val item = d.item
    var whyOpen by rememberSaveable(item.id) { mutableStateOf(whyOpenInitially) }
    val localOnly = LocalOnly.isLocalOnly(item)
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
        ScreenshotImageSection(d)
        // the title, and where and when as pills
        Column(Modifier.padding(horizontal = 4.dp, vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            val title = localTitle(item) ?: item.displayTitle()
            if (title.isNotBlank()) MiuixText(title, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            // when: a calendar event's own start, anything else when it was kept (the Day page it opened is gone, D340)
            val event = item.kind == ItemKind.EVENT && item.source == CaptureSource.CALENDAR && item.dueAt != null
            val shownAt = if (event) item.dueAt!! else item.createdAt
            val facts = d.extractions.filter { it.userState != UserState.REJECTED && it.kind != "question" && it.kind != "promise" }.distinctBy { it.value }.take(6)
            FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillChip(stringResource(item.source.labelRes()), icon = item.source.icon())
                // a calendar event is said by when it starts (not when it was read from the calendar)
                PillChip(Format.dateTime(shownAt))
                // what Engram found, at a glance; each with its reason and corrections under "Why Engram noticed this". A name is a
                // search for it (D340)
                for (f in facts) {
                    if (f.kind == "person") LinkPill(f.value, onClick = { onSearch(f.value) }, icon = extractionIcon(f.kind), onClickLabel = stringResource(R.string.links_search, f.value))
                    else PillChip(f.value, icon = extractionIcon(f.kind))
                }
            }
        }
        // a call or a stay has no summary to show: what it holds is said in its own card, and never leaves the phone (D142)
        if (!localOnly) SummarySection(item.displaySummary(), byAtom = item.summaryByAtom(), working = summarising)
        // nor to-dos: a call or a stay stays out of tasks, as it stays out of Link and the AI (D284)
        if (!localOnly) TodoSection(d, actions)
        NoteSection(d, actions)
        ActionPills(d, actions)
        TextFromImageSection(d, actions, openInitially = textOpenInitially)
        GroupCard {
            FoldRow(stringResource(R.string.item_why), open = whyOpen, onToggle = { whyOpen = !whyOpen }) {
                RowDivider()
                Column(Modifier.padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    ItemMeta(item, actions)
                    FactsSection(d, actions)
                    CommitmentsSection(d, actions)
                    LinksSection(d, actions, onSearch)
                    AttachmentsSection(item)
                }
            }
        }
    }
}

/**
 * YOUR NOTE: the capture itself. A voice note (play it, its length, its transcript), the person's own words, or, for what someone else
 * wrote (a shared page, a message), the same card under "Text". A call or a stay is its own card, without a label.
 */
@Composable
private fun NoteSection(d: ItemDetail, actions: ItemActions) {
    val item = d.item
    when {
        // a voice note, or a screenshot that a voice note joined (D320): the recording and its transcript are the note
        item.kind == ItemKind.VOICE || item.attachments.any { it.kind == "audio" } -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(R.string.item_your_note))
            VoiceSection(d, actions)
        }
        LocalOnly.isLocalOnly(item) -> CallStaySection(item)
        item.text.isNotBlank() && item.text.trim() != item.displayTitle() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(if (item.source in othersText) R.string.item_text else R.string.item_your_note))
            GroupCard { SelectionContainer { MiuixText(item.text, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(16.dp)) } }
        }
    }
}

/**
 * The one-tap actions on what was found in it, as one row of accent-outlined pills that wraps when it must (D104: nothing happens
 * without the tap): the calendar's own new-event screen when a time was found, a reminder (its choices, or the one set, which a tap
 * cancels), the first link.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ActionPills(d: ItemDetail, actions: ItemActions) {
    val item = d.item
    val resources = LocalResources.current
    val kept = d.extractions.filter { it.userState != UserState.REJECTED }
    val booking = kept.firstOrNull { it.kind == "booking" }
    val start = booking?.attrs?.get(BookingAttrs.START)?.toLongOrNull() ?: booking?.epochMs ?: item.dueAt ?: kept.firstOrNull { it.kind == "date" }?.epochMs
    val link = item.firstLink()
    val reminder = d.reminderAt
    var remindMenu by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (start != null) ActionPill(stringResource(R.string.action_add_to_calendar), Icons.Outlined.Event) { actions.addToCalendar(item.displayTitle(), start) }
        Box {
            if (reminder == null) ActionPill(stringResource(R.string.action_remind), Icons.Outlined.NotificationsNone) { remindMenu = true }
            else ActionPill(stringResource(R.string.remind_on, Format.when_(resources, reminder)), Icons.Outlined.AlarmOn, on = true) { actions.cancelReminder(item) }
            DropdownMenu(expanded = remindMenu, onDismissRequest = { remindMenu = false }, shape = RoundedCornerShape(16.dp)) {
                val c = ReminderBook.choices(System.currentTimeMillis(), ZoneId.systemDefault())
                c.laterToday?.let { at ->
                    MenuChoice(stringResource(R.string.remind_later_today, Format.time(at))) { remindMenu = false; actions.remind(item, at) }
                }
                MenuChoice(stringResource(R.string.remind_tomorrow, Format.time(c.tomorrow))) { remindMenu = false; actions.remind(item, c.tomorrow) }
                MenuChoice(stringResource(R.string.remind_next_week, Format.dayHeading(resources, Format.day(c.nextWeek)))) { remindMenu = false; actions.remind(item, c.nextWeek) }
            }
        }
        if (link != null) ActionPill(stringResource(R.string.action_open_link), Icons.AutoMirrored.Outlined.OpenInNew) { actions.openLink(link) }
    }
}

/**
 * One action as a pill: an accent outline, the accent icon and words, 40 dp high inside a 48 dp target. [on]: it is set (a reminder),
 * so it is filled with the soft accent too.
 */
@Composable
private fun ActionPill(text: String, icon: ImageVector, on: Boolean = false, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .background(if (on) colors.tertiaryContainer else Color.Transparent).border(1.dp, colors.primary, CircleShape)
            .heightIn(min = 40.dp).padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
        MiuixText(text, color = colors.primary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MenuChoice(text: String, icon: ImageVector? = null, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
        onClick = onClick,
        leadingIcon = icon?.let { i -> { Icon(i, contentDescription = null, tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } },
        modifier = Modifier.heightIn(min = Spacing.minTouch),
    )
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
