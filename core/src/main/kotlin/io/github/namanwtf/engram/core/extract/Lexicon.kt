package io.github.namanwtf.engram.core.extract

import java.util.Locale

/**
 * Word tables for English, Hindi (Devanagari) and Hinglish (Hindi typed in Latin letters, with the spelling variants
 * people actually type). Everything language specific that the date rules need lives here.
 *
 * Keys are stored *normalised* (see [norm]): lower case, Devanagari nukta dropped, chandrabindu folded into anusvara.
 * [dv] turns a normalised key back into a regex fragment that tolerates those variants in the input.
 */
internal object Lexicon {

    /** Lower-case, drop the nukta (U+093C), fold chandrabindu into anusvara, collapse whitespace. */
    fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        var space = false
        for (ch in s.lowercase(Locale.ROOT)) {
            when {
                ch == '\u093C' -> {}
                ch.isWhitespace() -> space = true
                else -> {
                    if (space && sb.isNotEmpty()) sb.append(' ')
                    space = false
                    sb.append(if (ch == '\u0901') '\u0902' else ch)
                }
            }
        }
        return sb.toString()
    }

    /** Regex fragment for a normalised key: optional nukta after consonants, chandrabindu = anusvara, flexible spaces. */
    fun dv(key: String): String {
        val sb = StringBuilder()
        for (ch in key) {
            when {
                ch == ' ' -> sb.append("""\s+""")
                ch == '\u0902' -> sb.append("[\u0901\u0902]")
                ch in '\u0915'..'\u0939' -> sb.append(ch).append("\u093C?")
                ch.isLetterOrDigit() || ch.code in 0x0900..0x097F -> sb.append(ch)
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }
        return sb.toString()
    }

    /** A lookup table plus the alternation regex (longest key first) that matches any of its keys. */
    class Table(raw: Map<String, Int>) {
        val map: Map<String, Int> = raw.mapKeys { norm(it.key) }
        val pattern: String = map.keys.sortedByDescending { it.length }.joinToString("|") { dv(it) }
        fun lookup(matched: String): Int? = map[norm(matched)]
    }

    /** A plain set of alternatives (no values). */
    fun alt(vararg keys: String): String =
        keys.map { norm(it) }.distinct().sortedByDescending { it.length }.joinToString("|") { dv(it) }

    private fun table(vararg groups: Pair<Int, List<String>>): Table {
        val m = LinkedHashMap<String, Int>()
        for ((v, ks) in groups) for (k in ks) m[k] = v
        return Table(m)
    }

    // ---- weekdays (Monday = 1 ... Sunday = 7, like java.time.DayOfWeek) ----

    val WEEKDAYS: Table = table(
        1 to listOf("monday", "mon", "somwar", "somvar", "somwaar", "somvaar", "sonwar", "सोमवार"),
        2 to listOf(
            "tuesday", "tue", "tues", "mangalwar", "mangalvar", "mangalwaar", "mangalvaar", "mangalbar", "मंगलवार",
        ),
        3 to listOf("wednesday", "wed", "weds", "budhwar", "budhvar", "budhwaar", "budhvaar", "budhbar", "बुधवार"),
        4 to listOf(
            "thursday", "thu", "thur", "thurs", "guruwar", "guruvar", "guruwaar", "gurvar", "veerwar", "veervar",
            "virwar", "brihaspatiwar", "brihaspativar", "brihaspatwar", "vrihaspativar", "बृहस्पतिवार", "बृहस्पतवार",
            "गुरुवार", "गुरूवार", "वीरवार", "गुरवार",
        ),
        5 to listOf(
            "friday", "fri", "shukrawar", "shukravar", "shukarwar", "shukrvar", "shukrawaar", "sukrawar", "शुक्रवार",
        ),
        6 to listOf("saturday", "sat", "shaniwar", "shanivar", "shanewar", "shanivaar", "shaniwaar", "शनिवार", "शनीवार"),
        7 to listOf("sunday", "sun", "ravivar", "raviwar", "ravivaar", "itwar", "itvar", "रविवार", "इतवार"),
    )

    /** Abbreviations that are ordinary words too ("sat", "sun", "wed", "mon"): only a weekday after a cue word or modifier. */
    val SHORT_WEEKDAYS: Set<String> = setOf("mon", "tue", "tues", "wed", "weds", "thu", "thur", "thurs", "fri", "sat", "sun")

    // ---- months ----

    val MONTHS: Table = table(
        1 to listOf("january", "jan", "janvari", "janwari", "जनवरी"),
        2 to listOf("february", "feb", "farvari", "faravari", "farwari", "फरवरी"),
        3 to listOf("march", "mar", "मार्च"),
        4 to listOf("april", "apr", "aprail", "अप्रैल", "अप्रेल"),
        5 to listOf("may", "मई"),
        6 to listOf("june", "jun", "joon", "जून"),
        7 to listOf("july", "jul", "julai", "जुलाई"),
        8 to listOf("august", "aug", "agast", "agust", "अगस्त"),
        9 to listOf("september", "sept", "sep", "sitambar", "sitamber", "sitambr", "सितंबर", "सितम्बर"),
        10 to listOf("october", "oct", "aktubar", "aktoobar", "october", "अक्टूबर", "अक्तूबर"),
        11 to listOf("november", "nov", "navambar", "navember", "navambr", "नवंबर", "नवम्बर"),
        12 to listOf("december", "dec", "disambar", "disember", "disambr", "दिसंबर", "दिसम्बर"),
    )

    // ---- number words (1..12) used with units ("in three days", "do din mein", "paanch baje") ----

    val NUMBER_WORDS: Table = table(
        1 to listOf("one", "ek", "एक"),
        2 to listOf("two", "do", "दो"),
        3 to listOf("three", "teen", "tin", "तीन"),
        4 to listOf("four", "char", "chaar", "चार"),
        5 to listOf("five", "paanch", "panch", "paach", "pach", "पांच", "पाँच"),
        6 to listOf("six", "chhe", "chhah", "chheh", "chah", "cheh", "che", "छह", "छः", "छे", "छ"),
        7 to listOf("seven", "saat", "सात"),
        8 to listOf("eight", "aath", "आठ"),
        9 to listOf("nine", "nau", "नौ"),
        10 to listOf("ten", "das", "दस"),
        11 to listOf("eleven", "gyarah", "gyaarah", "giyarah", "ग्यारह"),
        12 to listOf("twelve", "barah", "baarah", "बारह"),
    )

    // ---- duration units: 1 minute, 2 hour, 3 day, 4 week, 5 month ----

    const val U_MIN = 1
    const val U_HOUR = 2
    const val U_DAY = 3
    const val U_WEEK = 4
    const val U_MONTH = 5

    val UNITS_EN: Table = table(
        U_MIN to listOf("minutes", "minute", "mins", "min"),
        U_HOUR to listOf("hours", "hour", "hrs", "hr"),
        U_DAY to listOf("days", "day"),
        U_WEEK to listOf("weeks", "week"),
        U_MONTH to listOf("months", "month"),
    )

    val UNITS_HI: Table = table(
        U_MIN to listOf("minute", "min", "मिनट"),
        U_HOUR to listOf("ghante", "ghanta", "ghnte", "ghantey", "घंटे", "घंटा", "घण्टे", "घण्टा"),
        U_DAY to listOf("din", "dino", "दिन"),
        U_WEEK to listOf("hafte", "hafta", "haftey", "week", "saptah", "हफ्ते", "हफ्ता", "सप्ताह"),
        U_MONTH to listOf("mahine", "mahina", "mahiney", "महीने", "महीना"),
    )

    /** After a Hindi duration: "3 din mein/baad/tak". */
    val AFTER_WORDS: String = alt("mein", "me", "mai", "baad", "bad", "ke baad", "ke andar", "tak", "में", "बाद", "के बाद", "के अंदर", "तक")
    val AGO_WORDS: String = alt("pehle", "pahle", "pehle", "पहले")

    // ---- day parts ----

    enum class Part(val defaultHour: Int) { MORNING(9), AFTERNOON(14), EVENING(18), NIGHT(21), EOD(18) }

    val PARTS: Table = table(
        Part.MORNING.ordinal to listOf("morning", "subah", "subha", "suba", "savere", "sawere", "सुबह", "सवेरे"),
        Part.AFTERNOON.ordinal to listOf("afternoon", "dopahar", "dophar", "dupahar", "dopehar", "दोपहर"),
        Part.EVENING.ordinal to listOf("evening", "shaam", "shaam", "sham", "saanjh", "शाम", "संध्या"),
        Part.NIGHT.ordinal to listOf("night", "raat", "raatri", "रात", "रात्रि"),
    )

    fun partOf(word: String): Part? = PARTS.lookup(word)?.let { Part.entries[it] }

    // ---- modifiers before a weekday / "week" / "month" ----

    val NEXT_WORDS: String = alt(
        "next", "coming", "upcoming", "agle", "agla", "agli", "aane wale", "aane wala", "aane wali", "अगले", "अगला", "अगली", "आने वाले", "आने वाला",
    )
    val THIS_WORDS: String = alt("this", "iss", "इस")
    val LAST_WORDS: String = alt("last", "past", "previous", "pichle", "pichhle", "pichla", "pichhla", "पिछले", "पिछला", "बीते")

    val WEEK_WORDS: String = alt("week", "hafte", "hafta", "haftey", "saptah", "हफ्ते", "हफ्ता", "सप्ताह")
    val MONTH_WORDS: String = alt("month", "mahine", "mahina", "mahiney", "महीने", "महीना")

    // ---- relative day words ----

    val TODAY: String = alt("today", "2day", "todays", "aaj", "आज")
    val TOMORROW: String = alt("tomorrow", "tomorow", "tommorow", "tommorrow", "tomorro", "2morrow", "2mrw", "tmrw", "tmrrw", "tmw")
    val YESTERDAY: String = alt("yesterday", "yesterdy", "yday")
    val DAY_AFTER_TOMORROW: String = alt("day after tomorrow", "day after tmrw", "overmorrow")
    val DAY_BEFORE_YESTERDAY: String = alt("day before yesterday")
    /** Hindi "kal": tomorrow or yesterday. */
    val KAL: String = alt("kal", "कल")
    /** Hindi "parso": day after tomorrow or day before yesterday. */
    val PARSO: String = alt("parso", "parson", "parsoo", "parsu", "parsun", "परसों", "परसो")

    // ---- clock words ----

    val BAJE: String = alt("baje", "bajey", "bje", "baj", "bajkar", "बजे", "बजकर")
    /** Fractions before the hour: saade paanch = 5:30, sawa = x:15, paune = (x-1):45. */
    val FRACTIONS: Table = table(
        30 to listOf("sadhe", "saade", "sade", "saadhe", "साढ़े", "साढे"),
        15 to listOf("sawa", "sava", "सवा"),
        45 to listOf("paune", "poune", "paun", "पौने"),
    )
    val DEDH_DHAI: Table = table(
        90 to listOf("dedh", "डेढ़", "डेढ"),
        150 to listOf("dhai", "dhaai", "ढाई"),
    )
    /** Connectors between a day part and the hour ("shaam ko 5 baje"). */
    val PART_CONNECTORS: String = alt("ko", "me", "mein", "mai", "ke baad", "k", "को", "में")

    // ---- connectors that may sit between a date and a time ("tomorrow at 5", "kal ko 5 baje", "Friday, 5pm") ----

    val DATE_TIME_CONNECTORS: Regex = Regex(
        "^[ \\t]*(?:[,@|-]|[\u2013\u2014]|(?:at|on|by|around|before|after|from|ko|tak|se|ke|pe|par|mein|me|of|को|तक|से|के|पर|में)(?![\\p{L}\\p{M}]))?[ \\t]*,?[ \\t]*$",
        RegexOption.IGNORE_CASE,
    )
}
