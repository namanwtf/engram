package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.GroupTitle
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.RowIcon
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.headline
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.localTitle
import io.github.namanwtf.engram.ui.common.preview
import io.github.namanwtf.engram.ui.item.TextInputDialog
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.LoopActions
import io.github.namanwtf.engram.ui.state.PeopleModel
import io.github.namanwtf.engram.ui.state.PersonDetail
import io.github.namanwtf.engram.ui.state.PersonLoad

private enum class PersonDialog { NONE, RENAME, MERGE, NOT_PERSON, FORGET }

/**
 * One person (D184, D229): their name as the page's large title, how often they come up and when you were last in touch as pills,
 * what is open between you both ways (the rows of the open loops screen), every memory and call with them newest first, and the tools
 * to fix or forget them behind the "more" button at the top.
 */
@Composable
fun PersonDetailScreen(
    personId: String,
    model: PeopleModel,
    onBack: (() -> Unit)?,
    onOpenItem: (String) -> Unit,
    onGone: () -> Unit,
    selectedItemId: String? = null,
) {
    val load by remember(personId) { model.detail(personId) }.collectAsStateWithLifecycle(initialValue = PersonLoad.Loading)
    var dialog by rememberSaveable(personId) { mutableStateOf(PersonDialog.NONE) }
    val ready = (load as? PersonLoad.Ready)?.detail
    PersonContent(
        load = load,
        actions = model,
        onBack = onBack,
        onOpenItem = onOpenItem,
        selectedItemId = selectedItemId,
        onSplit = { itemId, name -> ready?.let { model.split(it.person.id, itemId, name) } },
        onMore = { ready?.let { model.showMore(it.person.id) } },
        onImportant = if (ready?.mattersOn == false) null else ({ on -> ready?.let { model.setImportant(it, on) } }),
        onRetry = model::retry,
        menu = listOf(
            RowMenuEntry(stringResource(R.string.action_rename), Icons.Outlined.Edit) { dialog = PersonDialog.RENAME },
            RowMenuEntry(stringResource(R.string.person_merge), Icons.Outlined.MergeType) { dialog = PersonDialog.MERGE },
            RowMenuEntry(stringResource(R.string.person_not_person), Icons.Outlined.PersonOff) { dialog = PersonDialog.NOT_PERSON },
            RowMenuEntry(stringResource(R.string.person_forget), Icons.Outlined.DeleteOutline, destructive = true) { dialog = PersonDialog.FORGET },
        ),
    )
    if (ready != null) PersonDialogs(dialog, ready, model, onGone) { dialog = PersonDialog.NONE }
}

/**
 * The stateless person page: [load] as it is (nothing while loading, a "try again" card, "this person is gone", or the person), and
 * [menu] behind the "more" button at the top once the person is there.
 */
@Composable
fun PersonContent(
    load: PersonLoad,
    actions: LoopActions,
    onBack: (() -> Unit)?,
    onOpenItem: (String) -> Unit,
    selectedItemId: String?,
    onSplit: (itemId: String, name: String) -> Unit,
    onMore: () -> Unit,
    onImportant: ((Boolean) -> Unit)? = null,
    onRetry: () -> Unit = {},
    menu: List<RowMenuEntry> = emptyList(),
    now: Long = Format.clock.millis(),
) {
    val d = (load as? PersonLoad.Ready)?.detail
    LazyTitlePage(
        title = d?.person?.name ?: stringResource(R.string.person_title),
        onBack = onBack,
        actions = { if (d != null) RowMoreMenu(stringResource(R.string.person_more), menu) },
    ) {
        when (load) {
            PersonLoad.Loading -> Unit
            PersonLoad.Failed -> loadFailedItem(true, onRetry)
            PersonLoad.Gone -> item(key = "gone") {
                SettingsGroup(first = true) {
                    TextRow(stringResource(R.string.person_gone_title))
                    NoteRow(stringResource(R.string.person_gone_body))
                }
            }
            is PersonLoad.Ready -> personItems(load.detail, actions, onOpenItem, selectedItemId, onSplit, onMore, onImportant, now)
        }
    }
}

private fun LazyListScope.personItems(
    d: PersonDetail,
    actions: LoopActions,
    onOpenItem: (String) -> Unit,
    selectedItemId: String?,
    onSplit: (String, String) -> Unit,
    onMore: () -> Unit,
    onImportant: ((Boolean) -> Unit)?,
    now: Long,
) {
    item(key = "header") { Header(d) }
    // "What matters" (part 6): first on For you and in open loops
    if (onImportant != null) item(key = "important") {
        SettingsGroup {
            SwitchRow(
                title = stringResource(R.string.person_important), checked = d.important, onCheckedChange = onImportant,
                summary = stringResource(R.string.person_important_body),
            )
        }
    }
    // what is open between you, both ways
    if (d.iOwe.isEmpty() && d.theyOwe.isEmpty()) item(key = "nothing-open") {
        SettingsGroup(title = stringResource(R.string.person_open_with, d.person.name)) { NoteRow(stringResource(R.string.person_nothing_open)) }
    }
    loops("you-owe", R.string.person_you_owe, d.iOwe, actions, onOpenItem, now)
    loops("they-owe", R.string.person_they_owe_you, d.theyOwe, actions, onOpenItem, now)
    // every memory and call with them, newest first
    item(key = "recent") {
        Column {
            GroupTitle(stringResource(R.string.person_recent_heading))
            GroupCard {
                if (d.items.isEmpty()) NoteRow(stringResource(R.string.person_no_memories))
                d.items.forEach { MemoryRow(it, d.person.name, it.id == selectedItemId, onOpenItem, onSplit) }
                if (d.hasMore) ArrowRow(title = stringResource(R.string.person_show_more), onClick = onMore)
            }
        }
    }
}

/** The monogram and the facts as white pills: memories, calls, the last 30 days, when you were last in touch. Aliases under them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(d: PersonDetail) {
    val resources = LocalResources.current
    val s = d.summary
    val pills = listOfNotNull(
        pluralStringResource(R.plurals.people_memories, s.mentions, s.mentions),
        if (s.calls > 0) pluralStringResource(R.plurals.person_calls, s.calls, s.calls) else null,
        pluralStringResource(R.plurals.person_recent, s.recent, s.recent),
        s.lastContact?.let { stringResource(R.string.person_last_contact, Format.dayHeading(resources, Format.day(it))) } ?: stringResource(R.string.person_never_contact),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Monogram(d.person.name, size = 56.dp)
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pills.forEach { PillChip(it, onPage = true) }
            }
        }
        val aliases = d.person.aliases.filter { !it.equals(d.person.name, ignoreCase = true) }
        if (aliases.isNotEmpty()) Footnote(stringResource(R.string.person_also, aliases.joinToString(", ")), Modifier.padding(top = 4.dp))
    }
}

private fun LazyListScope.loops(key: String, title: Int, loops: List<OpenLoop>, actions: LoopActions, onOpenItem: (String) -> Unit, now: Long) {
    if (loops.isEmpty()) return
    item(key = key) {
        Column {
            GroupTitle(stringResource(title))
            GroupCard { loops.forEach { LoopRow(it, actions, onOpenItem, now = now, withPerson = false) } }
        }
    }
}

/**
 * One memory with them: its kind, its headline, a line of it, where it came from and when. Its "more" button moves it to someone else
 * when it was never about them; a call keeps the name the phone gave it, so it has none.
 */
@Composable
private fun MemoryRow(item: Item, personName: String, selected: Boolean, onOpenItem: (String) -> Unit, onSplit: (String, String) -> Unit) {
    var asking by rememberSaveable(item.id) { mutableStateOf(false) }
    val kind = stringResource(item.kind.labelRes())
    val title = localTitle(item) ?: item.headline().ifEmpty { kind }
    val line = listOf(item.preview(), stringResource(item.source.labelRes()) + " · " + Format.ago(item.createdAt)).filter { it.isNotBlank() }.joinToString("\n")
    TaskRow(
        title = title, line = line, selected = selected, onClick = { onOpenItem(item.id) },
        leading = { RowIcon(item.kind.icon()) },
        trailing = if (LocalOnly.isLocalOnly(item)) null else {
            {
                RowMoreMenu(
                    stringResource(R.string.person_item_more),
                    listOf(RowMenuEntry(stringResource(R.string.person_split), Icons.Outlined.CallSplit) { asking = true }),
                )
            }
        },
    )
    if (asking) TextInputDialog(
        title = stringResource(R.string.person_split_title), label = stringResource(R.string.person_split_label), initial = "",
        onSave = { asking = false; if (it.isNotBlank() && !it.trim().equals(personName, ignoreCase = true)) onSplit(item.id, it) },
        onDismiss = { asking = false },
    )
}

@Composable
private fun PersonDialogs(which: PersonDialog, d: PersonDetail, model: PeopleModel, onGone: () -> Unit, close: () -> Unit) {
    val p = d.person
    when (which) {
        PersonDialog.NONE -> Unit
        PersonDialog.RENAME -> TextInputDialog(
            title = stringResource(R.string.action_rename), label = stringResource(R.string.facts_name_label), initial = p.name,
            onSave = { model.rename(p.id, it, then = onGone); close() }, onDismiss = close,
        )
        PersonDialog.MERGE -> MergeDialog(d, model, onGone, close)
        PersonDialog.NOT_PERSON -> CalmConfirmDialog(
            title = stringResource(R.string.person_not_person_title, p.name), text = stringResource(R.string.person_not_person_body),
            confirmLabel = stringResource(R.string.action_remove), destructive = true,
            onConfirm = { close(); model.reject(p.id, onGone) }, onDismiss = close,
        )
        PersonDialog.FORGET -> ForgetPersonDialog(d, model, onGone, close)
    }
}

@Composable
private fun MergeDialog(d: PersonDetail, model: PeopleModel, onGone: () -> Unit, close: () -> Unit) {
    val people by model.state.collectAsStateWithLifecycle()
    val others = people.people.filter { it.id != d.person.id }
    var target by remember { mutableStateOf<String?>(null) }
    CalmDialog(stringResource(R.string.person_merge_title, d.person.name), close, buttons = dialogButtons(
            confirmLabel = stringResource(R.string.person_merge_confirm),
            onConfirm = { val t = target; if (t != null) { close(); model.merge(keep = t, drop = d.person.id, then = onGone) } },
            onCancel = close, confirmEnabled = target != null,
        )) {
        if (others.isEmpty()) DialogText(stringResource(R.string.person_merge_none))
        else {
            DialogText(stringResource(R.string.person_merge_body))
            GroupCard(Modifier.padding(vertical = 4.dp)) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(others, key = { it.id }) { o -> ChoiceRow(o.name, selected = target == o.id, onClick = { target = o.id }) }
                }
            }
        }
    }
}

@Composable
private fun ForgetPersonDialog(d: PersonDetail, model: PeopleModel, onGone: () -> Unit, close: () -> Unit) {
    var withItems by remember { mutableStateOf(false) }
    CalmDialog(stringResource(R.string.person_forget_title, d.person.name), close, buttons = dialogButtons(stringResource(R.string.action_forget), onConfirm = { close(); model.forget(d.person.id, withItems, onGone) }, onCancel = close, destructive = true)) {
        DialogText(stringResource(R.string.person_forget_body))
        GroupCard(Modifier.padding(vertical = 4.dp)) {
            SwitchRow(
                title = pluralStringResource(R.plurals.person_forget_items, d.summary.mentions, d.summary.mentions),
                checked = withItems, onCheckedChange = { withItems = it },
            )
        }
    }
}
