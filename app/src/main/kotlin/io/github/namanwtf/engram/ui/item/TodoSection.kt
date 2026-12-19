package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.remind.ReminderBook
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.TaskRow
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemTodos
import java.time.ZoneId

/**
 * TO-DOS (D281): the person's own commitments of this capture, as the task rows of Home. The circle ticks one off (with Undo, as on
 * Home) or, once ticked, opens it again; a tap on the words gives it new words; its ⋯ has "Remind me" and "Delete". "+ Add a to-do"
 * writes one by hand. The card is always there, so a to-do can be added to any capture but a call or a stay (D284), which the page
 * never shows it on.
 */
@Composable
fun TodoSection(d: ItemDetail, actions: ItemActions) {
    val todos = ItemTodos.todos(d.commitments)
    val itemId = d.item.id
    var adding by rememberSaveable(itemId) { mutableStateOf(false) }
    var editing by rememberSaveable(itemId) { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable(itemId) { mutableStateOf<String?>(null) }
    var reminding by rememberSaveable(itemId) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(stringResource(R.string.item_todos))
        GroupCard {
            todos.forEachIndexed { i, t ->
                if (i > 0) RowDivider(start = 52.dp)
                TodoRow(t, actions, onEdit = { editing = t.id }, onRemind = { reminding = true }, onDelete = { deleting = t.id })
            }
            if (todos.isNotEmpty()) RowDivider()
            CardRow(stringResource(R.string.item_todo_add), onClick = { adding = true }, icon = Icons.Outlined.Add, accent = true)
        }
    }

    if (adding) {
        TextInputDialog(
            title = stringResource(R.string.item_todo_new_title), label = stringResource(R.string.item_todo_label), initial = "",
            onSave = { adding = false; actions.addTodo(itemId, it) }, onDismiss = { adding = false },
        )
    }
    todos.firstOrNull { it.id == editing }?.let { t ->
        TextInputDialog(
            title = stringResource(R.string.item_todo_edit_title), label = stringResource(R.string.item_todo_label), initial = t.what,
            onSave = { editing = null; actions.editTodo(t, it) }, onDismiss = { editing = null },
        )
    }
    todos.firstOrNull { it.id == deleting }?.let { t ->
        CalmConfirmDialog(
            title = stringResource(R.string.item_todo_delete_title),
            text = stringResource(if (ItemTodos.handWritten(t)) R.string.item_todo_delete_body else R.string.item_todo_not_one_body),
            confirmLabel = stringResource(R.string.item_todo_delete),
            destructive = true,
            onConfirm = { deleting = null; actions.deleteTodo(t) },
            onDismiss = { deleting = null },
        )
    }
    if (reminding) RemindDialog(d.item, actions, onDone = { reminding = false })
}

@Composable
private fun TodoRow(t: Commitment, actions: ItemActions, onEdit: () -> Unit, onRemind: () -> Unit, onDelete: () -> Unit) {
    val done = t.state == "done"
    val entries = buildList {
        if (!done) add(RowMenuEntry(stringResource(R.string.action_remind), Icons.Outlined.NotificationsNone, onClick = onRemind))
        add(RowMenuEntry(stringResource(R.string.item_todo_delete), Icons.Outlined.DeleteOutline, destructive = true, onClick = onDelete))
    }
    // Atom's to-do carries its mark (D395), as the summary it came with does; once the person edits it, it is theirs and loses it
    val due = t.dueAt?.let { stringResource(R.string.commitment_due, Format.dueFull(it, t.dueDayOnly)) }
    val byAtom = t.origin == CommitmentOrigin.ATOM
    TaskRow(
        title = t.what,
        line = if (byAtom) listOfNotNull(due, stringResource(R.string.tile_by_atom)).joinToString(" · ") else due,
        lineDescription = if (byAtom) listOfNotNull(due, stringResource(R.string.todo_by_atom_spoken)).joinToString(", ") else null,
        checked = done,
        onCheck = { if (done) actions.reopenTodo(t) else actions.tickTodo(t) },
        // ticked, the circle opens it again: TalkBack says so, not "Done"
        checkDescription = stringResource(R.string.task_check, stringResource(if (done) R.string.item_todo_reopen else R.string.action_done), t.what),
        onClick = onEdit,
        onClickLabel = stringResource(R.string.item_todo_edit_hint),
        trailing = { RowMoreMenu(stringResource(R.string.item_todo_more, t.what), entries) },
    )
}

/**
 * "Remind me" from a to-do's ⋯: the same three times as the page's "Remind me" pill. The reminder is the capture's (one per capture,
 * D104): its notification opens this page, where the to-do is.
 */
@Composable
internal fun RemindDialog(item: Item, actions: ItemActions, onDone: () -> Unit) {
    val resources = LocalResources.current
    val c = ReminderBook.choices(System.currentTimeMillis(), ZoneId.systemDefault())
    CalmDialog(
        title = stringResource(R.string.action_remind),
        onDismiss = onDone,
        buttons = listOf(DialogButton(stringResource(R.string.action_cancel), onDone)),
    ) {
        GroupCard {
            c.laterToday?.let { at ->
                CardRow(stringResource(R.string.remind_later_today, Format.time(at)), onClick = { onDone(); actions.remind(item, at) })
                RowDivider()
            }
            CardRow(stringResource(R.string.remind_tomorrow, Format.time(c.tomorrow)), onClick = { onDone(); actions.remind(item, c.tomorrow) })
            RowDivider()
            CardRow(stringResource(R.string.remind_next_week, Format.dayHeading(resources, Format.day(c.nextWeek))), onClick = { onDone(); actions.remind(item, c.nextWeek) })
        }
    }
}
