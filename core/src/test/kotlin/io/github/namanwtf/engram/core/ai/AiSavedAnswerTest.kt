package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiSavedAnswerTest {
    private fun save(f: StoreFixture, personal: Boolean, question: String = "when is the dinner?"): String {
        val c = AiEligibility.savedAnswer(question, "Saturday at 8", "from Atom", "io.github.namanwtf.atom", personal, f.clock)
        return (f.store.capture(c) as CaptureResult.Stored).itemId
    }

    @Test fun anAnswerMadeFromPersonalItemsStaysPersonalWhenSaved() {
        val f = StoreFixture()
        val message = f.note("Dinner at ours on Saturday, 8?", direction = Direction.INCOMING, sender = "Asha")
        val sources = f.store.itemsByIds(listOf(message))
        val personal = sources.any(AiEligibility::isPersonal)
        assertTrue(personal)
        val saved = f.store.itemsByIds(listOf(save(f, personal))).single()
        assertTrue(AiEligibility.isPersonal(saved))
        // with "Include personal items" off, the saved answer is not sent again
        assertFalse(AiEligibility.mayUse(saved, AiSettings(AiMode.ON_DEVICE, includePersonal = false)))
        assertTrue(AiEligibility.mayUse(saved, AiSettings(AiMode.ON_DEVICE, includePersonal = true)))
        // and it is still a plain note: no person was made of it, it went through the normal capture path
        assertEquals(null, saved.sender)
        assertEquals(Direction.SELF, saved.direction)
        assertEquals(CaptureSource.MANUAL, saved.source)
    }

    @Test fun anAnswerMadeFromTheOwnNotesIsNotPersonal() {
        val f = StoreFixture()
        val saved = f.store.itemsByIds(listOf(save(f, personal = false))).single()
        assertFalse(AiEligibility.isPersonal(saved))
        assertTrue(AiEligibility.mayUse(saved, AiSettings(AiMode.ON_DEVICE)))
        assertTrue(saved.text.endsWith("from Atom"))
    }

    @Test fun theTitleIsCutOnAWholeCharacter() {
        val question = "a".repeat(AiEligibility.MAX_TITLE_CHARS - 2) + "😀😀 more"
        val c = AiEligibility.savedAnswer(question, "x", "from Atom", "p", false, 0)
        assertTrue(c.title.length <= AiEligibility.MAX_TITLE_CHARS)
        val t = c.title
        for (i in t.indices) {
            if (Character.isHighSurrogate(t[i])) assertTrue(i + 1 < t.length && Character.isLowSurrogate(t[i + 1]), "lone high surrogate in '$t'")
            if (Character.isLowSurrogate(t[i])) assertTrue(i > 0 && Character.isHighSurrogate(t[i - 1]), "lone low surrogate in '$t'")
        }
        // a plain take(120) would have split the first emoji here
        assertTrue(Character.isHighSurrogate(question.take(AiEligibility.MAX_TITLE_CHARS - 1).last()))
    }
}
