package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.attachmentKindRes
import io.github.namanwtf.engram.ui.common.mimeLabelRes
import io.github.namanwtf.engram.ui.common.sizeText
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What was kept alongside the text: kind, type and size only. The files stay encrypted. */
@Composable
fun AttachmentsSection(item: Item) {
    if (item.attachments.isEmpty()) return
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WhyHeading(stringResource(R.string.attachments_title))
        for (a in item.attachments) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(22.dp), tint = muted)
                Column {
                    Text(stringResource(attachmentKindRes(a.kind)), fontSize = 16.sp)
                    Text(stringResource(R.string.attachment_detail, stringResource(mimeLabelRes(a.mime)), sizeText(a.size)), fontSize = 13.sp, color = muted)
                }
            }
        }
        Text(stringResource(R.string.attachments_note), fontSize = 13.sp, color = muted, modifier = Modifier.padding(horizontal = 16.dp))
    }
}
