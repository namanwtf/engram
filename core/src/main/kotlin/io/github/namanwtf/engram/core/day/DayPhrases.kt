package io.github.namanwtf.engram.core.day

/**
 * The words of a day's header sentence, one phrase per clause ([DaySummary.sentence] puts them together). Plain templates: the app
 * gives its own, made from string resources, so the sentence follows the phone's language (Hindi can be added there); [English] is
 * the same text for tests and for anything outside the app.
 */
interface DayPhrases {
    /** "At Home and Work." / "At Home and 2 other places." / "At 2 places." */
    fun places(named: List<String>, others: Int): String
    /** "Met Asha and Ravi." / "Met Asha, Ravi, Meera and 2 others." */
    fun met(names: List<String>, more: Int): String
    /** "3 calls." / "3 calls, 1 missed." */
    fun calls(n: Int, missed: Int): String
    /** "2 promises." */
    fun promises(n: Int): String
    /** "14 things kept." */
    fun kept(n: Int): String
    /** "Nothing kept on this day." */
    fun nothing(): String

    object English : DayPhrases {
        override fun places(named: List<String>, others: Int): String = when {
            named.isEmpty() -> "At ${plural(others, "place", "places")}."
            others == 0 -> "At ${list(named)}."
            else -> "At ${list(named + plural(others, "other place", "other places"))}."
        }

        override fun met(names: List<String>, more: Int): String =
            "Met ${list(if (more > 0) names + plural(more, "other", "others") else names)}."

        override fun calls(n: Int, missed: Int): String =
            plural(n, "call", "calls") + (if (missed > 0) ", $missed missed" else "") + "."

        override fun promises(n: Int): String = plural(n, "promise", "promises") + "."

        override fun kept(n: Int): String = plural(n, "thing", "things") + " kept."

        override fun nothing(): String = "Nothing kept on this day."

        private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

        /** "A", "A and B", "A, B and C". */
        fun list(xs: List<String>): String = when (xs.size) {
            0 -> ""
            1 -> xs[0]
            else -> xs.dropLast(1).joinToString(", ") + " and " + xs.last()
        }
    }
}
