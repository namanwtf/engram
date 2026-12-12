package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.extract.Rx.D
import io.github.namanwtf.engram.core.extract.Rx.LB
import io.github.namanwtf.engram.core.extract.Rx.RB
import java.math.BigDecimal

/**
 * Money amounts: "₹1,200", "Rs. 500", "Rs.500/-", "INR 1200.50", "$20", "USD 20", "rupees 300", "500 rupees", "₹ ५००",
 * "Rs 5k", "₹1.5 lakh". The value is "<ISO code> <number>": "INR 1200.50", "USD 20". Digits are written as they appear
 * (without thousands separators); a scale word (k, lakh, crore, million ...) is multiplied out.
 * Confidence 0.95 for a symbol / code in front of the number, 0.85 for a word after it ("300 rupees").
 */
internal object AmountRules {
    private val IC = RegexOption.IGNORE_CASE
    private const val NUM = "$D+(?:,$D{2,3})*(?:\\.$D{1,2})?"
    private val SCALE = "(?:[ \\t]?(lakhs?|lacs?|crores?|cr|k|thousand|million|mn|billion|bn|${Lexicon.alt("हज़ार", "हजार", "लाख", "करोड़", "करोड")})(?![\\p{L}\\p{M}]))?"

    private val CURRENCY_WORD_BEFORE = "(?:Rs\\.?|INR|USD|US\\$|EUR|GBP|AED|SGD|rupees?|rupaye|रु\\.?|रू\\.?|रुपये|रुपए)"
    private val BEFORE_SYMBOL = Regex("""([₹$€£])[ \t]{0,3}($NUM)$SCALE""", IC)
    private val BEFORE_WORD = Regex("""$LB($CURRENCY_WORD_BEFORE)[ \t]{0,3}($NUM)$SCALE(?![0-9])""", IC)
    private val AFTER_WORD = Regex(
        """$LB($NUM)$SCALE[ \t]{0,3}(rupees?|rupaye|rs\.?|inr|dollars?|usd|euros?|eur|pounds?|gbp|aed|dirhams?|रुपये|रुपए|रु\.?)(?![\p{L}\p{M}])""",
        IC,
    )

    private fun code(symbolOrWord: String): String {
        val w = symbolOrWord.lowercase().trimEnd('.')
        return when {
            w == "$" || w == "usd" || w == "us$" || w.startsWith("dollar") -> "USD"
            w == "€" || w == "eur" || w.startsWith("euro") -> "EUR"
            w == "£" || w == "gbp" || w.startsWith("pound") -> "GBP"
            w == "aed" || w.startsWith("dirham") -> "AED"
            w == "sgd" -> "SGD"
            else -> "INR" // ₹, rs, inr, rupees, रु ...
        }
    }

    private fun multiplier(scale: String): BigDecimal? = when (Lexicon.norm(scale)) {
        "" -> null
        "k", "thousand", "हजार" -> BigDecimal(1_000)
        "lakh", "lakhs", "lac", "lacs", "लाख" -> BigDecimal(100_000)
        "crore", "crores", "cr", "करोड़", "करोड" -> BigDecimal(10_000_000)
        "million", "mn" -> BigDecimal(1_000_000)
        "billion", "bn" -> BigDecimal(1_000_000_000)
        else -> null
    }

    private fun format(number: String, scale: String): String? {
        val ascii = StringBuilder()
        for (c in number) {
            if (c == ',') continue
            val d = Character.digit(c, 10)
            ascii.append(if (d >= 0) ('0' + d) else c)
        }
        val m = multiplier(scale) ?: return ascii.toString()
        return try {
            val v = BigDecimal(ascii.toString()).multiply(m).stripTrailingZeros()
            v.toPlainString()
        } catch (e: NumberFormatException) {
            null
        }
    }

    fun extract(masked: String): List<Extraction> {
        val out = ArrayList<Extraction>()
        fun add(m: MatchResult, cur: String, number: String, scale: String, conf: Float) {
            val v = format(number, scale) ?: return
            out.add(Extraction(ExtractionKind.AMOUNT, "${code(cur)} $v", m.range.first, m.range.last + 1, conf, RuleExtractor.ID))
        }
        for (m in BEFORE_SYMBOL.findAll(g(masked))) add(m, m.groupValues[1], m.groupValues[2], m.groupValues[3], 0.95f)
        for (m in BEFORE_WORD.findAll(g(masked))) add(m, m.groupValues[1], m.groupValues[2], m.groupValues[3], 0.95f)
        for (m in AFTER_WORD.findAll(g(masked))) add(m, m.groupValues[3], m.groupValues[1], m.groupValues[2], 0.85f)
        return out
    }
}
