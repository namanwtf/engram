package io.github.namanwtf.engram.core.search

import java.text.Normalizer

object Text {
    /** Lower-case, accents removed from Latin letters (Devanagari signs stay: removing them would change the word). */
    fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)) {
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt() && ch.code < 0x0900) continue // Latin accents only
            sb.append(ch)
        }
        return Normalizer.normalize(sb, Normalizer.Form.NFC)
    }

    /** Words: runs of letters, digits and combining marks (so a Hindi word with its matras stays one token). */
    fun tokens(s: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in fold(s)) {
            if (Character.isLetterOrDigit(ch) || Character.getType(ch).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }) {
                sb.append(ch)
            } else if (sb.isNotEmpty()) { out.add(sb.toString()); sb.setLength(0) }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    /** Normalised form of a name for matching entities ("Dr. Rao" and "dr rao" are the same). */
    fun normName(s: String): String = tokens(s).joinToString(" ")
}

/** Builds an FTS5 MATCH expression from free text: every word as a prefix term, joined by OR (ranking sorts out the rest). */
object FtsQuery {
    fun build(query: String, maxTerms: Int = 12): String? {
        val terms = Text.tokens(query).filter { it.isNotBlank() }.distinct().take(maxTerms)
        if (terms.isEmpty()) return null
        return terms.joinToString(" OR ") { "\"" + it.replace("\"", "") + "\"*" }
    }
}
