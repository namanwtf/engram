package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * Under a screenshot's picture (D190, D193): "Image removed on <date>; text kept" once its full image went (the picture above is then
 * its small preview), or the "Keep this image" switch while the image is there, so it is never offered on "Old screenshots you may not
 * need". Nothing for other items: only the watcher's screenshots are ever offered (D194).
 */
@Composable
fun ScreenshotImageSection(d: ItemDetail, actions: ItemActions) {
    val item = d.item
    if (item.kind != ItemKind.SCREENSHOT || item.source != CaptureSource.SCREENSHOT) return
    val removedAt = d.image?.removedAt
    if (removedAt != null) {
        Text(
            stringResource(R.string.shots_image_removed, Format.dayHeading(LocalResources.current, Format.day(removedAt))),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.m),
        )
        return
    }
    if (item.attachments.none { it.kind == ShotFiles.IMAGE }) return
    val kept = d.image?.kept == true
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = kept, role = Role.Switch, onValueChange = { actions.keepImage(item.id, it) })
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.shots_keep_image), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.shots_keep_image_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = kept, onCheckedChange = null)
    }
}
