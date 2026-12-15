package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** One action of a [RowMoreMenu]. [destructive]: written in red (forgetting). */
class RowMenuEntry(val label: String, val icon: ImageVector? = null, val destructive: Boolean = false, val onClick: () -> Unit)

/**
 * The "more" button of a row (open loops, a person's memories): one 48 dp button named [description] ("More options for Reply to
 * Riya"). It opens what the row does not say itself ([about]: why it is shown, where it came from, under [aboutTitle]) and the actions
 * that are not on the row ([entries]). The same shape as Home's "more" menu (D202), so a row reads the same everywhere.
 */
@Composable
fun RowMoreMenu(description: String, entries: List<RowMenuEntry>, modifier: Modifier = Modifier, aboutTitle: String? = null, about: List<String> = emptyList()) {
    if (entries.isEmpty() && about.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreHoriz, contentDescription = description, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            if (about.isNotEmpty()) {
                Column(Modifier.widthIn(max = 320.dp).padding(horizontal = Spacing.m, vertical = Spacing.s).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (aboutTitle != null) Text(aboutTitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    about.forEachIndexed { i, line ->
                        Text(line, style = MaterialTheme.typography.bodyMedium, color = if (i == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (entries.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
            }
            for (e in entries) {
                DropdownMenuItem(
                    text = { Text(e.label, color = if (e.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; e.onClick() },
                    leadingIcon = e.icon?.let { i -> { Icon(i, contentDescription = null) } },
                    modifier = Modifier.heightIn(min = Spacing.minTouch),
                )
            }
        }
    }
}
