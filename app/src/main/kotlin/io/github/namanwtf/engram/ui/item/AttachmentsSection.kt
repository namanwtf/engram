package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.attachmentKindRes
import io.github.namanwtf.engram.ui.common.mimeLabelRes
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.theme.Spacing

/** What was kept alongside the text: kind, type and size only. The files stay encrypted. */
@Composable
fun AttachmentsSection(item: Item) {
    if (item.attachments.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SectionHeader(stringResource(R.string.attachments_title))
        for (a in item.attachments) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs), horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text(stringResource(attachmentKindRes(a.kind)), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.attachment_detail, stringResource(mimeLabelRes(a.mime)), sizeText(a.size)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Text(stringResource(R.string.attachments_note), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
