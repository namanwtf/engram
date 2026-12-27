package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import io.github.namanwtf.engram.core.link.LinkDisplay
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.origin.OriginAccess
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.SmallTitlePage
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.localTitle
import io.github.namanwtf.engram.ui.common.pictureId
import io.github.namanwtf.engram.ui.common.summaryRes
import io.github.namanwtf.engram.ui.common.writtenSummary
import io.github.namanwtf.engram.ui.item.CallStaySection
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.ItemModel
import io.github.namanwtf.engram.ui.theme.NoteTokens
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The Note screen (D419, plan section 5, screen 2), the model's side of [NoteContent]: one note, read on its own as the capture page
 * reads it ([ItemModel.detail], one note at a time; nothing is read in bulk for it). [onDetails]: "All details", the note's capture page
 * over this screen (D420), where back returns here.
 */
@Composable
fun NoteScreen(
    noteId: String, model: ItemModel, onBack: (() -> Unit)?, onSearch: (String) -> Unit, onGone: () -> Unit, onDetails: (() -> Unit)? = null,
    onOpenNote: (String) -> Unit = {},
) {
    val load by remember(noteId) { model.detail(noteId) }.collectAsStateWithLifecycle(initialValue = ItemLoad.Loading)
    NoteContent(noteId, load, model, onBack, onSearch, onGone, onDetails, onOpenNote)
}

/**
 * One note: its picture, its title, what Atom said of it in one line when it did, its type (a tap changes it, D425), where it came from and when; the actions Pin, Share,
 * Ask Atom about this, All details ([onDetails]: the capture page, with what is not on this screen yet: marking it sensitive, its
 * to-dos, the voice player, Edit, the corrections, Add to calendar, reading and transcribing, D420) and Forget; then where it came from (D426); then its text (and the text read from its picture), where it appears (the people, places,
 * organisations and projects it is linked to, each with how many notes it is in, a tap searches for it) and its related notes
 * ([onOpenNote] opens one, D430). A sensitive note shows its text here as its capture page does (its
 * own page is where a code shows, D411), says that it is never sent to Atom, and has no "Ask Atom about this".
 */
@Composable
fun NoteContent(
    noteId: String, load: ItemLoad, actions: ItemActions, onBack: (() -> Unit)?, onSearch: (String) -> Unit, onGone: () -> Unit,
    onDetails: (() -> Unit)? = null, onOpenNote: (String) -> Unit = {},
) {
    var forgetting by remember(noteId) { mutableStateOf(false) }
    var atomNote by remember(noteId) { mutableStateOf(false) }
    // the choice of the note's type (D425), opened from its pill
    var typing by remember(noteId) { mutableStateOf(false) }
    // "Link a note" (D453): the picker that chooses which note this one links to
    var linking by remember(noteId) { mutableStateOf(false) }
    // the note before the first "Open in Atom" is shown once: after it, this screen hands over at once even before the note is read again
    var atomNoteShown by remember { mutableStateOf(false) }
    val ready = (load as? ItemLoad.Ready)?.detail
    SmallTitlePage(title = stringResource(R.string.note_title), onBack = onBack) {
        ReadableBox {
            when (load) {
                ItemLoad.Loading -> Unit
                ItemLoad.Failed -> LoadError(actions::retry)
                ItemLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.item_gone_title), stringResource(R.string.item_gone_body))
                is ItemLoad.Ready -> NoteBody(
                    load.detail, actions, onSearch, onOpenNote,
                    onForget = { forgetting = true }, onDetails = onDetails, onType = { typing = true }, onLink = { linking = true },
                    // "Ask Atom about this" is the capture page's "Open in Atom" (D116): only when Atom is installed and checks out, and
                    // never for a sensitive note, a call or a stay (the model offers no package then)
                    onAsk = load.detail.atomPackage?.let { atom ->
                        { if (load.detail.atomNoteSeen || atomNoteShown) actions.openInAtom(load.detail.item, atom, shareText(load.detail.item)) else atomNote = true }
                    },
                )
            }
        }
    }
    if (ready != null && forgetting) {
        CalmConfirmDialog(
            title = stringResource(R.string.item_forget_title), text = stringResource(R.string.item_forget_body),
            confirmLabel = stringResource(R.string.action_forget), destructive = true,
            onConfirm = { forgetting = false; actions.forget(noteId, onGone) }, onDismiss = { forgetting = false },
        )
    }
    // a call's or a stay's type is what made it: never offered (the store refuses it too)
    if (ready != null && typing && !LocalOnly.isLocalOnly(ready.item)) {
        NoteTypeDialog(
            current = ready.item.type,
            onPick = { t -> typing = false; if (t != ready.item.type) actions.setType(noteId, t) },
            onDismiss = { typing = false },
        )
    }
    if (ready != null && atomNote) {
        val atom = ready.atomPackage
        CalmConfirmDialog(
            title = stringResource(R.string.ai_open_in_atom), text = stringResource(R.string.ai_open_in_atom_note),
            confirmLabel = stringResource(R.string.action_continue),
            onConfirm = { atomNote = false; atomNoteShown = true; if (atom != null) actions.openInAtom(ready.item, atom, shareText(ready.item)) },
            onDismiss = { atomNote = false },
        )
    }
    // "Link a note" (D453): never offered for a call or a stay, so the picker is never opened for one
    if (ready != null && linking && !LocalOnly.isLocalOnly(ready.item)) {
        LinkNoteDialog(fromId = noteId, actions = actions, onPicked = { linking = false }, onDismiss = { linking = false })
    }
}

/**
 * "Link a note" (D453): a search of the memory for the note to link from this one. The box narrows the list as the person types (the
 * most recent notes when it is empty); a tap links that note and closes. Never itself, a call, a stay, an archived note or one it
 * already links to. A tap links at once; the person can remove it again from the "Links" block.
 */
@Composable
private fun LinkNoteDialog(fromId: String, actions: ItemActions, onPicked: () -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Item>>(emptyList()) }
    // whether the first search has come back: until it has, show nothing rather than a brief "no notes" while the memory is read
    var loaded by remember { mutableStateOf(false) }
    val q = query.trim()
    LaunchedEffect(q) {
        if (q.isNotEmpty()) delay(200) // a short wait so a search does not run on every keystroke
        results = actions.linkCandidates(fromId, q)
        loaded = true
    }
    CalmDialog(
        title = stringResource(R.string.note_link_pick_title), onDismiss = onDismiss,
        buttons = listOf(DialogButton(stringResource(R.string.action_cancel), onDismiss)),
    ) {
        CalmTextField(query, { query = it }, label = stringResource(R.string.note_link_pick_hint), singleLine = true)
        if (results.isNotEmpty()) {
            for (n in results) {
                ListRow(
                    mark = { AvatarIcon(n.type.icon()) },
                    title = n.displayTitle(),
                    line = Format.date(n.createdAt),
                    clickLabel = stringResource(R.string.note_link_pick_choose, n.displayTitle()),
                ) { actions.linkNote(fromId, n.id); onPicked() }
            }
        } else if (loaded) {
            Text(
                stringResource(if (q.isEmpty()) R.string.note_link_pick_empty else R.string.note_link_pick_none),
                fontSize = NoteTokens.LabelSize, color = NoteTokens.muted,
            )
        }
    }
}

/**
 * The choice of a note's type (D425): every type a person may give, the one it has now checked. A tap picks it at once; the type is
 * then the person's, and Engram never changes it again.
 */
@Composable
private fun NoteTypeDialog(current: NoteType, onPick: (NoteType) -> Unit, onDismiss: () -> Unit) {
    CalmDialog(
        title = stringResource(R.string.note_type_pick_title), text = stringResource(R.string.note_type_pick_body), onDismiss = onDismiss,
        buttons = listOf(DialogButton(stringResource(R.string.action_cancel), onDismiss)),
    ) {
        Column {
            for (t in NoteType.choosable) {
                ChoiceRow(title = stringResource(t.labelRes()), summary = t.summaryRes()?.let { stringResource(it) }, selected = t == current, onClick = { onPick(t) })
            }
        }
    }
}

/** What "Share" hands over: the note's words only, as the capture page's "Share" (never a file of the memory). */
internal fun shareText(item: Item): String =
    listOf(item.displayTitle(), item.text.trim()).filter { it.isNotBlank() }.distinct().joinToString("\n\n").ifBlank { item.recognized.joinToString("\n") { it.text } }

private val margin = BlockDefaults.PageMargin

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteBody(
    d: ItemDetail, actions: ItemActions, onSearch: (String) -> Unit, onOpenNote: (String) -> Unit, onForget: () -> Unit, onAsk: (() -> Unit)?,
    onDetails: (() -> Unit)?, onType: () -> Unit, onLink: () -> Unit,
) {
    val item = d.item
    val colors = MiuixTheme.colorScheme
    val localOnly = LocalOnly.isLocalOnly(item)
    val sensitive = item.sensitivity == Sensitivity.SENSITIVE
    // the facts (D428): a table when they say more than how it came in and when; else those two stay pills under the title
    val facts = NoteFacts.of(d)
    val table = NoteFacts.worthATable(facts)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = margin, end = margin, top = Spacing.xs, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(BlockDefaults.Gap),
    ) {
        item.pictureId()?.let { pic -> NotePicture(item.id, pic) }
        // the person's own title, else Atom's, else the plain first line (D418); a call or a stay is said from what was kept
        val title = localTitle(item) ?: item.displayTitle()
        Column(Modifier.padding(horizontal = 4.dp, vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // its type (D425), first: a tap opens the choice; a call's or a stay's is only said
                if (localOnly) PillChip(stringResource(item.type.labelRes()), icon = item.type.icon())
                else PillChip(
                    stringResource(item.type.labelRes()), icon = item.type.icon(), onClick = onType, action = true,
                    trailingIcon = Icons.Outlined.ExpandMore, onClickLabel = stringResource(R.string.note_type_change),
                )
                if (!table) {
                    PillChip(stringResource(item.source.labelRes()), icon = item.source.icon())
                    PillChip(Format.dateTime(item.createdAt))
                }
                if (item.pinned) PillChip(stringResource(R.string.note_pinned), icon = Icons.Outlined.PushPin, selected = true)
                if (sensitive) PillChip(stringResource(R.string.note_sensitive), icon = Icons.Outlined.Lock)
            }
            if (title.isNotBlank()) {
                Text(title, fontSize = NoteTokens.TitleSize, lineHeight = NoteTokens.TitleLine, fontWeight = FontWeight.Medium, color = NoteTokens.ink, modifier = Modifier.semantics { heading() })
            }
            // the rules' line, only when neither the person nor Atom wrote a summary (theirs is a block of its own, below)
            if (!localOnly && item.summary.isNullOrBlank() && item.atom?.summary.isNullOrBlank()) {
                item.writtenSummary().takeIf { it.isNotBlank() }?.let { Text(it, fontSize = NoteTokens.SubSize, lineHeight = NoteTokens.SubLine, color = NoteTokens.muted) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NoteAction(stringResource(if (item.pinned) R.string.note_unpin else R.string.note_pin), Icons.Outlined.PushPin, on = item.pinned) { actions.setPinned(item.id, !item.pinned) }
            NoteAction(stringResource(R.string.action_share), Icons.Outlined.Share) { actions.share(shareText(item)) }
            // "Link a note" (D453): a note-to-note link the person makes; never for a call or a stay (they live only on the phone)
            if (!localOnly) NoteAction(stringResource(R.string.note_link_add), Icons.Outlined.Link, onClick = onLink)
            if (onAsk != null) NoteAction(stringResource(R.string.note_ask), Icons.Outlined.AutoAwesome, onClick = onAsk)
            // the capture page, for everything this screen does not have yet (step 5 moves the main ones here)
            if (onDetails != null) NoteAction(stringResource(R.string.note_all_details), Icons.Outlined.Info, onClick = onDetails)
            NoteAction(stringResource(R.string.action_forget), Icons.Outlined.DeleteOutline, destructive = true, onClick = onForget)
        }
        if (sensitive) {
            GroupCard {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.note_sensitive_body), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                }
            }
        }
        // the note as the thing it is (D431): a link's card first
        val card = NoteLinkCards.of(d)
        if (card != null) NoteLinkCardBlock(card, d.originApp, actions::openOrigin)
        if (table) NoteFactsBlock(facts, stringResource(item.call?.let { R.string.call_details } ?: item.stay?.let { R.string.stay_details } ?: R.string.note_facts))
        if (!localOnly) NoteSummaryBlock(item, title)
        when {
            // what is not in the table: that it never leaves the phone, and the corrections
            localOnly -> CallStaySection(item, details = false)
            // a note of one line is its title: not said twice (as on the capture page)
            item.text.isNotBlank() && item.text.trim() != item.displayTitle() -> NoteCapturedBlock(d, item.text.trim())
        }
        val read = item.recognized.joinToString("\n") { it.text }.trim()
        if (!localOnly && read.isNotEmpty()) NoteReadBlock(read)
        // the web addresses the picture shows, each to open in the browser (D431); never a sensitive note's, a call's or a stay's,
        // nor its way back again (NotePictureLinks decides)
        NotePictureLinksBlock(NotePictureLinks.of(d), actions::openOrigin)
        // where the thing lives (D426); a call or a stay has none (it lives in Engram only)
        // a link's card says it already (D431); a sensitive note never offers an address read off its screen (D431)
        val wayBack = OriginRules.offerable(item, d.origin)
        if (!localOnly && card?.origin != wayBack) wayBack?.let { NoteOrigin(it, d.originState, d.originApp, actions::openOrigin) }
        // where it appears (D430): what it is linked to, with how many notes each is in, then the newest notes that share one
        NoteAppearsInBlock(NoteAppears.of(d), onSearch)
        NoteRelatedBlock(d.related, onOpenNote)
        // the links the person made by hand (D453): the ones out of this note (removable), then the ones into it (read only)
        NoteLinksBlock(d.noteLinks, onOpenNote) { actions.unlinkNote(item.id, it) }
        NoteBacklinksBlock(d.backlinks, onOpenNote)
    }
}

/**
 * "Where it came from" (D426): a row that opens the note's web address, file or calendar event where it lives ([onOpen]: an ACTION_VIEW,
 * never a fetch). A web address says it cannot be checked from here (Engram has no internet); a file or an event that is gone from this
 * phone says so plainly and opens nothing; an origin of only an app and a time is said, and opens nothing.
 */
@Composable
internal fun NoteOrigin(o: Origin, state: OriginState?, app: String?, onOpen: (Origin) -> Unit) {
    val name = o.label?.let { LinkDisplay.safeLabel(it, fallback = it, maxChars = 60) }
    val gone = state == OriginState.GONE
    val openable = !gone && state != OriginState.UNREACHABLE && when (o.kind) {
        OriginKind.WEB -> OriginAccess.host(o.url) != null
        OriginKind.FILE, OriginKind.CALENDAR -> true
        OriginKind.APP, OriginKind.GALLERY -> false
    }
    val title = when {
        gone -> stringResource(R.string.note_origin_gone)
        openable -> stringResource(R.string.note_origin_open)
        else -> stringResource(R.string.note_origin_label)
    }
    val lines = buildList {
        when {
            gone -> add(
                when {
                    o.kind == OriginKind.CALENDAR -> stringResource(R.string.note_origin_gone_event)
                    name != null -> stringResource(R.string.note_origin_gone_file, name)
                    else -> stringResource(R.string.note_origin_gone_file_unnamed)
                },
            )
            state == OriginState.UNREACHABLE -> add(name?.let { stringResource(R.string.note_origin_unreachable, it) } ?: stringResource(R.string.note_origin_unreachable_unnamed))
            o.kind == OriginKind.WEB -> OriginAccess.host(o.url)?.let { h ->
                add(stringResource(if (o.how == OriginHow.SCREEN) R.string.note_origin_web_screen else R.string.note_origin_web, h))
            }
            o.kind == OriginKind.FILE -> add(name?.let { stringResource(R.string.note_origin_file, it) } ?: stringResource(R.string.note_origin_file_unnamed))
            o.kind == OriginKind.CALENDAR -> add(stringResource(R.string.note_origin_calendar))
        }
        when {
            o.kind == OriginKind.APP || o.kind == OriginKind.GALLERY ->
                add(app?.let { stringResource(R.string.note_origin_app, it, Format.dateTime(o.at)) } ?: stringResource(R.string.note_origin_app_unknown, Format.dateTime(o.at)))
            app != null -> add(stringResource(R.string.note_origin_from_app, app))
        }
    }
    val icon = when {
        gone || state == OriginState.UNREACHABLE -> Icons.Outlined.LinkOff
        openable -> Icons.AutoMirrored.Outlined.OpenInNew
        else -> Icons.Outlined.Apps
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(NoteTokens.BlockRadius)).background(NoteTokens.block)) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (openable) Modifier.clickable(role = Role.Button) { onOpen(o) } else Modifier)
                .semantics(mergeDescendants = true) {}
                .heightIn(min = Spacing.minTouch).padding(horizontal = NoteTokens.BlockPadding, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = if (openable) NoteTokens.accent else NoteTokens.muted, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, color = if (openable) NoteTokens.accent else NoteTokens.ink)
                for (l in lines) Text(l, fontSize = NoteTokens.LabelSize, lineHeight = 18.sp, color = NoteTokens.muted)
            }
        }
    }
}

/**
 * One action of the note as a pill: an accent outline with the accent icon and words (red for Forget), 40 dp high inside a 48 dp
 * target. [on]: it is set (the note is pinned), so it is filled with the soft accent too.
 */
@Composable
private fun NoteAction(text: String, icon: ImageVector, on: Boolean = false, destructive: Boolean = false, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val tint = if (destructive) colors.error else colors.primary
    Row(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .background(if (on) colors.tertiaryContainer else Color.Transparent).border(1.dp, tint, CircleShape)
            .heightIn(min = 40.dp).padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, color = tint, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
