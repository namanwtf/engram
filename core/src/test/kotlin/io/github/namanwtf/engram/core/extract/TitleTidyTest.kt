package io.github.namanwtf.engram.core.extract

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** A title made from the words around a date: no marks of bold, no hole where the date was, no comma lost. Clock: Sat 12 Dec 2026, 10:00 IST. */
class TitleTidyTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun title(text: String) = RuleExtractor.digest(text, ExtractionContext(now, zone, Direction.SELF, null)).title.substringBefore(" ·")

    @Test fun boldWordsAfterTheDateAreShownPlain() {
        assertEquals("Launch at Toit", title("**Launch** on 20 Dec at **Toit**"))
    }

    @Test fun aDropWordKeepsItsComma() {
        assertEquals("Doctor, bring reports", title("Doctor appointment tomorrow at 5 pm, bring reports"))
    }

    @Test fun aDateThatEndsAClauseLeavesNoHole() {
        assertEquals("Password: expires, change it before then", title("Password: expires on 20 Dec, change it before then"))
    }
}
