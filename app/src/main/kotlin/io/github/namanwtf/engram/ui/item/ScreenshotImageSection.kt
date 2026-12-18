package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.state.ItemDetail
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Whether "Keep this image" applies (D190, D194): a watcher's screenshot whose full image is still there. */
internal fun canKeepImage(d: ItemDetail): Boolean =
    d.item.kind == ItemKind.SCREENSHOT && d.item.source == CaptureSource.SCREENSHOT && d.image?.removedAt == null &&
        d.item.attachments.any { it.kind == ShotFiles.IMAGE }

/**
 * Under a screenshot's picture (D190, D193): "Image removed on <date>; text kept" once its full image went (the picture above is then
 * its small preview). "Keep this image" itself is in the page's ⋮ menu (D280). Nothing for other items.
 */
@Composable
fun ScreenshotImageSection(d: ItemDetail) {
    val item = d.item
    if (item.kind != ItemKind.SCREENSHOT || item.source != CaptureSource.SCREENSHOT) return
    val removedAt = d.image?.removedAt ?: return
    Text(
        stringResource(R.string.shots_image_removed, Format.dayHeading(LocalResources.current, Format.day(removedAt))),
        fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = 4.dp),
    )
}
