package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.theme.Spacing

/** What to call an item in a list: its title, or the first line of its text (the secret title when it holds a code, D411). */
fun Item.headline(): String = title.trim().ifEmpty { SecretWords.titleFrom(firstLine(), body()) }

private fun Item.firstLine(): String = body().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()

/** The item's own text, or the text read from its pictures when it has none (a screenshot is listed by what it says). */
private fun Item.body(): String = text.trim().ifEmpty { recognized.joinToString("\n") { it.text }.trim() }

/** The rest of the text after the headline, one line's worth; nothing when it would show a one-time or login code (D411). */
fun Item.preview(): String {
    val first = firstLine()
    val body = body().replace('\n', ' ')
    val rest = if (title.isBlank() && body.startsWith(first)) body.removePrefix(first).trim() else body
    return SecretWords.lineFrom(rest.take(160), body())
}

/** One memory in a list: kind icon, headline, a line of text, where it came from and when. */
@Composable
fun ItemRow(
    item: Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    selected: Boolean = false,
    trailing: String? = null,
) {
    val kind = stringResource(item.kind.labelRes())
    val source = stringResource(item.source.labelRes())
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = Spacing.m, vertical = Spacing.s)
            .heightIn(min = Spacing.minTouch),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(item.kind.icon(), contentDescription = kind, modifier = Modifier.padding(top = 2.dp).size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localTitle(item) ?: item.headline().ifEmpty { kind }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val line = supporting ?: item.preview()
            if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(source, trailing ?: Format.time(item.createdAt)).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
