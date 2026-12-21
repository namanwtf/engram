package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.size
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.ui.common.AttachmentPicture
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.common.firstLink
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.theme.NoteTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

// What each type of note adds to the Note screen (D431). A call and a stay are rows of the facts table ([NoteFacts]); a voice note and
// a document use the table as it is. Nothing here writes, reaches the network or calls an AI: an address opens in the app for links
// (ACTION_VIEW, OriginAccess), as a way back does (D426).

/** A link note as a card (D431): the address, its host, the note's title, and the way back it opens. */
data class NoteLinkCard(val url: String, val host: String, val title: String, val origin: Origin)

object NoteLinkCards {
    /**
     * The card of a link note: its way back when that is a web address it can open and may offer ([OriginRules.offerable]: never one
     * read off a screen, on a sensitive note); else, for a note that is not sensitive, the first address in its words. Null for any
     * other note, for one with no address Engram opens, and for a way back it may no longer open.
     */
    fun of(d: ItemDetail): NoteLinkCard? {
        val item = d.item
        if (item.type != NoteType.LINK || LocalOnly.isLocalOnly(item)) return null
        val o = OriginRules.offerable(item, d.origin)
        val origin = when {
            o != null && o.kind == OriginKind.WEB -> o.takeIf { OriginRules.isWeb(it.url) && d.originState != OriginState.UNREACHABLE && d.originState != OriginState.GONE }
            item.sensitivity == Sensitivity.SENSITIVE -> null
            else -> item.firstLink()?.let { Origin(item.id, OriginKind.WEB, url = it, at = item.createdAt) }
        } ?: return null
        val url = origin.url ?: return null
        val host = NoteFacts.hostOf(url) ?: return null
        return NoteLinkCard(url, host, item.displayTitle(), origin)
    }
}

/** A web address read in the note's picture (D431), and the way back that opens it (read off the screen). */
data class PictureLink(val url: String, val host: String, val origin: Origin)

object NotePictureLinks {
    /** At most this many. */
    const val MAX = 5

    /**
     * The web addresses the note's picture shows (its read text), each once, in the order they come, at most [MAX]; not the one its
     * way back already opens. Each is read off the screen, so none on a sensitive note ([OriginRules.offerable]): an address on a
     * sign-in or a bank's screen may carry a token. None for a call or a stay.
     */
    fun of(d: ItemDetail): List<PictureLink> {
        val item = d.item
        if (LocalOnly.isLocalOnly(item)) return emptyList()
        val read = item.recognized.joinToString("\n") { it.text }
        if (read.isBlank()) return emptyList()
        val back = d.origin?.takeIf { it.kind == OriginKind.WEB }?.url
        return OriginRules.webAddresses(read, MAX + 1).filter { it != back }.mapNotNull { u ->
            val host = NoteFacts.hostOf(u) ?: return@mapNotNull null
            OriginRules.offerable(item, Origin(item.id, OriginKind.WEB, url = u, at = item.createdAt, how = OriginHow.SCREEN))?.let { PictureLink(u, host, it) }
        }.take(MAX)
    }
}

/**
 * The note's picture (D431), at most [NoteTokens.PictureMaxHeight] high (its top shown), so the title, the facts and the summary stay
 * in sight; a tap shows the whole picture, another makes it small again.
 */
@Composable
fun NotePicture(itemId: String, attachmentId: String) {
    var whole by rememberSaveable(itemId) { mutableStateOf(false) }
    AttachmentPicture(
        attachmentId, maxPx = 1600, contentDescription = stringResource(R.string.item_picture), scale = ContentScale.FillWidth,
        alignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxWidth()
            .then(if (whole) Modifier.heightIn(min = NoteTokens.PictureMinHeight) else Modifier.heightIn(min = NoteTokens.PictureMinHeight, max = NoteTokens.PictureMaxHeight))
            .clip(RoundedCornerShape(NoteTokens.PictureRadius))
            .clickable(role = Role.Button, onClickLabel = stringResource(if (whole) R.string.note_picture_less else R.string.note_picture_whole)) { whole = !whole },
    )
}

/** A link note's card (D431): the site, the title, the address; a tap opens it in the app for links. */
@Composable
fun NoteLinkCardBlock(card: NoteLinkCard, app: String?, onOpen: (Origin) -> Unit) {
    NoteBlock(
        Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.note_origin_open)) { onOpen(card.origin) },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NoteTokens.IconGap)) {
            AvatarIcon(Icons.Outlined.Language)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NoteTokens.LabelGap / 2)) {
                Text(card.host, fontSize = NoteTokens.LabelSize, color = NoteTokens.accent, fontWeight = FontWeight.Medium)
                Text(card.title, fontSize = NoteTokens.SubSize, lineHeight = NoteTokens.SubLine, color = NoteTokens.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(card.url, fontSize = NoteTokens.LabelSize, color = NoteTokens.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // what opening it does, as the way back says it (D426): Engram has no internet to check the page from here
                Text(
                    stringResource(R.string.note_origin_web, card.host) + (app?.takeIf { it.isNotBlank() }?.let { "\n" + stringResource(R.string.note_origin_from_app, it) } ?: ""),
                    fontSize = NoteTokens.LabelSize, color = NoteTokens.muted,
                )
            }
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = NoteTokens.accent, modifier = Modifier.size(NoteTokens.CalloutIcon))
        }
    }
}

/** The web addresses the picture shows (D431), each a row that opens it in the app for links. Nothing when there is none. */
@Composable
fun NotePictureLinksBlock(links: List<PictureLink>, onOpen: (Origin) -> Unit) {
    if (links.isEmpty()) return
    NoteBlock {
        BlockLabel(stringResource(R.string.note_picture_links), icon = null)
        Column(verticalArrangement = Arrangement.spacedBy(NoteTokens.ListRowGap)) {
            for (l in links) {
                ListRow(
                    mark = { AvatarIcon(Icons.Outlined.Language) }, title = l.host, line = l.url,
                    clickLabel = stringResource(R.string.note_picture_link_open, l.host),
                ) { onOpen(l.origin) }
            }
        }
    }
}
