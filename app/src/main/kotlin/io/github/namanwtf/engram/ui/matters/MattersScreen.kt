package io.github.namanwtf.engram.ui.matters

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text as M3Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.Goal
import io.github.namanwtf.engram.core.matters.HiddenThing
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.matters.Matters
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.DialogButtons
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.DropdownRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupTitle
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SmallButton
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.EffectRow
import io.github.namanwtf.engram.ui.state.MattersModel
import io.github.namanwtf.engram.ui.state.MattersState
import io.github.namanwtf.engram.ui.state.PersonLabelRow
import io.github.namanwtf.engram.ui.state.kindRes
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneOffset
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What "What matters to me" can ask for; nothing by default. The app passes the model's. */
interface MattersActions {
    fun retry() {}
    fun addPerson(name: String, entityId: String?) {}
    fun removePerson(id: String) {}
    fun addGoal(text: String, endsAt: Long?) {}
    fun updateGoal(id: String, text: String, endsAt: Long?) {}
    fun removeGoal(id: String) {}
    fun setAppLabel(pkg: String, label: Label) {}
    fun setPersonLabel(name: String, entityId: String?, label: Label?) {}
    fun unmarkPersonal(p: PersonLabelRow) {}
    fun undo(e: EffectRow) {}
    fun unhide(h: HiddenThing) {}
}

/** Settings > What matters to me (D170 to D174), from the model. */
@Composable
fun MattersScreen(model: MattersModel, onBack: (() -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    val actions = remember(model) {
        object : MattersActions {
            override fun retry() = model.retry()
            override fun addPerson(name: String, entityId: String?) { model.addPerson(name, entityId) }
            override fun removePerson(id: String) { model.removePerson(id) }
            override fun addGoal(text: String, endsAt: Long?) { model.addGoal(text, endsAt) }
            override fun updateGoal(id: String, text: String, endsAt: Long?) { model.updateGoal(id, text, endsAt) }
            override fun removeGoal(id: String) { model.removeGoal(id) }
            override fun setAppLabel(pkg: String, label: Label) { model.setAppLabel(pkg, label) }
            override fun setPersonLabel(name: String, entityId: String?, label: Label?) { model.setPersonLabel(name, entityId, label) }
            override fun unmarkPersonal(p: PersonLabelRow) { model.unmarkPersonal(p) }
            override fun undo(e: EffectRow) = model.undo(e)
            override fun unhide(h: HiddenThing) = model.unhide(h)
        }
    }
    MattersContent(state, actions, onBack)
}

/** Which dialog is open: a person to add (important, or personal), a goal to add or change. */
private sealed interface Open {
    data object ImportantPerson : Open
    data object PersonalPerson : Open
    data class GoalEdit(val id: String?) : Open
}

/**
 * "What matters to me" in cards (D228): important people, goals, which apps and people are work or personal (a dropdown each), and
 * what the taps on For you taught and took off it, each with Undo.
 */
@Composable
fun MattersContent(state: MattersState, actions: MattersActions, onBack: (() -> Unit)?) {
    var open by rememberSaveable(stateSaver = openSaver) { mutableStateOf<Open?>(null) }
    val colors = MiuixTheme.colorScheme
    LargeTitlePage(title = stringResource(R.string.settings_matters), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        if (state.failed) return@LargeTitlePage
        item(key = "intro") { Footnote(stringResource(R.string.matters_intro), Modifier.padding(bottom = 4.dp)) }
        item(key = "people") {
            SettingsGroup(title = stringResource(R.string.matters_people), footer = stringResource(R.string.matters_people_body)) {
                if (state.loaded && state.people.isEmpty()) NoteRow(stringResource(R.string.matters_people_empty))
                for (p in state.people) {
                    ListRow(p.name, leading = { Monogram(p.name, 36.dp) }) {
                        IconButton(onClick = { actions.removePerson(p.id) }, modifier = Modifier.size(Spacing.minTouch)) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_person_remove, p.name), tint = colors.onSurfaceVariantSummary)
                        }
                    }
                }
                if (state.people.size < Matters.MAX_PEOPLE) ArrowRow(title = stringResource(R.string.matters_people_add), icon = Icons.Outlined.Add, onClick = { open = Open.ImportantPerson })
            }
        }
        item(key = "goals") {
            SettingsGroup(title = stringResource(R.string.matters_goals), footer = stringResource(R.string.matters_goals_body)) {
                if (state.loaded && state.goals.isEmpty()) NoteRow(stringResource(R.string.matters_goals_empty))
                for (g in state.goals) GoalRow(g, onEdit = { open = Open.GoalEdit(g.id) }, onRemove = { actions.removeGoal(g.id) })
                if (state.goals.size < Matters.MAX_GOALS) ArrowRow(title = stringResource(R.string.matters_goal_add), icon = Icons.Outlined.Add, onClick = { open = Open.GoalEdit(null) })
            }
        }
        item(key = "apps") {
            Column {
                GroupTitle(stringResource(R.string.matters_labels))
                Footnote(stringResource(R.string.matters_labels_body), Modifier.padding(bottom = 8.dp))
                SettingsGroup(title = stringResource(R.string.matters_labels_apps), first = true) {
                    if (state.loaded && state.apps.isEmpty()) NoteRow(stringResource(R.string.matters_labels_apps_empty))
                    for (a in state.apps) LabelRow(a.name, a.label) { actions.setAppLabel(a.pkg, it) }
                }
            }
        }
        item(key = "personal-people") {
            SettingsGroup(title = stringResource(R.string.matters_labels_people), footer = stringResource(R.string.matters_labels_people_body)) {
                for (p in state.labelledPeople) {
                    ListRow(p.name, leading = { Monogram(p.name, 36.dp) }) {
                        IconButton(onClick = { actions.unmarkPersonal(p) }, modifier = Modifier.size(Spacing.minTouch)) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_labels_people_remove, p.name), tint = colors.onSurfaceVariantSummary)
                        }
                    }
                }
                ArrowRow(title = stringResource(R.string.matters_labels_people_add), icon = Icons.Outlined.Add, onClick = { open = Open.PersonalPerson })
            }
        }
        item(key = "learned") {
            SettingsGroup(title = stringResource(R.string.matters_learned), footer = stringResource(R.string.matters_learned_body)) {
                if (state.loaded && state.effects.isEmpty()) NoteRow(stringResource(R.string.matters_learned_empty))
                for (e in state.effects) EffectLine(e) { actions.undo(e) }
            }
        }
        item(key = "hidden") {
            SettingsGroup(title = stringResource(R.string.matters_hidden), footer = stringResource(R.string.matters_hidden_body)) {
                if (state.loaded && state.hidden.isEmpty()) NoteRow(stringResource(R.string.matters_hidden_empty))
                for (h in state.hidden) {
                    ListRow(h.title, stringResource(kindRes(h.shown))) {
                        SmallButton(stringResource(R.string.action_undo), onClick = { actions.unhide(h) }, description = stringResource(R.string.matters_hidden_undo, h.title))
                    }
                }
            }
        }
    }
    when (val o = open) {
        Open.ImportantPerson -> PersonPicker(stringResource(R.string.matters_person_pick_title), state.known, onDismiss = { open = null }) { name, id ->
            open = null; actions.addPerson(name, id)
        }
        Open.PersonalPerson -> PersonPicker(stringResource(R.string.matters_person_label_title), state.known, onDismiss = { open = null }) { name, id ->
            open = null; actions.setPersonLabel(name, id, Label.PERSONAL)
        }
        is Open.GoalEdit -> {
            val goal = o.id?.let { id -> state.goals.firstOrNull { it.id == id } }
            GoalDialog(goal, onDismiss = { open = null }) { text, endsAt ->
                open = null
                if (goal == null) actions.addGoal(text, endsAt) else actions.updateGoal(goal.id, text, endsAt)
            }
        }
        null -> Unit
    }
}

private val openSaver = Saver<Open?, String>(
    save = { o ->
        when (o) {
            Open.ImportantPerson -> "p"
            Open.PersonalPerson -> "w"
            is Open.GoalEdit -> "g:" + o.id.orEmpty()
            null -> ""
        }
    },
    restore = { v ->
        when {
            v == "p" -> Open.ImportantPerson
            v == "w" -> Open.PersonalPerson
            v.startsWith("g:") -> Open.GoalEdit(v.removePrefix("g:").ifEmpty { null })
            else -> null
        }
    },
)

/** A row of a card: [title], an optional grey [sub], an optional [leading] mark, and its buttons ([end]). One TalkBack node for the words. */
@Composable
private fun ListRow(title: String, sub: String? = null, leading: (@Composable () -> Unit)? = null, end: @Composable () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, fontSize = 17.sp, color = colors.onSurface)
            if (sub != null) Text(sub, fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
        }
        end()
    }
}

@Composable
private fun GoalRow(g: Goal, onEdit: () -> Unit, onRemove: () -> Unit) {
    val resources = LocalResources.current
    val colors = MiuixTheme.colorScheme
    val sub = g.endsAt?.let { end ->
        val day = Format.dayHeading(resources, Format.day(end))
        if (g.activeAt(System.currentTimeMillis())) stringResource(R.string.matters_goal_until, day) else stringResource(R.string.matters_goal_ended, day)
    }
    ListRow(g.text, sub) {
        IconButton(onClick = onEdit, modifier = Modifier.size(Spacing.minTouch)) {
            Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.matters_goal_edit, g.text), tint = colors.onSurfaceVariantSummary)
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(Spacing.minTouch)) {
            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.matters_goal_remove, g.text), tint = colors.onSurfaceVariantSummary)
        }
    }
}

/** Personal or work, as a dropdown on the right; nothing set reads as personal (D174). */
@Composable
private fun LabelRow(name: String, label: Label?, onLabel: (Label) -> Unit) {
    val options = listOf(Label.PERSONAL, Label.WORK)
    DropdownRow(
        title = name,
        options = listOf(stringResource(R.string.matters_label_personal), stringResource(R.string.matters_label_work)),
        selected = options.indexOf(label ?: Label.PERSONAL),
        onSelect = { i -> val l = options[i]; if (label != l) onLabel(l) },
    )
}

@Composable
private fun EffectLine(e: EffectRow, onUndo: () -> Unit) {
    val text = if (e.effect.net < 0) pluralStringResource(R.plurals.matters_effect_less, e.effect.less, e.effect.less, e.subject)
    else pluralStringResource(R.plurals.matters_effect_more, e.effect.more, e.effect.more, e.subject)
    ListRow(text) {
        SmallButton(stringResource(R.string.action_undo), onClick = onUndo, description = stringResource(R.string.matters_learned_undo, text))
    }
}

/** A person Engram knows (most mentioned first, narrowed by what is typed), or the name as typed. */
@Composable
private fun PersonPicker(title: String, known: List<Entity>, onDismiss: () -> Unit, onPick: (String, String?) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val q = typed.trim()
    val shown = (if (q.isEmpty()) known else known.filter { it.name.contains(q, ignoreCase = true) }).take(PICKER_ROWS)
    CalmDialog(title = title, onDismiss = onDismiss) {
        CalmTextField(typed, { typed = it.take(Matters.MAX_NAME_CHARS) }, label = stringResource(R.string.matters_person_name), singleLine = true, onCard = false)
        if (shown.isNotEmpty()) {
            GroupTitle(stringResource(R.string.matters_person_known))
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(shown, key = { it.id }) { e -> ArrowRow(title = e.name, onClick = { onPick(e.name, e.id) }) }
            }
        } else if (q.isNotEmpty()) {
            DialogText(stringResource(R.string.matters_person_none_known))
        }
        DialogButtons(
            confirmLabel = if (q.isEmpty()) stringResource(R.string.matters_people_add) else stringResource(R.string.matters_person_add_typed, q),
            onConfirm = { onPick(q, null) }, onCancel = onDismiss, confirmEnabled = q.isNotEmpty(),
        )
    }
}

/** A goal's words and an optional end date (the end of that day, on this phone's clock). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalDialog(goal: Goal?, onDismiss: () -> Unit, onSave: (String, Long?) -> Unit) {
    val resources = LocalResources.current
    var text by rememberSaveable { mutableStateOf(goal?.text.orEmpty()) }
    var endsAt by rememberSaveable { mutableStateOf(goal?.endsAt) }
    var picking by rememberSaveable { mutableStateOf(false) }
    CalmDialog(title = stringResource(if (goal == null) R.string.matters_goal_add_title else R.string.matters_goal_edit_title), onDismiss = onDismiss) {
        CalmTextField(text, { text = it.take(Matters.MAX_GOAL_CHARS) }, label = stringResource(R.string.matters_goal_text), singleLine = true, onCard = false)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArrowRow(
                title = endsAt?.let { stringResource(R.string.matters_goal_end_label, Format.dayHeading(resources, Format.day(it))) } ?: stringResource(R.string.matters_goal_pick_end),
                icon = Icons.Outlined.Event, onClick = { picking = true }, modifier = Modifier.weight(1f),
            )
            if (endsAt != null) IconButton(onClick = { endsAt = null }, modifier = Modifier.size(Spacing.minTouch)) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_goal_clear_end), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        if (endsAt == null) DialogText(stringResource(R.string.matters_goal_no_end))
        DialogButtons(confirmLabel = stringResource(R.string.action_save), onConfirm = { onSave(text, endsAt) }, onCancel = onDismiss, confirmEnabled = text.isNotBlank())
    }
    if (picking) {
        // the picker speaks in UTC midnights; the goal ends at the end of that day here
        val initial = endsAt?.let { Format.day(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { endsAt = endOfDay(it) }
                    picking = false
                }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { M3Text(stringResource(R.string.action_done)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { M3Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(picker) }
    }
}

/** The last millisecond of the picked day (a UTC midnight from the picker), on this phone's clock. */
internal fun endOfDay(utcMidnight: Long): Long {
    val day = Instant.ofEpochMilli(utcMidnight).atZone(ZoneOffset.UTC).toLocalDate()
    return day.plusDays(1).atStartOfDay(Format.clock.zone).toInstant().toEpochMilli() - 1
}

private const val PICKER_ROWS = 50
