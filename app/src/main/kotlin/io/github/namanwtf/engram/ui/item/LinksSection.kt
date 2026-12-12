package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing

/** Who and what this item is connected to, how sure Engram is, and where the connection came from. A wrong one can be cut. */
@Composable
fun LinksSection(d: ItemDetail, model: ItemActions, onOpenPerson: (String) -> Unit) {
    val links = d.links.filter { it.link.userState != UserState.REJECTED && it.targetName != null }
    if (links.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SectionHeader(stringResource(R.string.links_title))
        for (v in links) {
            val isPerson = v.targetType == EntityType.PERSON && v.targetEntityId != null
            Row(
                Modifier.fillMaxWidth()
                    .then(if (isPerson) Modifier.clickable(role = Role.Button) { onOpenPerson(v.targetEntityId) } else Modifier)
                    .heightIn(min = Spacing.minTouch)
                    .padding(start = Spacing.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.links_mentions, v.targetName ?: ""), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.links_detail, Format.percent(v.link.confidence), stringResource(howRes(v.link.how))),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { model.rejectLink(v.link) }) {
                    Icon(Icons.Outlined.LinkOff, contentDescription = stringResource(R.string.links_remove, v.targetName ?: ""))
                }
            }
        }
    }
}

private fun howRes(how: String): Int = if (how.startsWith("extractor:")) R.string.links_how_auto else R.string.links_how_you
