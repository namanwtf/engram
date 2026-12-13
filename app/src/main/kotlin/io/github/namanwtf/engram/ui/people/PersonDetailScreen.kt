package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ItemRow
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.item.TextInputDialog
import io.github.namanwtf.engram.ui.state.LoopActions
import io.github.namanwtf.engram.ui.state.PeopleModel
import io.github.namanwtf.engram.ui.state.PersonDetail
import io.github.namanwtf.engram.ui.state.PersonLoad
import io.github.namanwtf.engram.ui.theme.Spacing

private enum class PersonDialog { NONE, RENAME, MERGE, NOT_PERSON, FORGET }

/**
 * One person (D184): who they are and when you were last in touch, what is open between you both ways (with reasons, sources and the
 * actions of the open loops screen), every memory and call with them newest first, and the tools to fix or forget them.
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
    var menu by remember { mutableStateOf(false) }
    val ready = load as? PersonLoad.Ready

    ScreenFrame(
        title = ready?.detail?.person?.name ?: stringResource(R.string.person_title),
        onBack = onBack,
        actions = {
            if (ready != null) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.person_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_rename)) }, onClick = { menu = false; dialog = PersonDialog.RENAME })
                    DropdownMenuItem(text = { Text(stringResource(R.string.person_merge)) }, onClick = { menu = false; dialog = PersonDialog.MERGE })
                    DropdownMenuItem(text = { Text(stringResource(R.string.person_not_person)) }, onClick = { menu = false; dialog = PersonDialog.NOT_PERSON })
                    DropdownMenuItem(text = { Text(stringResource(R.string.person_forget)) }, onClick = { menu = false; dialog = PersonDialog.FORGET })
                }
            }
        },
    ) {
        ReadableBox {
            when (load) {
                PersonLoad.Loading -> Unit
                PersonLoad.Failed -> LoadError(model::retry)
                PersonLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.person_gone_title), stringResource(R.string.person_gone_body))
                is PersonLoad.Ready -> {
                    val d = (load as PersonLoad.Ready).detail
                    PersonBody(
                        d, model, onOpenItem, selectedItemId,
                        onSplit = { itemId, name -> model.split(d.person.id, itemId, name) },
                        onMore = { model.showMore(d.person.id) },
                        onImportant = { model.setImportant(d, it) },
                    )
                    PersonDialogs(dialog, d, model, onGone) { dialog = PersonDialog.NONE }
                }
            }
        }
    }
}

/** The stateless body of the person page. */
@Composable
fun PersonBody(
    d: PersonDetail,
    actions: LoopActions,
    onOpenItem: (String) -> Unit,
    selectedItemId: String?,
    onSplit: (itemId: String, name: String) -> Unit,
    onMore: () -> Unit,
    onImportant: ((Boolean) -> Unit)? = null,
    now: Long = Format.clock.millis(),
) {
    val resources = LocalResources.current
    val s = d.summary
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        // who, how often they come up, when you were last in touch
        Row(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Initial(d.person.name, size = 56)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(d.person.name, style = MaterialTheme.typography.headlineSmall)
                val memories = pluralStringResource(R.plurals.people_memories, s.mentions, s.mentions)
                val calls = if (s.calls > 0) pluralStringResource(R.plurals.person_calls, s.calls, s.calls) else null
                Text(listOfNotNull(memories, calls).joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(pluralStringResource(R.plurals.person_recent, s.recent, s.recent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    s.lastContact?.let { stringResource(R.string.person_last_contact, Format.dayHeading(resources, Format.day(it))) } ?: stringResource(R.string.person_never_contact),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // "What matters" (part 6): first on For you and in open loops
        if (onImportant != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).toggleable(value = d.important, role = Role.Switch, onValueChange = onImportant)
                    .padding(horizontal = Spacing.m),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.person_important), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.person_important_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = d.important, onCheckedChange = null)
            }
        }
        val aliases = d.person.aliases.filter { !it.equals(d.person.name, ignoreCase = true) }
        if (aliases.isNotEmpty()) {
            Text(stringResource(R.string.person_also, aliases.joinToString(", ")), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // what is open between you, both ways
        SectionHeader(stringResource(R.string.person_open_with, d.person.name))
        if (d.iOwe.isEmpty() && d.theyOwe.isEmpty()) {
            Text(stringResource(R.string.person_nothing_open), Modifier.padding(horizontal = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Loops(stringResource(R.string.person_you_owe), d.iOwe, actions, onOpenItem, now)
        Loops(stringResource(R.string.person_they_owe_you), d.theyOwe, actions, onOpenItem, now)

        // every memory and call with them, newest first
        SectionHeader(stringResource(R.string.person_recent_heading))
        if (d.items.isEmpty()) Text(stringResource(R.string.person_no_memories), Modifier.padding(horizontal = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.items.forEach { TimelineRow(it, d.person.name, it.id == selectedItemId, onOpenItem, onSplit) }
        if (d.hasMore) {
            OutlinedButton(onClick = onMore, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.person_show_more))
            }
        }
    }
}

@Composable
private fun Loops(title: String, loops: List<OpenLoop>, actions: LoopActions, onOpenItem: (String) -> Unit, now: Long) {
    if (loops.isEmpty()) return
    Text(title, Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        loops.forEach { LoopRow(it, actions, onOpenItem, now = now, withPerson = false) }
    }
}

/** One memory with them. Its menu moves it to someone else when it was never about them; a call keeps the name the phone gave it. */
@Composable
private fun TimelineRow(item: Item, personName: String, selected: Boolean, onOpenItem: (String) -> Unit, onSplit: (String, String) -> Unit) {
    var menu by remember(item.id) { mutableStateOf(false) }
    var asking by rememberSaveable(item.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ItemRow(item, onClick = { onOpenItem(item.id) }, modifier = Modifier.weight(1f), selected = selected, trailing = Format.ago(item.createdAt))
        if (!LocalOnly.isLocalOnly(item)) Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.person_item_more)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.person_split)) }, onClick = { menu = false; asking = true })
            }
        }
    }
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
        PersonDialog.NOT_PERSON -> ConfirmDialog(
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
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.person_merge_title, d.person.name)) },
        text = {
            if (others.isEmpty()) Text(stringResource(R.string.person_merge_none))
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.person_merge_body), Modifier.padding(bottom = Spacing.s))
                for (o in others) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).clickable(role = Role.RadioButton) { target = o.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = target == o.id, onClick = null)
                        Text(o.name, Modifier.padding(start = Spacing.s))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { val t = target; if (t != null) { close(); model.merge(keep = t, drop = d.person.id, then = onGone) } }, enabled = target != null, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.person_merge_confirm))
            }
        },
        dismissButton = { TextButton(onClick = close, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ForgetPersonDialog(d: PersonDetail, model: PeopleModel, onGone: () -> Unit, close: () -> Unit) {
    var withItems by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.person_forget_title, d.person.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.person_forget_body))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).clickable(role = Role.Checkbox) { withItems = !withItems },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = withItems, onCheckedChange = null)
                    Text(pluralStringResource(R.plurals.person_forget_items, d.summary.mentions, d.summary.mentions), Modifier.padding(start = Spacing.s))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { close(); model.forget(d.person.id, withItems, onGone) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.action_forget), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = close, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}
