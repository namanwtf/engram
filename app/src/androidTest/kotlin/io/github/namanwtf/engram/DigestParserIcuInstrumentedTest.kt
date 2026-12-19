package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.namanwtf.engram.core.ai.DigestParser
import io.github.namanwtf.engram.core.ai.DigestParserCases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [DigestParser] on the phone, where `kotlin.text.Regex` is Android's ICU engine rather than the JVM's (D397): the same cases as
 * `DigestParserTest.theEngineSensitiveCasesHoldOnTheJvm`, read from [DigestParserCases], so a pattern that relies on an engine's own
 * idea of a word, a digit, a space or a letter's case fails here even when the JVM test passes. Pure function calls: no setup.
 */
@RunWith(AndroidJUnit4::class)
class DigestParserIcuInstrumentedTest {
    @Test fun refusedCasesAreRefusedUnderIcu() {
        for (r in DigestParserCases.REFUSED) assertNull(r, DigestParser.parse(r))
    }

    @Test fun acceptedCasesAreReadUnderIcuWithTheirJoiners() {
        for (ok in DigestParserCases.ACCEPTED) {
            val d = DigestParser.parse(ok)
            assertNotNull(ok, d)
            d!!
            val kept = (listOf(d.title, d.summary) + d.todos).joinToString("\n")
            for (joiner in listOf('\u200D', '\u200C')) assertEquals(ok, ok.count { it == joiner }, kept.count { it == joiner })
        }
    }
}
