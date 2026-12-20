package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.extract.Rx.LB
import io.github.namanwtf.engram.core.extract.Rx.RB

/**
 * "I asked them" in what the owner wrote themselves (a typed note, the quick tile, a voice note; [ExtractionContext.ownerWrote]), so
 * a question the owner put to someone can wait for its answer (D182). Nothing here runs on what another app or person sent.
 *
 * A sentence is an ask when it:
 *  - says the owner asked someone: "asked Asha to send the deck", "I requested Ravi for the bill", "reminded Asha about the deck",
 *    "Asha se pucha deck ke baare mein", "आशा से पूछा", "Ravi ko request kiya";
 *  - or puts a question to someone by name: "Asha, can you send the deck by Friday?".
 *
 * The result is a [ExtractionKind.QUESTION] with [QuestionAttrs.ASKED_OF] = "them" and [QuestionAttrs.TO] = the name. Confidence 0.75
 * for "asked <Name>" with a capitalised Latin name; 0.55 for a name written in lower case or in Devanagari (no capitals to tell a name
 * from a word) and for every "Name, ...?" (a capitalised word before a comma is as often "Sorry," or "Thanks,"): the open loops took
 * those only when the name was a person Engram already knew (until D421 removed them). Pronouns ("unse pucha", "asked him"), interjections ("Sorry, can you
 * ...?", "Arre, ...") and assistants ("asked Google") give no name and no ask.
 */
internal object AskRules {
    private val IC = RegexOption.IGNORE_CASE

    /** One or two words of a name, Latin (any case) or Devanagari. */
    private const val NAME = """([\p{L}][\p{L}\p{M}'’.-]{1,24}(?:\s[\p{Lu}][\p{L}\p{M}'’.-]{0,24})?)"""

    private val ASKED_EN = Regex(
        """$LB(?:asked|requested|reminded|pinged|checked\s{1,3}with|followed\s{1,3}up\s{1,3}with)\s{1,3}$NAME(?:\s{1,3}|,\s{0,3})(?:to|about|for|if|whether|when|why|what|how|regarding|re|ki|kya)$RB""",
        IC,
    )
    private val ASKED_HI_LATIN = Regex(
        """$LB$NAME\s{1,3}(?:se|sey|ko)$RB.{0,80}?$LB(?:pucha|poocha|puchha|poochha|puchha|pucha\s{1,3}hai|request\s{1,3}(?:ki|kiya|kari)|remind\s{1,3}(?:ki|kiya|kara)ya?)$RB""",
        IC,
    )
    private val ASKED_HI_DEV = Regex("""$LB([\p{L}\p{M}]{2,24})\s{1,3}(?:से|को)$RB.{0,80}?(?:पूछा|पूछी|पूछे|रिक्वेस्ट\s{1,3}की|याद\s{1,3}दिलाया)""")
    /** "Asha, can you ...?": a name, a comma, then the question. */
    private val ADDRESSED = Regex("""^\s{0,3}$NAME\s{0,2},\s{0,3}\S""")

    /** Words that sit where a name would and are not one: pronouns, greetings, the owner. */
    private val NOT_A_NAME = setOf(
        "i", "me", "my", "we", "us", "you", "u", "he", "him", "his", "she", "her", "they", "them", "it", "this", "that", "the", "a", "an",
        "everyone", "everybody", "someone", "somebody", "anyone", "anybody", "all", "team", "guys", "folks", "hi", "hey", "hello", "ok",
        "okay", "so", "and", "also", "btw", "please", "pls", "bro", "bhai", "yaar", "sir", "madam", "mam", "dude", "boss",
        "un", "unse", "usse", "isse", "inse", "unko", "usko", "isko", "inko", "mujhse", "mujhe", "tumse", "tumko", "aapse", "aapko", "sabse",
        "sabko", "kisi", "kisise", "kis", "maine", "mai", "main", "hum", "humne", "unhone", "usne", "wo", "woh", "ye", "yeh", "unhe", "use",
        "उनसे", "उससे", "इससे", "इनसे", "उनको", "उसको", "इसको", "मुझसे", "तुमसे", "आपसे", "सबसे", "किसी", "मैंने", "हमने", "उन्होंने",
        "उसने", "वो", "वह", "ये", "यह", "उन्हें", "उसे", "मैं", "हम", "आप", "तुम", "सब",
        // words that open a sentence with a comma and are not someone ("Tomorrow, can we ...")
        "today", "tomorrow", "tonight", "yesterday", "now", "then", "well", "anyway", "yes", "no", "yeah", "honestly", "actually", "monday",
        "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "kal", "aaj", "abhi", "acha", "accha", "achha", "haan", "han",
        "arre", "oye", "note", "reminder", "todo", "question", "doubt", "q",
        // interjections and politeness that open a sentence with a comma ("Sorry, can you ...?", "Wait, did I ...?")
        "sorry", "thanks", "thank", "thankyou", "thx", "ty", "wait", "listen", "look", "see", "hmm", "hm", "oh", "ah", "aha", "um", "uh",
        "wow", "oops", "dear", "plz", "kindly", "sure", "fine", "right", "alright", "great", "cool", "nice", "good", "morning",
        "evening", "night", "afternoon", "self", "hiya", "yo", "achcha", "theek", "thik", "chalo", "suno", "dekho", "ji", "haanji",
        "hanji", "bas", "matlab", "waise", "vaise", "arey", "are", "oho", "uff", "haa", "ha", "nahi", "nahin", "na", "sun", "dekh",
        "bolo", "bol", "shukriya", "dhanyavaad", "maaf",
        // assistants and apps, which are asked things and are not people
        "google", "alexa", "siri", "chatgpt", "gemini", "copilot", "assistant", "bixby", "cortana",
        // Devanagari interjections
        "अरे", "अच्छा", "हाँ", "हां", "यार", "सुनो", "देखो", "जी", "चलो", "धन्यवाद", "शुक्रिया", "माफ़", "ठीक",
    )

    const val CONFIDENT = 0.75f
    const val UNSURE = 0.55f

    fun extract(text: String, masked: String, sentences: List<Span>, ctx: ExtractionContext): List<Extraction> {
        if (!ctx.ownerWrote) return emptyList()
        val out = ArrayList<Extraction>()
        for (sp in sentences) {
            val s = masked.substring(sp.start, sp.end)
            val name = askedName(s) ?: addressedName(masked, sp, s, ctx) ?: continue
            val clean = cleanName(name) ?: continue
            // "Name, ...?" is never sure on its own (the open loops took it only for someone Engram knew, until D421)
            val conf = if (clean.first().isUpperCase() && askedName(s) != null) CONFIDENT else UNSURE
            val attrs = linkedMapOf(QuestionAttrs.ASKED_OF to "them", QuestionAttrs.TO to clean)
            out += Extraction(ExtractionKind.QUESTION, text.substring(sp.start, sp.end).trim(), sp.start, sp.end, conf, RuleExtractor.ID, attrs = attrs)
        }
        return out
    }

    /** The name without a leading pronoun or filler ("Maine Asha" is Asha), or null when nothing is left that can be a name. */
    private fun cleanName(raw: String): String? {
        val words = raw.trim().trimEnd('.', '-', '\'', '’').split(Regex("\\s+")).dropWhile { it.lowercase() in NOT_A_NAME }
        if (words.isEmpty() || words.any { it.lowercase() in NOT_A_NAME }) return null
        return words.joinToString(" ").takeIf { it.length >= 2 }
    }

    private fun askedName(s: String): String? {
        ASKED_EN.find(g(s))?.let { return it.groupValues[1] }
        ASKED_HI_LATIN.find(g(s))?.let { return it.groupValues[1] }
        ASKED_HI_DEV.find(g(s))?.let { return it.groupValues[1] }
        return null
    }

    /**
     * The name a sentence opens with, followed by a comma ("Riya, are you coming?"): a capitalised word or two that is not a pronoun, an
     * interjection or a greeting; null otherwise. The open loops used it to tell a question put to someone else in a group (D180, D421).
     */
    fun vocative(sentence: String): String? {
        val m = ADDRESSED.find(g(sentence)) ?: return null
        val name = m.groupValues[1].trim()
        if (!name.first().isUpperCase()) return null
        return cleanName(name)?.takeIf { it == name }
    }

    /** "Asha, can you send it?": only when the rest reads as a question put to someone (read as if the owner sent it). */
    private fun addressedName(masked: String, sp: Span, s: String, ctx: ExtractionContext): String? {
        val m = ADDRESSED.find(g(s)) ?: return null
        val name = m.groupValues[1]
        if (!name.first().isUpperCase()) return null // "ok, can we ..." is no one
        val asked = QuestionRules.classify(masked, sp, ctx.copy(direction = Direction.OUTGOING)) ?: return null
        return if (asked >= 0.6f) name else null
    }
}
