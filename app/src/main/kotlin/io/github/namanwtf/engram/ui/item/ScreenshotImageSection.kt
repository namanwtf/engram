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
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.state.ItemDetail
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Under a screenshot's picture (D193): "Image removed on <date>; text kept" for an image removed before D415 took the removal offers
 * away (the picture above is then its small preview). Nothing for other items.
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
