package io.github.namanwtf.engram.ui.common

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.GistRules
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SearchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A list's own fallbacks (no title or summary made by the rules: a local-only capture, one not read yet, or a secret one whose summary
 * is left empty on purpose) never show a one-time or login code, in ASCII or Devanagari digits (D411).
 */
class SecretLinesTest {
    private fun item(text: String, autoTitle: String = "", autoSummary: String = "") = Item(
        id = "i", kind = ItemKind.NOTE, source = CaptureSource.SHARE, createdAt = 0, updatedAt = 0, title = "", text = text, dueAt = null,
        sensitivity = Sensitivity.SENSITIVE, direction = Direction.INCOMING, sender = null, app = null, thread = null, state = "active",
        autoTitle = autoTitle, autoSummary = autoSummary,
    )

    @Test fun theSummaryUnderTheSecretTitleNeverFallsBackToTheCode() {
        for (code in listOf("482913", "४८२९१३")) {
            val i = item("Hi Riya\nYour OTP is $code\nValid for 10 minutes", autoTitle = GistRules.SECRET_TITLE)
            assertEquals(GistRules.SECRET_TITLE, i.displayTitle())
            assertFalse(i.displaySummary(), i.displaySummary().contains(code))
            assertEquals("", i.preview())
        }
    }

    @Test fun aFirstLineHoldingTheCodeIsNotTheHeadline() {
        for (code in listOf("482913", "४८२९१३")) {
            val i = item("Your OTP is $code\nValid for 10 minutes")
            assertEquals(GistRules.SECRET_TITLE, i.displayTitle())
            assertEquals(GistRules.SECRET_TITLE, i.headline())
        }
    }

    @Test fun aSearchHitsMatchedWordsNeverShowTheCode() {
        val i = item("Hi Riya\nYour OTP is ४८२९१३\nValid for 10 minutes")
        assertNull(SearchHit(i, 1.0, "Your [OTP] is ४८२९१३", listOf("words match")).shownSnippet())
        assertEquals("Order AB12CD shipped", SearchHit(item("Order AB12CD shipped"), 1.0, "Order [AB12CD] shipped", emptyList()).shownSnippet())
    }

    @Test fun aTextWithNoSecretKeepsItsLines() {
        val i = item("Order AB12CD shipped\nArrives Friday")
        assertEquals("Order AB12CD shipped", i.headline())
        assertEquals("Arrives Friday", i.preview())
    }
}
