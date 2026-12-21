package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.bookingTypeRes
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.theme.NoteTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** A block of the note (D428): the card colour, the note's corner, its padding. */
@Composable
private fun NoteBlock(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(NoteTokens.BlockRadius)).background(NoteTokens.block).padding(NoteTokens.BlockPadding),
        verticalArrangement = Arrangement.spacedBy(NoteTokens.LabelGap),
    ) { content() }
}

/** A block's label, with a small icon that says who wrote what follows. */
@Composable
private fun BlockLabel(text: String, icon: ImageVector?) {
    Row(Modifier.semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NoteTokens.muted, modifier = Modifier.size(NoteTokens.LabelIcon))
            Text(text, fontSize = NoteTokens.LabelSize, color = NoteTokens.muted, modifier = Modifier.padding(start = NoteTokens.IconGap / 2))
        } else Text(text, fontSize = NoteTokens.LabelSize, color = NoteTokens.muted)
    }
}

/**
 * The note's facts (D428): a table of key and value, the scannable top of the note. At most [NoteTokens.MaxFactRows] rows of at most
 * [NoteTokens.MaxFactLines] lines each, so what was captured stays close. Each row is read out as one ("Who: Riya").
 */
@Composable
fun NoteFactsBlock(facts: List<NoteFact>) {
    NoteBlock {
        BlockLabel(stringResource(R.string.note_facts), icon = null)
        Column(verticalArrangement = Arrangement.spacedBy(NoteTokens.FactRowGap)) {
            for (f in facts.take(NoteTokens.MaxFactRows)) {
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(
                        factKey(f), fontSize = NoteTokens.FactSize, lineHeight = NoteTokens.FactLine, color = NoteTokens.muted,
                        modifier = Modifier.width(NoteTokens.FactKeyWidth).padding(end = NoteTokens.IconGap),
                    )
                    Text(
                        factValue(f), fontSize = NoteTokens.FactSize, lineHeight = NoteTokens.FactLine, color = NoteTokens.ink,
                        maxLines = NoteTokens.MaxFactLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun factKey(f: NoteFact): String = stringResource(
    when (f.key) {
        FactKey.BOOKING -> bookingTypeRes(f.kind)
        FactKey.WHEN -> R.string.note_fact_when
        FactKey.DUE -> R.string.note_fact_due
        FactKey.WHO -> R.string.note_fact_who
        FactKey.WHERE -> R.string.note_fact_where
        FactKey.SITE -> R.string.note_fact_site
        FactKey.AMOUNT -> R.string.note_fact_amount
        FactKey.ORG -> R.string.note_fact_org
        FactKey.TOPIC -> R.string.note_fact_topic
        FactKey.TODO -> R.string.note_fact_todo
        FactKey.FROM -> R.string.note_fact_from
        FactKey.SAVED -> R.string.note_fact_saved
    },
)

@Composable
private fun factValue(f: NoteFact): String {
    val res = LocalResources.current
    val parts = f.values.map { v ->
        when (v) {
            is FactValue.Words -> if (f.key == FactKey.AMOUNT) NoteFacts.amountText(v.text) else v.text
            is FactValue.Moment -> if (f.key == FactKey.SAVED) Format.dateTime(v.ms) else Format.due(res, v.ms, v.dayOnly)
            is FactValue.Source -> stringResource(v.source.labelRes()).let { s -> v.app?.let { stringResource(R.string.note_fact_source_app, s, it) } ?: s }
            is FactValue.Count -> pluralStringResource(R.plurals.note_fact_todos, v.n, v.n)
        }
    }
    val joined = parts.joinToString(if (f.key == FactKey.WHEN) " · " else ", ")
    return if (f.more > 0) pluralStringResource(R.plurals.note_fact_more, f.more, joined, f.more) else joined
}

/**
 * Who wrote the summary (D428): the person's own, a quiet block of its own; else Atom's, a soft accent callout that says it is Atom's
 * and where it ran. Never both: the person's wins. Nothing when there is neither (the rules' line is under the title).
 */
@Composable
fun NoteSummaryBlock(item: Item, title: String) {
    val own = item.summary?.trim()?.takeIf { it.isNotEmpty() }
    val atom = item.atom?.summary?.trim()?.takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
    when {
        own != null -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(NoteTokens.CalloutRadius)).background(NoteTokens.ownBackground).padding(NoteTokens.BlockPadding),
            verticalArrangement = Arrangement.spacedBy(NoteTokens.LabelGap),
        ) {
            BlockLabel(stringResource(R.string.note_summary_yours), Icons.Outlined.Person)
            Text(own, fontSize = NoteTokens.BodySize, lineHeight = NoteTokens.BodyLine, color = NoteTokens.ink)
        }
        atom != null -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(NoteTokens.CalloutRadius)).background(NoteTokens.calloutBackground)
                .padding(NoteTokens.BlockPadding).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(NoteTokens.IconGap),
        ) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = NoteTokens.accent, modifier = Modifier.size(NoteTokens.CalloutIcon))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NoteTokens.LabelGap / 2)) {
                Text(
                    stringResource(if (item.atom?.onDevice == false) R.string.note_summary_atom_cloud else R.string.note_summary_atom),
                    fontSize = NoteTokens.LabelSize, color = NoteTokens.accent, fontWeight = FontWeight.Medium,
                )
                Text(atom, fontSize = NoteTokens.BodySize, lineHeight = NoteTokens.BodyLine, color = NoteTokens.ink)
            }
        }
    }
}

/** Who the note's own words are from, for the label of what was captured (D428). */
enum class CapturedBy { YOU, SENDER, APP, SHARED, CALENDAR, TRANSCRIPT, TRANSCRIPT_CORRECTED, CAPTURED }

/**
 * Who wrote what was captured, from what Engram knows of it: a transcript (made on this phone, or corrected by the person); the
 * person's own typing; a message from someone (its sender); a notification of an app; something shared; a calendar event; else
 * plainly "what was captured".
 *
 * A transcript is said whenever the note has one, whatever its type: the type is the person's to change (a voice note retyped as a
 * Journal), and a screenshot a voice note joined (D320) holds the recording's transcript as its text. A model's words are never said
 * to be the person's. Words the person wrote on a voice note before any transcript are kept as a corrected record with no model
 * ([io.github.namanwtf.engram.core.store.MemoryStore.updateItem]): those are theirs.
 */
fun capturedBy(d: ItemDetail): CapturedBy {
    val i = d.item
    val t = d.transcript
    return when {
        t != null && t.userState == UserState.CORRECTED && t.modelId.isBlank() -> CapturedBy.YOU
        t != null -> if (t.userState == UserState.CORRECTED) CapturedBy.TRANSCRIPT_CORRECTED else CapturedBy.TRANSCRIPT
        i.direction == Direction.INCOMING && !i.sender.isNullOrBlank() -> CapturedBy.SENDER
        i.source == CaptureSource.NOTIFICATION && !d.originApp.isNullOrBlank() -> CapturedBy.APP
        i.source in setOf(CaptureSource.MANUAL, CaptureSource.TILE, CaptureSource.VOICE, CaptureSource.DAY_PAGE, CaptureSource.CAMERA) -> CapturedBy.YOU
        i.source == CaptureSource.SHARE || i.source == CaptureSource.LINK || i.source == CaptureSource.CLIPBOARD -> CapturedBy.SHARED
        i.source == CaptureSource.CALENDAR -> CapturedBy.CALENDAR
        else -> CapturedBy.CAPTURED
    }
}

/** What was captured, plainly: a block labelled with who wrote it, its words selectable. */
@Composable
fun NoteCapturedBlock(d: ItemDetail, text: String) {
    val by = capturedBy(d)
    val (label, icon) = when (by) {
        CapturedBy.YOU -> stringResource(R.string.note_captured_you) to Icons.Outlined.Edit
        CapturedBy.SENDER -> stringResource(R.string.note_captured_sender, d.item.sender.orEmpty().trim()) to Icons.Outlined.ChatBubbleOutline
        CapturedBy.APP -> stringResource(R.string.note_captured_app, d.originApp.orEmpty()) to Icons.Outlined.ChatBubbleOutline
        CapturedBy.SHARED -> stringResource(R.string.note_captured_shared) to Icons.Outlined.Share
        CapturedBy.CALENDAR -> stringResource(R.string.note_captured_calendar) to Icons.Outlined.CalendarMonth
        CapturedBy.TRANSCRIPT -> stringResource(R.string.note_captured_transcript) to Icons.Outlined.Mic
        CapturedBy.TRANSCRIPT_CORRECTED -> stringResource(R.string.note_captured_transcript_corrected) to Icons.Outlined.Mic
        CapturedBy.CAPTURED -> stringResource(R.string.note_captured) to Icons.AutoMirrored.Outlined.Notes
    }
    TextBlock(label, icon, text)
}

/** The text read from the note's picture: what the picture says, read on this phone. */
@Composable
fun NoteReadBlock(text: String) = TextBlock(stringResource(R.string.note_text_from_picture), Icons.Outlined.DocumentScanner, text)

@Composable
private fun TextBlock(label: String, icon: ImageVector, text: String) {
    NoteBlock {
        BlockLabel(label, icon)
        SelectionContainer { Text(text, fontSize = NoteTokens.BodySize, lineHeight = NoteTokens.BodyLine, color = NoteTokens.ink) }
    }
}
