package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * One capture as a calm row of a white card (D213): its picture as a small rounded square (or its kind's icon in a soft round badge),
 * its title, one grey line ([supporting], or its summary), and where it came from and when, small. Search results are drawn
 * with it. The whole row is one tap target, read as one by TalkBack; [selected]: it is open beside the list (pale blue).
 * [trailing]: a "more" button at the end. [withDate]: say the day too, not only the time (a search reaches back over many days).
 */
@Composable
fun CaptureRow(
    item: Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    supporting: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    withDate: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    val kind = stringResource(item.kind.labelRes())
    // a call or a stay is said from what was kept, in the phone's language (D140, D141)
    val local = localTitle(item)
    val title = local ?: item.displayTitle().ifEmpty { kind }
    val summary = secondLine(title, supporting ?: if (local != null) "" else item.displaySummary())
    Row(
        modifier.fillMaxWidth().background(if (selected) colors.tertiaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}
                .heightIn(min = 72.dp).padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val picture = item.previewId()
            if (picture != null) {
                AttachmentPicture(picture, maxPx = 192, contentDescription = null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
            } else {
                Box(Modifier.size(44.dp).clip(CircleShape).background(colors.secondaryVariant), contentAlignment = Alignment.Center) {
                    Icon(item.kind.icon(), contentDescription = kind, tint = colors.onSurfaceSecondary, modifier = Modifier.size(22.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summary.isNotBlank()) Text(summary, fontSize = 14.sp, color = colors.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val seconds = item.voiceSeconds()
                // the grey line is Atom's summary (D390): said with a small mark
                val byAtom = supporting == null && local == null && summary.isNotBlank() && item.summaryByAtom()
                val meta = listOfNotNull(
                    stringResource(item.source.labelRes()),
                    seconds?.let { stringResource(R.string.feed_voice_length, it / 60, it % 60) },
                    if (withDate) Format.dateTime(item.createdAt) else Format.time(item.createdAt),
                )
                val spoken = (meta + listOfNotNull(if (byAtom) stringResource(R.string.tile_by_atom_spoken) else null)).joinToString(", ")
                Text(
                    (meta + listOfNotNull(if (byAtom) stringResource(R.string.tile_by_atom) else null)).joinToString(" · "),
                    fontSize = 12.sp, color = colors.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (byAtom) Modifier.semantics { contentDescription = spoken } else Modifier,
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * The grey line under a row's [title], without what only says the title again (case and spaces at the ends do not count):
 * - the same words as the title: no line;
 * - words that start with the title and go on: only the rest, without the ":", ",", "-", "–" or "—" that joined them ("Riya's birthday
 *   next week: get the book she mentioned" under "Riya's birthday next week" is "get the book she mentioned"), and no line when
 *   nothing but such marks is left. The title must end at a word's end: "Riyadh trip booked" under "Riya" stays whole, and so do
 *   "Riya's flight lands at 6" under "Riya" and "Dr. Rao called" under "Dr" (an apostrophe or a full stop goes on with the word);
 * - a snippet cut short with "…" whose words are the start of the title: no line.
 */
internal fun secondLine(title: String, line: String): String {
    val t = title.trim()
    val l = line.trim()
    if (t.isEmpty()) return l
    if (l.equals(t, ignoreCase = true)) return ""
    if (l.endsWith('…')) {
        val cut = l.dropLast(1).trim()
        if (cut.isNotEmpty() && t.startsWith(cut, ignoreCase = true)) return ""
    }
    if (l.startsWith(t, ignoreCase = true) && !l[t.length].continuesWord()) {
        val rest = l.substring(t.length).trimStart { it in ":,-–—" || it.isWhitespace() }
        return if (rest.any { it.isLetterOrDigit() }) rest else ""
    }
    return l
}

/** A letter, a digit, an apostrophe or a full stop goes on with the word before it ("Riya's", "Dr. Rao"), so the title did not end there. */
private fun Char.continuesWord(): Boolean = isLetterOrDigit() || this in "'’."
