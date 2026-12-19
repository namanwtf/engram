package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class PersonDialog { NONE, SOMEONE_ELSE, NOT_PERSON, FORGET }

/**
 * Who and what this item is connected to, how sure Engram is, and where the connection came from. A wrong one can be cut. A person's
 * row searches for their name ([onSearch], D340), and its "more" button holds what their page offered (D341): this capture is about
 * someone else, they are not a person, or forget them.
 */
@Composable
fun LinksSection(d: ItemDetail, model: ItemActions, onSearch: (String) -> Unit) {
    val links = d.links.filter { it.link.userState != UserState.REJECTED && it.targetName != null }
    if (links.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        WhyHeading(stringResource(R.string.links_title))
        for (v in links) LinkRow(v, d, model, onSearch)
    }
}

@Composable
private fun LinkRow(v: LinkView, d: ItemDetail, model: ItemActions, onSearch: (String) -> Unit) {
    val name = v.targetName ?: ""
    val personId = v.targetEntityId?.takeIf { v.targetType == EntityType.PERSON }
    var dialog by rememberSaveable(v.link.id) { mutableStateOf(PersonDialog.NONE) }
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (personId != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.links_search, name)) { onSearch(name) }
                else Modifier,
            )
            .heightIn(min = Spacing.minTouch)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.links_mentions, name), fontSize = 16.sp)
            Text(
                stringResource(R.string.links_detail, Format.percent(v.link.confidence), stringResource(howRes(v.link.how))),
                fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        PageIconButton(
            Icons.Outlined.LinkOff, stringResource(R.string.links_remove, name), onClick = { model.rejectLink(v.link) },
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (personId != null) {
            // a call keeps the name the phone gave it: it is never about someone else
            val entries = listOfNotNull(
                if (LocalOnly.isLocalOnly(d.item)) null
                else RowMenuEntry(stringResource(R.string.person_split), Icons.Outlined.CallSplit) { dialog = PersonDialog.SOMEONE_ELSE },
                RowMenuEntry(stringResource(R.string.person_not_person), Icons.Outlined.PersonOff) { dialog = PersonDialog.NOT_PERSON },
                RowMenuEntry(stringResource(R.string.person_forget), Icons.Outlined.DeleteOutline, destructive = true) { dialog = PersonDialog.FORGET },
            )
            RowMoreMenu(stringResource(R.string.links_person_more, name), entries)
        }
    }
    if (personId == null) return
    val close = { dialog = PersonDialog.NONE }
    when (dialog) {
        PersonDialog.NONE -> Unit
        PersonDialog.SOMEONE_ELSE -> TextInputDialog(
            title = stringResource(R.string.person_split_title), label = stringResource(R.string.person_split_label), initial = "",
            onSave = { close(); if (it.isNotBlank() && !it.trim().equals(name, ignoreCase = true)) model.personIsSomeoneElse(personId, d.item.id, it) },
            onDismiss = close,
        )
        PersonDialog.NOT_PERSON -> CalmConfirmDialog(
            title = stringResource(R.string.person_not_person_title, name), text = stringResource(R.string.person_not_person_body),
            confirmLabel = stringResource(R.string.action_remove), destructive = true,
            onConfirm = { close(); model.notAPerson(personId) }, onDismiss = close,
        )
        PersonDialog.FORGET -> {
            var withItems by remember { mutableStateOf(false) }
            // the number the switch forgets, as the forget will count it (D341); the switch shows once it is known, and not for none
            val captures by produceState<Int?>(null, personId) { value = model.capturesOf(personId) }
            CalmDialog(
                stringResource(R.string.person_forget_title, name), close,
                buttons = dialogButtons(stringResource(R.string.action_forget), onConfirm = { close(); model.forgetPerson(personId, withItems) }, onCancel = close, destructive = true),
            ) {
                DialogText(stringResource(R.string.person_forget_body))
                val n = captures
                if (n != null && n > 0) GroupCard(Modifier.padding(vertical = 4.dp)) {
                    SwitchRow(title = pluralStringResource(R.plurals.person_forget_items, n, n), checked = withItems, onCheckedChange = { withItems = it })
                }
            }
        }
    }
}

private fun howRes(how: String): Int = if (how.startsWith("extractor:")) R.string.links_how_auto else R.string.links_how_you
