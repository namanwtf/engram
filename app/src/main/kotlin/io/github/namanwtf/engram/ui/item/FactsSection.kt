package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.extractionKindRes
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The text Engram analysed: the title, a line break when both exist, then the body (core's `analyze` reads it this way). */
private fun analysed(d: ItemDetail): String =
    d.item.title + (if (d.item.title.isNotEmpty() && d.item.text.isNotEmpty()) "\n" else "") + d.item.text

private fun quote(d: ItemDetail, e: StoredExtraction): String? {
    val s = analysed(d)
    if (e.start < 0 || e.end > s.length || e.start >= e.end) return null
    return s.substring(e.start, e.end).trim().takeIf { it.isNotEmpty() }
}

/** What Engram found in the text, each with how sure it is and why. Every fact can be confirmed or removed; removed facts stay removed. */
@Composable
fun FactsSection(d: ItemDetail, model: ItemModel) {
    val live = d.extractions.filter { it.userState != UserState.REJECTED }
    val removed = d.extractions.filter { it.userState == UserState.REJECTED }
    var showRemoved by rememberSaveable { mutableStateOf(false) }
    if (live.isEmpty() && removed.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionHeader(stringResource(R.string.facts_title))
        if (live.isEmpty()) Text(stringResource(R.string.facts_none), Modifier.padding(horizontal = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (e in live) FactCard(d, e, model, Modifier.padding(horizontal = Spacing.m))
        if (removed.isNotEmpty()) {
            TextButton(onClick = { showRemoved = !showRemoved }, Modifier.padding(horizontal = Spacing.s)) {
                Text(if (showRemoved) stringResource(R.string.facts_hide_removed) else pluralStringResource(R.plurals.facts_show_removed, removed.size, removed.size))
            }
            if (showRemoved) for (e in removed) RemovedFact(e, model, Modifier.padding(horizontal = Spacing.m))
        }
    }
}

@Composable
private fun FactCard(d: ItemDetail, e: StoredExtraction, model: ItemModel, modifier: Modifier) {
    val kindName = extractionKindRes(e.kind)?.let { stringResource(it) } ?: e.kind
    val entityLink = d.links.firstOrNull { it.link.extractionId == e.id && it.targetEntityId != null }
    var renaming by remember { mutableStateOf(false) }
    val quoted = quote(d, e)

    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Text(kindName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.facts_sure, Format.percent(e.confidence)),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(e.userState.labelRes()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(e.value, style = MaterialTheme.typography.titleMedium)
            e.epochMs?.let { Text(Format.dateTime(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                if (quoted != null) stringResource(R.string.facts_why_quote, quoted) else stringResource(R.string.facts_why_plain),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (e.userState == UserState.AUTO || e.userState == UserState.CORRECTED) {
                    TextButton(onClick = { model.confirmExtraction(e) }, Modifier.heightIn(min = Spacing.minTouch)) {
                        Icon(Icons.Outlined.Check, contentDescription = null); Text(stringResource(R.string.action_confirm), Modifier.padding(start = Spacing.xs))
                    }
                }
                if (entityLink != null) {
                    TextButton(onClick = { renaming = true }, Modifier.heightIn(min = Spacing.minTouch)) {
                        Icon(Icons.Outlined.Edit, contentDescription = null); Text(stringResource(R.string.facts_correct_name), Modifier.padding(start = Spacing.xs))
                    }
                }
                TextButton(onClick = { model.rejectExtraction(e, d.links, d.commitments) }, Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(Icons.Outlined.Close, contentDescription = null); Text(stringResource(R.string.facts_wrong), Modifier.padding(start = Spacing.xs))
                }
            }
        }
    }
    if (renaming && entityLink?.targetEntityId != null) {
        TextInputDialog(
            title = stringResource(R.string.facts_correct_name),
            label = stringResource(R.string.facts_name_label),
            initial = entityLink.targetName ?: e.value,
            onSave = { model.renameEntity(entityLink.targetEntityId, it); renaming = false },
            onDismiss = { renaming = false },
        )
    }
}

@Composable
private fun RemovedFact(e: StoredExtraction, model: ItemModel, modifier: Modifier) {
    val kindName = extractionKindRes(e.kind)?.let { stringResource(it) } ?: e.kind
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.fact_line, kindName, e.value), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { model.restoreExtraction(e) }, Modifier.heightIn(min = Spacing.minTouch)) {
            Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null); Text(stringResource(R.string.action_undo), Modifier.padding(start = Spacing.xs))
        }
    }
}
