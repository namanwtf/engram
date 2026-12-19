package io.github.namanwtf.engram.core.ai

/**
 * Answers whose reading by [DigestParser] could differ between the JVM of the unit tests and Android's ICU regex engine (`\b`, `\d`,
 * `\s`, case folding and the Unicode classes are ASCII on one and Unicode on the other, D397). The JVM test (`DigestParserTest`) and
 * the instrumented test on a device (`DigestParserIcuInstrumentedTest`) both run these same lists, so the two cannot drift.
 *
 * Test data, kept in main only so that both test source sets can read it without a shared test module; nothing in the app uses it,
 * so the release build's shrinker drops it.
 */
object DigestParserCases {
    private fun todo(what: String) = "Title: Prize\nSummary: You won.\nTo-do: $what"

    /** Each must be refused whole: an address in any script, a scheme in any case or width, a hidden secret, a data URL. */
    val REFUSED: List<String> = listOf(
        todo("Open refünd.com/claim"),
        todo("Open amazón.in/pay"),
        todo("Open café.com"),
        todo("Open evil.भारत"),
        todo("Open भुगतान.com/claim"),
        todo("Open pay.рф"),
        todo("Open evil\u3002com/claim"),
        todo("Open HtTpS://evil"),
        todo("Open upi\uFF1Apay"),
        "Title: Login\nSummary: The passw\u0585rd is hunter2",
        "Title: Bank\nSummary: Your account is blocked.\nTo-do: Send the 0TP 482913",
        todo("Open data: text/html,<b>x</b>"),
        // a "-", "_" or a lone mark before an address is no word edge (the review of PR 59)
        todo("Open -evil.com"),
        todo("Open _evil.com"),
        todo("Open \u0301evil.com"),
        todo("Open -192.168.1.1"),
        todo("Call -tel:+919999999999"),
        todo("Open \u0301www.evil"),
        todo("Pay x_upi:pay"),
        todo("Open evil_pay.com"),
    )

    /** Each must be read: amounts, units, Hindi and Hinglish sentences, a Devanagari conjunct with its joiner, a file name. */
    val ACCEPTED: List<String> = listOf(
        "Title: Rent\nSummary: Riya asked for Rs.18,000 by the 5th.",
        "Title: Vitamins\nSummary: Take 500µg of vitamin B12 daily.",
        "Title: खाना\nSummary: खाना खाया. फिर सो गए।",
        "Title: Kal\nSummary: Kaam ho gaya. Kal milte hain!",
        "Title: क्\u200Dष\nSummary: श्\u200Cरी ने कहा कि ठीक है।\nTo-do: क्\u200Dष देखना",
        "Title: Sales review\nSummary: File: report.pdf. The data: sales rose.",
        "Title: Dinner\nSummary: Dinner at 9.30pm, then home by 11.",
    )
}
