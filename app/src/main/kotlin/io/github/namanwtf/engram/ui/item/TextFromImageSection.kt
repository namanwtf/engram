package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.FoldRow
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * "Text from image" (D283), folded away in one white card: the text Engram read from the item's pictures, each reading copyable with
 * where it came from and how sure the reader was (the mean CTC confidence), and "Read text now" or "Read again". Folded, its row shows
 * the first words read. Reading happens while the phone charges, or now; never at capture. Nothing is said here about the reading
 * models: when pictures cannot be read on this phone and nothing was read, the fold is not shown at all (Settings says why). The card
 * follows the width it is given, so it reads the same folded (one pane) and unfolded (the detail pane).
 */
@Composable
fun TextFromImageSection(d: ItemDetail, model: ItemActions, openInitially: Boolean = false) {
    val hasPicture = d.item.attachments.any { it.kind == "image" }
    val ready = hasPicture && d.ocr is ModelPacks.OcrAvailability.Ready
    if (d.item.recognized.isEmpty() && !ready) return
    val reading by model.reading.collectAsStateWithLifecycle()
    val busy = d.item.id in reading
    var open by rememberSaveable(d.item.id) { mutableStateOf(openInitially) }
    val source = stringResource(if (d.item.kind == ItemKind.SCREENSHOT) R.string.ocr_source_screenshot else R.string.ocr_source_picture)
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val first = d.item.recognized.firstOrNull()?.text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }

    GroupCard {
        FoldRow(stringResource(R.string.ocr_title), open = open, onToggle = { open = !open }, line = if (open) null else first) {
            d.item.recognized.forEach { r ->
                RowDivider()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectionContainer { Text(r.text, fontSize = 16.sp) }
                    Text(stringResource(R.string.ocr_meta, source, Format.percent(r.confidence), Format.dateTime(r.createdAt)), fontSize = 13.sp, color = muted)
                }
            }
            if (!ready) return@FoldRow
            // waiting five days or more: said in words, with what to do (D191: every screenshot is read within a week)
            val since = d.ocrWaitingSince
            val late = since != null && Format.clock.millis() - since >= ScreenshotBacklog.OVERDUE_MS
            val note = when {
                d.item.recognized.isNotEmpty() -> null
                late && since != null -> stringResource(R.string.shots_item_waiting, Format.dayHeading(LocalResources.current, Format.day(since)))
                d.ocrQueued -> stringResource(R.string.ocr_queued)
                else -> stringResource(R.string.ocr_none_yet)
            }
            RowDivider()
            if (note != null) {
                Text(note, fontSize = 14.sp, color = muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                RowDivider()
            }
            if (busy) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    InfiniteProgressIndicator(color = MiuixTheme.colorScheme.primary, size = 20.dp)
                    Text(stringResource(R.string.ocr_reading), fontSize = 16.sp)
                }
            } else {
                CardRow(
                    stringResource(if (d.item.recognized.isEmpty()) R.string.ocr_read_now else R.string.ocr_read_again),
                    onClick = { model.readTextNow(d.item.id) }, icon = Icons.Outlined.DocumentScanner, accent = true,
                )
            }
        }
    }
}
