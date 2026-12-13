package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import androidx.compose.ui.platform.LocalResources
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.memoryText
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * The text Engram read from the item's pictures, each reading with where it came from and how sure the reader was (the mean CTC
 * confidence). Reading happens while the phone charges, or now with "Read text now"; never at capture. The column follows the width it
 * is given, so it reads the same folded (one pane) and unfolded (the detail pane).
 */
@Composable
fun TextFromImageSection(d: ItemDetail, model: ItemActions) {
    val hasPicture = d.item.attachments.any { it.kind == "image" }
    if (!hasPicture && d.item.recognized.isEmpty()) return
    val reading by model.reading.collectAsStateWithLifecycle()
    val busy = d.item.id in reading
    val source = stringResource(if (d.item.kind == ItemKind.SCREENSHOT) R.string.ocr_source_screenshot else R.string.ocr_source_picture)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionHeader(stringResource(R.string.ocr_title))
        for (r in d.item.recognized) {
            OutlinedCard(Modifier.padding(horizontal = Spacing.m).fillMaxWidth()) {
                Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    SelectionContainer { Text(r.text, style = MaterialTheme.typography.bodyLarge) }
                    Text(
                        stringResource(R.string.ocr_meta, source, Format.percent(r.confidence), Format.dateTime(r.createdAt)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (!hasPicture) return@Column
        // waiting five days or more: said in words, with what to do (D191: every screenshot is read within a week)
        val since = d.ocrWaitingSince
        val late = since != null && Format.clock.millis() - since >= ScreenshotBacklog.OVERDUE_MS
        val note = when (val a = d.ocr) {
            is ModelPacks.OcrAvailability.Ready -> when {
                d.item.recognized.isNotEmpty() -> null
                late && since != null -> stringResource(R.string.shots_item_waiting, Format.dayHeading(LocalResources.current, Format.day(since)))
                d.ocrQueued -> stringResource(R.string.ocr_queued)
                else -> stringResource(R.string.ocr_none_yet)
            }
            is ModelPacks.OcrAvailability.NeedsModels, null -> stringResource(R.string.ocr_needs_models)
            is ModelPacks.OcrAvailability.DeviceTooSmall -> stringResource(R.string.ocr_too_small, memoryText(a.needRamMb.toLong()))
            is ModelPacks.OcrAvailability.Mismatch -> stringResource(R.string.ocr_mismatch)
            is ModelPacks.OcrAvailability.Broken -> stringResource(R.string.ocr_broken)
        }
        if (note != null) Text(note, Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (d.ocr is ModelPacks.OcrAvailability.Ready) {
            if (busy) {
                Row(
                    Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.ocr_reading), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                OutlinedButton(
                    onClick = { model.readTextNow(d.item.id) },
                    modifier = Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch),
                ) { Text(stringResource(if (d.item.recognized.isEmpty()) R.string.ocr_read_now else R.string.ocr_read_again)) }
            }
        }
    }
}
