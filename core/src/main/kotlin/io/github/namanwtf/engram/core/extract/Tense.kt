package io.github.namanwtf.engram.core.extract

import java.util.Locale

/**
 * A cheap tense guess for one sentence, in English, Hindi and Hinglish. It only decides two things: whether Hindi "kal" /
 * "parso" point forward or backward, and whether a bare clock time earlier than now means tomorrow.
 */
internal object Tense {
    class Score(val future: Int, val past: Int) {
        /** Future cues outweigh past cues. */
        val isFuture: Boolean get() = future > past
        val isPast: Boolean get() = past > future
    }

    private val FLAGS = setOf(RegexOption.IGNORE_CASE)
    private fun re(p: String) = Regex(p, FLAGS)

    private val EN_FUTURE = re(
        """(?<![\p{L}])(?:will|won['’]t|shall|going\s+to|gonna|let['’]?s|let\s+me|need\s+to|needs\s+to|have\s+to|has\s+to|must|should|please|pls|plz|""" +
            """remind(?:er)?|due|deadline|last\s+date|by|until|till|before|upcoming|next|tomorrow|tonight|[\p{L}]+['’]ll)(?![\p{L}])""",
    )
    private val EN_PAST = re(
        """(?<![\p{L}])(?:was|were|had|did|yesterday|last(?!\s+date)|ago|earlier|already|went|came|sent|said|told|met|paid|received|debited|credited|arrived|finished|happened)(?![\p{L}])""",
    )

    // Hinglish: first/second/third person future endings, "-na hai", "dena", "tak" (a deadline), and so on.
    private val HING_FUTURE = re(
        """(?<![\p{L}])(?:[\p{L}]{1,14}(?:unga|ungi|oonga|oongi)|[\p{L}]{2,14}(?:enge|ege|egi|ega|oge|ogi|yenge|yega|yegi|ayega|ayegi)|""" +
            """hoga|hogi|honge|ra(?:ha|hi|he)\s+(?:hai|hain|ho|hu|hun|h)|jaunga|jaungi|aaunga|aaungi|[\p{L}]{2,10}n[aei]\s+(?:hai|hain|he)|dena|lena|chahiye|zaroor|zarur|tak|se\s+pehle|agle|agla|agli|chalo|chalte)(?![\p{L}])""",
    )
    private val HING_PAST = re(
        """(?<![\p{L}])(?:tha|thi|gaya|gayi|gayee|gaye|kiya|aaya|aayi|aaye|hua|hui|hue|diya|bheja|bheji|mila|mili|mile|dekha|dekhi|suna|bola|boli|kaha|chuka|chuki|chuke|pichle|pichhle|beeta|bita|ho\s+gaya|ho\s+gayi)(?![\p{L}])""",
    )

    private val DEV_FUTURE = Regex(
        "(?:[ेूुोएऊ][\\u0901\\u0902]?ग[ाीे](?![\\p{L}\\p{M}])|(?<![\\p{L}\\p{M}])(?:करना\\s+है|देना|लेना|चाहिए|ज़रूर|जरूर|तक|अगले|अगला|अगली)(?![\\p{L}\\p{M}]))",
    )
    private val DEV_PAST = Regex(
        "(?<![\\p{L}\\p{M}])(?:था|थी|थे|गया|गयी|गई|गए|किया|आया|आई|आए|हुआ|हुई|हुए|दिया|भेजा|भेजी|मिला|मिली|देखा|सुना|कहा|बोला|चुका|चुकी|चुके|पिछले|बीते)(?![\\p{L}\\p{M}])",
    )

    /**
     * An explicit past marker: "was", "were", "had", "expired", "overdue", "था", "थी", "थे", "tha", "thi". Stronger than a cue word: "was due on 2 Dec" has
     * a future cue ("due") and a past one ("was") and is past.
     */
    private val PAST_MARKER = Regex(
        """(?<![\p{L}\p{M}])(?:was|were|had|expired|overdue|tha|thi|था|थी|थे)(?![\p{L}\p{M}])""",
        RegexOption.IGNORE_CASE,
    )

    fun hasPastMarker(s: String): Boolean = PAST_MARKER.containsMatchIn(g(s))

    fun score(sentence: String): Score {
        val s = g(sentence.lowercase(Locale.ROOT))
        val future = EN_FUTURE.findAll(s).count() + HING_FUTURE.findAll(s).count() + DEV_FUTURE.findAll(s).count()
        val past = EN_PAST.findAll(s).count() + HING_PAST.findAll(s).count() + DEV_PAST.findAll(s).count()
        return Score(future, past)
    }
}
