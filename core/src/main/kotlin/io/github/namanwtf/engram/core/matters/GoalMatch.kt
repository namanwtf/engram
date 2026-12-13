package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.search.Text

/**
 * Whether a text is about a goal, by plain local word matching (D171): the goal's own words, less the small words and the verbs that
 * say nothing about the subject ("finish", "get", "karna"), are looked for in the item's title and text, where a word matches a word
 * that starts the same way (a light stem: "launch" and "launching", "visa" and "visas", "apply" and "application"). No model, no
 * network; English, Hindi in Devanagari and Hinglish written in Latin letters all go through the same tokens as search.
 */
object GoalMatch {
    /** The share of a goal's words that must be found for a match (one word of a one- or two-word goal). */
    const val MIN_SHARE = 0.5
    private const val MIN_STEM = 4
    private const val STEM_SHARE = 0.7

    /** Words that say nothing about what a goal is about. Kept short: a goal is a few words, and most of them matter. */
    private val STOP = setOf(
        // English
        "a", "an", "the", "and", "or", "of", "to", "for", "in", "on", "at", "by", "with", "my", "me", "i", "our", "we", "your", "it", "is",
        "be", "this", "that", "get", "got", "do", "done", "doing", "make", "finish", "finally", "start", "keep", "more", "less", "about",
        "new", "up", "out", "plan", "try", "goal", "theme", "q", "all", "some",
        // Hinglish in Latin letters
        "ka", "ki", "ke", "ko", "se", "hai", "hain", "aur", "ya", "mera", "meri", "mere", "karna", "karni", "karne", "kar", "ho", "jana",
        "wala", "wali", "liye", "bhi", "par", "pe", "mein", "me",
        // Hindi in Devanagari
        "का", "की", "के", "को", "से", "है", "हैं", "और", "या", "मेरा", "मेरी", "मेरे", "करना", "करनी", "करने", "कर", "हो", "में", "पर", "लिए", "भी",
    )

    /** The words of [goal] that are looked for. A word of a letter or two counts only with a digit in it ("Q1", "5k"). */
    fun keywords(goal: String): List<String> =
        Text.tokens(goal).filter { it !in STOP && (it.length >= 3 || (it.length == 2 && it.any(Char::isDigit)) || isDevanagari(it) && it.length >= 2) }.distinct()

    /** At most this much of an item's text is read for its words (a long note or a long read text is about its start). */
    const val MAX_TEXT_CHARS = 4_000

    /**
     * The words of one thing, read once however many goals are matched against it: the exact words, and the longer ones by their first
     * [MIN_STEM] characters (two words that share a stem share those).
     */
    class Words(title: String, text: String) {
        private val exact: Set<String> = (Text.tokens(title) + Text.tokens(text.take(MAX_TEXT_CHARS))).toHashSet()
        private val byStart: Map<String, List<String>> = exact.filter { it.length >= MIN_STEM }.groupBy { it.take(MIN_STEM) }

        fun has(k: String): Boolean = k in exact || (k.length >= MIN_STEM && byStart[k.take(MIN_STEM)]?.any { sameStem(k, it) } == true)
    }

    /** The share of [keywords] found in [words], from 0 to 1. */
    fun share(keywords: List<String>, words: Words): Double {
        if (keywords.isEmpty()) return 0.0
        return keywords.count(words::has).toDouble() / keywords.size
    }

    /** The share of [keywords] found in [title] and [text], from 0 to 1. */
    fun share(keywords: List<String>, title: String, text: String): Double = share(keywords, Words(title, text))

    /** How strongly [words] are about a goal with [keywords]: the share found, or 0 below [MIN_SHARE]. */
    fun score(keywords: List<String>, words: Words): Double {
        val s = share(keywords, words)
        return if (s >= MIN_SHARE) s else 0.0
    }

    /** How strongly [title] and [text] are about [goal]: the share of its words found, or 0 below [MIN_SHARE]. */
    fun score(goal: String, title: String, text: String): Double = score(keywords(goal), Words(title, text))

    /**
     * Two words share a stem when they start with the same [MIN_STEM] or more characters and that start is most of the shorter one.
     * Short words and words with digits must be equal.
     */
    fun sameStem(a: String, b: String): Boolean {
        if (a == b) return true
        val shorter = minOf(a.length, b.length)
        if (shorter < MIN_STEM || a.any(Char::isDigit) || b.any(Char::isDigit)) return false
        var n = 0
        while (n < shorter && a[n] == b[n]) n++
        return n >= MIN_STEM && n >= STEM_SHARE * shorter
    }

    private fun isDevanagari(s: String) = s.any { it in 'ऀ'..'ॿ' }
}
