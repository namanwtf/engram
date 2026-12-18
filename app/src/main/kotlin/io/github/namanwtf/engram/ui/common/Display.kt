package io.github.namanwtf.engram.ui.common

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.voice.VoiceFormat

/**
 * What a capture is called on screen: the person's own title, else the title the rules made on the phone (D103), else its first line.
 * Empty only for an item with no words at all (the screen then names its kind).
 */
fun Item.displayTitle(): String = title.trim().ifEmpty { autoTitle.trim() }.ifEmpty { headline() }

/** The one-line summary under the title: the person's own, else the rules', else the next line of the text. Never the title again. */
fun Item.displaySummary(): String {
    val t = displayTitle()
    val s = summary?.trim()?.takeIf { it.isNotEmpty() } ?: autoSummary.trim().ifEmpty { preview() }
    return if (s.equals(t, ignoreCase = true)) "" else s
}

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

private val URL = Regex("""\bhttps?://[^\s<>"'()]+[^\s<>"'().,;:!?]""", RegexOption.IGNORE_CASE)

/** The first web address written in the item, for "Open link". */
fun Item.firstLink(): String? = URL.find(text)?.value ?: recognized.firstNotNullOfOrNull { URL.find(it.text)?.value }
