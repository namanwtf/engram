package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The People list must hold people, not the headings, UI labels, product names and OCR fragments that screen text and web captures are full
 * of (the cause of "Search", "Music", "Device Pairing", "Overture Maps", "Decembe", "Marketi" showing up as people). Two guards: the rules
 * never read a capitalised dictionary word as a person, and a bare capitalised guess (the weakest cue) is not trusted from a noisy source.
 */
class PeopleQualityTest {
    private fun StoreFixture.personNames() = store.graph.entities(EntityType.PERSON).map { it.name }

    /** Turns a capture source on (they are off until the person allows them) so a test may file a note from it. */
    private fun StoreFixture.allow(source: CaptureSource) = store.consents.set(source.wire, true)

    @Test fun capitalisedCommonWordsNeverBecomePeople() {
        val f = StoreFixture()
        // a typed note, the person's own prose: even here dictionary words are not people
        f.note("opened Search and Music then checked the Marketing and Sales reports")
        f.note("spoke to the Engineer and the Tester about Device Pairing")
        assertTrue(f.personNames().isEmpty(), "common words became people: ${f.personNames()}")
    }

    @Test fun realNameInATypedNoteStillBecomesAPerson() {
        val f = StoreFixture()
        f.note("did you see what Giang posted")
        assertEquals(listOf("Giang"), f.personNames())
    }

    @Test fun bareGuessFromAScreenshotIsNotAPerson() {
        val f = StoreFixture()
        // the same bare capitalised word is a person's own prose when typed, but only noise when OCR'd from a screen
        f.note("did you see what Giang posted", source = CaptureSource.MANUAL)
        assertEquals(listOf("Giang"), f.personNames())

        val f2 = StoreFixture()
        f2.allow(CaptureSource.SCREENSHOT)
        f2.note("did you see what Giang posted", source = CaptureSource.SCREENSHOT)
        assertTrue(f2.personNames().isEmpty(), "a bare screenshot guess became a person: ${f2.personNames()}")
    }

    @Test fun ocrFragmentsFromScreensDoNotPollutePeople() {
        val f = StoreFixture()
        f.allow(CaptureSource.SCREENSHOT)
        f.allow(CaptureSource.CAMERA)
        // words an OCR pass cut off mid-word ("December" -> "Decembe", "Marketing" -> "Marketi") look like bare names but must not land here
        f.note("Invoice dated Decembe 2026 from the Marketi team", source = CaptureSource.SCREENSHOT)
        f.note("Overture Maps layer and Device Pairing screen", source = CaptureSource.CAMERA)
        assertTrue(f.personNames().isEmpty(), "screen fragments became people: ${f.personNames()}")
    }

    @Test fun cuedNameFromAScreenshotStillBecomesAPerson() {
        val f = StoreFixture()
        f.allow(CaptureSource.SCREENSHOT)
        // a real cue (a chat sender line) is strong enough even from a screenshot: screenshots of chats are a real source of people
        f.note("Rahul: see you at 5", source = CaptureSource.SCREENSHOT)
        assertTrue("Rahul" in f.personNames(), "a cued name from a screenshot was dropped: ${f.personNames()}")
    }

    @Test fun longRealNamesAreStoredWhole() {
        val f = StoreFixture()
        // storage must not clip a name mid-word: a full multi-word name comes back intact
        f.note("met Priyadarshini Venkataraman today", source = CaptureSource.MANUAL)
        assertTrue("Priyadarshini Venkataraman" in f.personNames(), "a long name was clipped: ${f.personNames()}")
    }
}
