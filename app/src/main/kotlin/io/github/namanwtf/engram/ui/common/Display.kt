package io.github.namanwtf.engram.ui.common

import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.extract.WordEdge
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.core.voice.VoiceFormat

/**
 * What a capture is called on screen: the person's own title, else Atom's when it made a current digest (D390), else its plain first
 * line as stored (D418; a title the rules made before that, until the capture is analysed again), else its first line. Empty only for
 * an item with no words at all (the screen then names its kind).
 */
fun Item.displayTitle(): String = title.trim().ifEmpty { atom?.title?.trim().orEmpty() }.ifEmpty { autoTitle.trim() }.ifEmpty { headline() }

/**
 * The line under the title in a list: the summary written for the capture ([writtenSummary]), else the next line of its own text.
 * Never the title again.
 */
fun Item.displaySummary(): String {
    val t = displayTitle()
    val s = writtenSummary().ifEmpty { preview() }
    return if (s.equals(t, ignoreCase = true)) "" else s
}

/**
 * The summary written for the capture, for its page's Summary: the person's own, else Atom's (D390), else one the rules stored before
 * D418 (until the capture is analysed again). Empty until Atom writes one (D418): the page then shows no summary, not a line of the
 * text dressed as one. Never the title again.
 */
fun Item.writtenSummary(): String {
    val s = summary?.trim()?.takeIf { it.isNotEmpty() } ?: atom?.summary?.trim()?.takeIf { it.isNotEmpty() } ?: autoSummary.trim()
    return if (s.equals(displayTitle(), ignoreCase = true)) "" else s
}

/**
 * A search hit's matched words for its row, without the brackets; none when they would show a one-time or login code (D411): the row
 * then shows the capture's summary, and the capture's page shows the code.
 */
fun SearchHit.shownSnippet(): String? =
    SecretWords.lineFrom(snippet.replace("[", "").replace("]", ""), AnalysedText.of(item)).ifBlank { null }

/** True when the summary shown is Atom's: the person wrote none and Atom's digest is current. Its caption says so (D390). */
fun Item.summaryByAtom(): Boolean =
    summary.isNullOrBlank() && !atom?.summary.isNullOrBlank() && displaySummary().isNotEmpty()

/**
 * [text] as the start of a line on screen: its first letter in capitals when it is a lower-case letter ("send the deck" → "Send the
 * deck"), nothing else changed (names and codes inside keep their case; a script without capitals, such as Devanagari, is left as it
 * is). For display only: what is stored is not touched.
 */
fun sentenceStart(text: String, locale: java.util.Locale = java.util.Locale.getDefault()): String =
    text.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(locale) else c.toString() }

/** The first picture of the item, if any. */
fun Item.pictureId(): String? = (attachments.firstOrNull { it.kind == "image" } ?: attachments.firstOrNull { it.mime.startsWith("image/") })?.id

/** The small picture for a list: a screenshot's preview when it has one (a few kilobytes to decode, D192), else its picture. */
fun Item.previewId(): String? = attachments.firstOrNull { it.kind == "thumb" }?.id ?: pictureId()

/** The recording of a voice note, if any. */
fun Item.audioId(): String? = attachments.firstOrNull { it.kind == VoiceFormat.ATTACHMENT_KIND }?.id

/** How long a voice note is, from the size of its WAV (16 kHz, 16-bit mono, a 44-byte header). */
fun Item.voiceSeconds(): Int? {
    val a = attachments.firstOrNull { it.kind == VoiceFormat.ATTACHMENT_KIND } ?: return null
    return (((a.size - 44).coerceAtLeast(0)) / (VoiceFormat.SAMPLE_RATE * 2L)).toInt()
}

// a link glued to Hindi text ("देखेंhttps://…") is still a link; one glued to a Latin letter or digit is not (D410)
private val URL = Regex("""${WordEdge.LATIN_BEFORE}https?://[^\s<>"'()]+[^\s<>"'().,;:!?]""", RegexOption.IGNORE_CASE)

/** The first web address written in [text]. */
internal fun linkIn(text: String): String? = URL.find(text)?.value

/** The first web address written in the item, for "Open link". */
fun Item.firstLink(): String? = linkIn(text) ?: recognized.firstNotNullOfOrNull { linkIn(it.text) }
