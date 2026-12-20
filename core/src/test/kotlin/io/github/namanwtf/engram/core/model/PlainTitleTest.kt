package io.github.namanwtf.engram.core.model

import io.github.namanwtf.engram.core.ai.aiItem
import io.github.namanwtf.engram.core.extract.GistRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A capture's plain title until Atom writes one (D418): its first line, cut, and nothing a rule decided. */
class PlainTitleTest {
    private fun read(text: String) = RecognizedText("r", "i", "a", "ocr", text, 0.9f, "m", 0L)

    @Test fun theFirstLineAsItIsWritten() {
        assertEquals("Buy milk and eggs", PlainTitle.of(aiItem("i", "\n  Buy milk   and eggs \nalso call the plumber")))
        // a promise is not reworded, a date is not added: no rule runs
        assertEquals("I'll send the deck to Riya tomorrow", PlainTitle.of(aiItem("i", "I'll send the deck to Riya tomorrow")))
        assertEquals("कल सुबह 10 बजे डॉक्टर के पास जाना है", PlainTitle.of(aiItem("i", "कल सुबह 10 बजे डॉक्टर के पास जाना है\nरिपोर्ट साथ ले जाना")))
    }

    @Test fun aScreenshotIsNamedByTheTextReadFromIt() {
        val shot = aiItem("i", "").copy(recognized = listOf(read("IndiGo 6E 2134\nBLR → DEL")))
        assertEquals("IndiGo 6E 2134", PlainTitle.of(shot))
    }

    @Test fun thePersonsOwnTitleWinsAndNoWordsMeanNone() {
        assertEquals("", PlainTitle.of(aiItem("i", "Buy milk", title = "Groceries")))
        assertEquals("", PlainTitle.of(aiItem("i", "  \n ")))
    }

    @Test fun aLongLineIsCutAtASpace() {
        val t = PlainTitle.of(aiItem("i", "Remember to bring the signed lease, two photos and the deposit cheque to the society office"))
        assertTrue(t.endsWith("…") && t.length <= PlainTitle.MAX, t)
        assertTrue(t.removeSuffix("…").let { "Remember to bring the signed lease, two photos and the".startsWith(it) }, t)
        // one long word is cut where it must be, never inside a code point
        val emoji = PlainTitle.of(aiItem("i", "😀".repeat(80)))
        assertEquals(PlainTitle.MAX, emoji.codePointCount(0, emoji.length))
    }

    @Test fun aLineThatWouldShowACodeIsTheSecretTitle() {
        assertEquals(GistRules.SECRET_TITLE, PlainTitle.of(aiItem("i", "482913 is your OTP for login. Do not share it.")))
    }
}
