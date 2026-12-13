package io.github.namanwtf.engram.ui.matters

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.Goal
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.matters.Matters
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.EffectRow
import io.github.namanwtf.engram.ui.state.MattersModel
import io.github.namanwtf.engram.ui.state.kindRes
import io.github.namanwtf.engram.ui.state.MattersState
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneOffset

/** Settings > What matters to me (D170 to D174). */
@Composable
fun MattersScreen(model: MattersModel, onBack: (() -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    ScreenFrame(title = stringResource(R.string.settings_matters), onBack = onBack) {
        MattersContent(state, model)
    }
}

/** Which dialog is open: a person to add (important, or personal), a goal to add or change. */
private sealed interface Open {
    data object ImportantPerson : Open
    data object PersonalPerson : Open
    data class GoalEdit(val id: String?) : Open
}

@Composable
private fun MattersContent(state: MattersState, model: MattersModel) {
    var open by rememberSaveable(stateSaver = openSaver) { mutableStateOf<Open?>(null) }
    ReadableBox {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
            if (state.failed) {
                EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.error_load_title), stringResource(R.string.error_load_body))
                TextButton(onClick = model::retry, Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
                return@Column
            }
            Body(stringResource(R.string.matters_intro))

            // important people
            SectionHeader(stringResource(R.string.matters_people))
            Body(stringResource(R.string.matters_people_body))
            if (state.loaded && state.people.isEmpty()) Quiet(stringResource(R.string.matters_people_empty))
            for (p in state.people) {
                ListRow(p.name) {
                    IconButton(onClick = { model.removePerson(p.id) }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_person_remove, p.name)) }
                }
            }
            if (state.people.size < Matters.MAX_PEOPLE) AddButton(stringResource(R.string.matters_people_add)) { open = Open.ImportantPerson }

            // goals and themes
            SectionHeader(stringResource(R.string.matters_goals))
            Body(stringResource(R.string.matters_goals_body))
            if (state.loaded && state.goals.isEmpty()) Quiet(stringResource(R.string.matters_goals_empty))
            for (g in state.goals) GoalRow(g, onEdit = { open = Open.GoalEdit(g.id) }, onRemove = { model.removeGoal(g.id) })
            if (state.goals.size < Matters.MAX_GOALS) AddButton(stringResource(R.string.matters_goal_add)) { open = Open.GoalEdit(null) }

            // work and personal
            SectionHeader(stringResource(R.string.matters_labels))
            Body(stringResource(R.string.matters_labels_body))
            SubHeader(stringResource(R.string.matters_labels_apps))
            if (state.loaded && state.apps.isEmpty()) Quiet(stringResource(R.string.matters_labels_apps_empty))
            for (a in state.apps) LabelRow(a.name, a.label) { model.setAppLabel(a.pkg, it) }
            SubHeader(stringResource(R.string.matters_labels_people))
            Body(stringResource(R.string.matters_labels_people_body))
            for (p in state.labelledPeople) {
                ListRow(p.name) {
                    IconButton(onClick = { model.setPersonLabel(p.name, p.entityId, null) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_labels_people_remove, p.name))
                    }
                }
            }
            AddButton(stringResource(R.string.matters_labels_people_add)) { open = Open.PersonalPerson }

            // what the taps taught, each with Undo
            SectionHeader(stringResource(R.string.matters_learned))
            Body(stringResource(R.string.matters_learned_body))
            if (state.loaded && state.effects.isEmpty()) Quiet(stringResource(R.string.matters_learned_empty))
            for (e in state.effects) EffectLine(e) { model.undo(e) }

            // what "Not important" took off For you, each with Undo (D173)
            SectionHeader(stringResource(R.string.matters_hidden))
            Body(stringResource(R.string.matters_hidden_body))
            if (state.loaded && state.hidden.isEmpty()) Quiet(stringResource(R.string.matters_hidden_empty))
            for (h in state.hidden) {
                ListRow(h.title, stringResource(kindRes(h.shown))) {
                    TextButton(onClick = { model.unhide(h) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                        val label = stringResource(R.string.matters_hidden_undo, h.title)
                        Text(stringResource(R.string.action_undo), Modifier.semantics { contentDescription = label })
                    }
                }
            }
        }
    }
    when (val o = open) {
        Open.ImportantPerson -> PersonPicker(stringResource(R.string.matters_person_pick_title), state.known, onDismiss = { open = null }) { name, id ->
            open = null; model.addPerson(name, id)
        }
        Open.PersonalPerson -> PersonPicker(stringResource(R.string.matters_person_label_title), state.known, onDismiss = { open = null }) { name, id ->
            open = null; model.setPersonLabel(name, id, Label.PERSONAL)
        }
        is Open.GoalEdit -> {
            val goal = o.id?.let { id -> state.goals.firstOrNull { it.id == id } }
            GoalDialog(goal, onDismiss = { open = null }) { text, endsAt ->
                open = null
                if (goal == null) model.addGoal(text, endsAt) else model.updateGoal(goal.id, text, endsAt)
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

@Composable
private fun Body(text: String) {
    Text(text, Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Quiet(text: String) {
    Text(text, Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun SubHeader(text: String) {
    Text(text, Modifier.padding(start = Spacing.m, end = Spacing.m, top = Spacing.s), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun AddButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = Spacing.s).heightIn(min = Spacing.minTouch)) { Text(label) }
}

@Composable
private fun ListRow(title: String, sub: String? = null, end: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Spacing.m, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        end()
    }
}

@Composable
private fun GoalRow(g: Goal, onEdit: () -> Unit, onRemove: () -> Unit) {
    val resources = LocalResources.current
    val sub = g.endsAt?.let { end ->
        val day = Format.dayHeading(resources, Format.day(end))
        if (g.activeAt(System.currentTimeMillis())) stringResource(R.string.matters_goal_until, day) else stringResource(R.string.matters_goal_ended, day)
    }
    ListRow(g.text, sub) {
        IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.matters_goal_edit, g.text)) }
        IconButton(onClick = onRemove) { Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.matters_goal_remove, g.text)) }
    }
}

/** Personal or work; nothing set reads as personal (D174). */
@Composable
private fun LabelRow(name: String, label: Label?, onLabel: (Label) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Spacing.m, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        val options = listOf(Label.PERSONAL to R.string.matters_label_personal, Label.WORK to R.string.matters_label_work)
        SingleChoiceSegmentedButtonRow {
            options.forEachIndexed { i, (l, res) ->
                // the button says whose label it is, so a screen reader does not hear a row of bare "Work" and "Personal"
                val said = stringResource(if (l == Label.WORK) R.string.matters_label_work_for else R.string.matters_label_personal_for, name)
                SegmentedButton(
                    selected = (label ?: Label.PERSONAL) == l,
                    onClick = { if (label != l) onLabel(l) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = said },
                ) { Text(stringResource(res)) }
            }
        }
    }
}

@Composable
private fun EffectLine(e: EffectRow, onUndo: () -> Unit) {
    val text = if (e.effect.net < 0) pluralStringResource(R.plurals.matters_effect_less, e.effect.less, e.effect.less, e.subject)
    else pluralStringResource(R.plurals.matters_effect_more, e.effect.more, e.effect.more, e.subject)
    ListRow(text) {
        TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
            val label = stringResource(R.string.matters_learned_undo, text)
            Text(stringResource(R.string.action_undo), Modifier.semantics { contentDescription = label })
        }
    }
}

/** A person Engram knows (most mentioned first, narrowed by what is typed), or the name as typed. */
@Composable
private fun PersonPicker(title: String, known: List<Entity>, onDismiss: () -> Unit, onPick: (String, String?) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val q = typed.trim()
    val shown = (if (q.isEmpty()) known else known.filter { it.name.contains(q, ignoreCase = true) }).take(PICKER_ROWS)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(typed, { typed = it.take(Matters.MAX_NAME_CHARS) }, singleLine = true, label = { Text(stringResource(R.string.matters_person_name)) }, modifier = Modifier.fillMaxWidth())
                if (shown.isNotEmpty()) {
                    Text(stringResource(R.string.matters_person_known), style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        for (e in shown) {
                            Text(
                                e.name,
                                Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).clickable(role = Role.Button) { onPick(e.name, e.id) }.padding(vertical = Spacing.s),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                } else if (q.isNotEmpty()) {
                    Text(stringResource(R.string.matters_person_none_known), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(q, null) }, enabled = q.isNotEmpty(), modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(if (q.isEmpty()) stringResource(R.string.matters_people_add) else stringResource(R.string.matters_person_add_typed, q))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A goal's words and an optional end date (the end of that day, on this phone's clock). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalDialog(goal: Goal?, onDismiss: () -> Unit, onSave: (String, Long?) -> Unit) {
    val resources = LocalResources.current
    var text by rememberSaveable { mutableStateOf(goal?.text.orEmpty()) }
    var endsAt by rememberSaveable { mutableStateOf(goal?.endsAt) }
    var picking by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (goal == null) R.string.matters_goal_add_title else R.string.matters_goal_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(text, { text = it.take(Matters.MAX_GOAL_CHARS) }, singleLine = true, label = { Text(stringResource(R.string.matters_goal_text)) }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { picking = true }, modifier = Modifier.weight(1f).heightIn(min = Spacing.minTouch)) {
                        Icon(Icons.Outlined.Event, contentDescription = null)
                        Text(
                            endsAt?.let { stringResource(R.string.matters_goal_end_label, Format.dayHeading(resources, Format.day(it))) } ?: stringResource(R.string.matters_goal_pick_end),
                            Modifier.padding(start = Spacing.s),
                        )
                    }
                    if (endsAt != null) IconButton(onClick = { endsAt = null }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.matters_goal_clear_end)) }
                }
                if (endsAt == null) Text(stringResource(R.string.matters_goal_no_end), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text, endsAt) }, enabled = text.isNotBlank(), modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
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
                }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_done)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(picker) }
    }
}

/** The last millisecond of the picked day (a UTC midnight from the picker), on this phone's clock. */
internal fun endOfDay(utcMidnight: Long): Long {
    val day = Instant.ofEpochMilli(utcMidnight).atZone(ZoneOffset.UTC).toLocalDate()
    return day.plusDays(1).atStartOfDay(Format.clock.zone).toInstant().toEpochMilli() - 1
}

private const val PICKER_ROWS = 50
