package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * One capture as a tile of the two-column staggered grid (D202), the way the Captures tab shows them: a picture fills the top of the
 * tile when the capture has one; a note shows its own words on white; a link shows the site as a small pill; a voice note its length.
 * Under it, small and grey, what kind of thing it is and when. The whole tile is one tap target, read as one by TalkBack. [selected]:
 * it is open beside the list (an accent ring).
 */
@Composable
fun CaptureTile(item: Item, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    val kind = stringResource(item.kind.labelRes())
    // a call or a stay is said from what was kept, in the phone's language (D140, D141)
    val local = localTitle(item)
    val title = local ?: item.displayTitle().ifEmpty { kind }
    val summary = if (local != null) "" else item.displaySummary()
    val picture = item.previewId()
    val shape = RoundedCornerShape(BlockDefaults.TileRadius)
    val ring = if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, shape) else Modifier
    Card(modifier.fillMaxWidth().then(ring), cornerRadius = BlockDefaults.TileRadius) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}) {
            if (picture != null) {
                AttachmentPicture(
                    picture, maxPx = 480, contentDescription = null,
                    // edge to edge: only the tile's own top corners round it
                    modifier = Modifier.fillMaxWidth().aspectRatio(if (item.kind == ItemKind.SCREENSHOT) 0.8f else 1.1f)
                        .clip(RoundedCornerShape(topStart = BlockDefaults.TileRadius, topEnd = BlockDefaults.TileRadius)),
                )
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    title, fontSize = 15.sp, fontWeight = if (picture == null) FontWeight.Medium else null,
                    maxLines = if (picture == null) 4 else 2, overflow = TextOverflow.Ellipsis,
                )
                if (summary.isNotBlank()) {
                    Text(
                        summary, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        maxLines = if (picture == null) 6 else 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                item.firstLink()?.let { url -> siteOf(url)?.let { PillChip(it, icon = Icons.Outlined.Link) } }
                item.voiceSeconds()?.let { s -> PillChip(stringResource(R.string.feed_voice_length, s / 60, s % 60), icon = Icons.Outlined.Mic) }
                val byAtom = item.summaryByAtom()
                val meta = listOf(kind, Format.time(item.createdAt))
                val spoken = (meta + listOfNotNull(if (byAtom) stringResource(R.string.tile_by_atom_spoken) else null)).joinToString(", ")
                Text(
                    (meta + listOfNotNull(if (byAtom) stringResource(R.string.tile_by_atom) else null)).joinToString(" · "), fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (byAtom) Modifier.semantics { contentDescription = spoken } else Modifier,
                )
            }
        }
    }
}

/** "example.com" from a web address, without "www."; null when there is no host. */
fun siteOf(url: String): String? =
    runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }
