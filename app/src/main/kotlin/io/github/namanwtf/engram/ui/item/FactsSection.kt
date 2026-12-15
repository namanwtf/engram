package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.common.extractionKindRes
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The text Engram analysed: title, body and the text read from its pictures, joined as core's `analyze` reads it. */
private fun analysed(d: ItemDetail): String = AnalysedText.of(d.item)

private fun quote(d: ItemDetail, e: StoredExtraction): String? {
    val s = analysed(d)
    if (e.start < 0 || e.end > s.length || e.start >= e.end) return null
    return s.substring(e.start, e.end).trim().takeIf { it.isNotEmpty() }
}

/** What Engram found in the text, each with how sure it is and why. Every fact can be confirmed or removed; removed facts stay removed. */
@Composable
fun FactsSection(d: ItemDetail, model: ItemActions) {
    val live = d.extractions.filter { it.userState != UserState.REJECTED }
    val removed = d.extractions.filter { it.userState == UserState.REJECTED }
    var showRemoved by rememberSaveable { mutableStateOf(false) }
    if (live.isEmpty() && removed.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WhyHeading(stringResource(R.string.facts_title))
        if (live.isEmpty()) Text(stringResource(R.string.facts_none), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = 16.dp))
        for (e in live) FactCard(d, e, model)
        if (removed.isNotEmpty()) {
            QuietTextButton(
                if (showRemoved) stringResource(R.string.facts_hide_removed) else pluralStringResource(R.plurals.facts_show_removed, removed.size, removed.size),
                onClick = { showRemoved = !showRemoved }, modifier = Modifier.padding(horizontal = 4.dp),
            )
            if (showRemoved) for (e in removed) RemovedFact(e, model)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FactCard(d: ItemDetail, e: StoredExtraction, model: ItemActions) {
    val kindName = extractionKindRes(e.kind)?.let { stringResource(it) } ?: e.kind
    val entityLink = d.links.firstOrNull { it.link.extractionId == e.id && it.targetEntityId != null }
    var renaming by remember { mutableStateOf(false) }
    val quoted = quote(d, e)
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary

    SoftBox {
        Text(
            listOf(kindName, stringResource(R.string.facts_sure, Format.percent(e.confidence)), stringResource(e.userState.labelRes())).joinToString(" · "),
            fontSize = 13.sp, color = muted,
        )
        Text(e.value, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        e.epochMs?.let { Text(Format.dateTime(it), fontSize = 14.sp, color = muted) }
        Text(if (quoted != null) stringResource(R.string.facts_why_quote, quoted) else stringResource(R.string.facts_why_plain), fontSize = 13.sp, color = muted)
        FlowRow {
            if (e.userState == UserState.AUTO || e.userState == UserState.CORRECTED) QuietTextButton(stringResource(R.string.action_confirm), onClick = { model.confirmExtraction(e) })
            if (entityLink != null) QuietTextButton(stringResource(R.string.facts_correct_name), onClick = { renaming = true })
            QuietTextButton(stringResource(R.string.facts_wrong), onClick = { model.rejectExtraction(e, d.links, d.commitments) })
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
private fun RemovedFact(e: StoredExtraction, model: ItemActions) {
    val kindName = extractionKindRes(e.kind)?.let { stringResource(it) } ?: e.kind
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.fact_line, kindName, e.value), Modifier.weight(1f), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        QuietTextButton(stringResource(R.string.action_undo), onClick = { model.restoreExtraction(e) })
    }
}
