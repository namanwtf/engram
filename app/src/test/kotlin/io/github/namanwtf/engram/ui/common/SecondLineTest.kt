package io.github.namanwtf.engram.ui.common

import kotlin.test.Test
import kotlin.test.assertEquals

/** The grey line of a [CaptureRow] does not say its title again, and keeps whatever it adds (D232). */
class SecondLineTest {
    @Test fun sameWordsAreDropped() {
        assertEquals("", secondLine("Riya asked about Friday", "Riya asked about Friday"))
        assertEquals("", secondLine("Riya asked about Friday", "  riya ASKED about friday "))
    }

    @Test fun aLineThatGoesOnShowsTheRest() {
        assertEquals("get the book she mentioned", secondLine("Riya's birthday next week", "Riya's birthday next week: get the book she mentioned"))
        assertEquals("dinner", secondLine("Riya asked about Friday", "Riya asked about Friday dinner"))
        assertEquals("from the planning call", secondLine(" Whiteboard ", "whiteboard from the planning call"))
        assertEquals("Are we still on?", secondLine("Riya", "Riya — Are we still on?"))
        assertEquals("by Thursday", secondLine("Send the deck", "Send the deck, - by Thursday"))
    }

    @Test fun onlyJoiningMarksLeftIsNoLine() {
        assertEquals("", secondLine("Riya asked about Friday", "Riya asked about Friday: "))
        assertEquals("", secondLine("Riya", "Riya – , —"))
    }

    @Test fun theTitleMustEndAtAWordsEnd() {
        assertEquals("Riyadh trip booked", secondLine("Riya", "Riyadh trip booked"))
        assertEquals("Payment due Friday", secondLine("Pay", "Payment due Friday"))
        assertEquals("Pay2 card", secondLine("Pay", "Pay2 card"))
    }

    @Test fun anApostropheGoesOnWithTheWord() {
        assertEquals("Riya's flight lands at 6", secondLine("Riya", "Riya's flight lands at 6"))
        assertEquals("Riya’s flight lands at 6", secondLine("Riya", "Riya’s flight lands at 6"))
    }

    @Test fun aFullStopGoesOnWithTheWord() {
        assertEquals("Dr. Rao called", secondLine("Dr", "Dr. Rao called"))
        // a title that ends with its own full stop still ends at a word's end
        assertEquals("Rao called", secondLine("Dr.", "Dr. Rao called"))
    }

    @Test fun aSnippetCutShortInsideTheTitleIsDropped() {
        assertEquals("", secondLine("Riya asked about Friday", "Riya asked about…"))
        assertEquals("", secondLine("Riya asked about Friday", " riya ASKED … "))
        // cut short, but not inside the title: it stays
        assertEquals("Mom asked about…", secondLine("Riya asked about Friday", "Mom asked about…"))
        assertEquals("…", secondLine("Riya", "…"))
    }

    @Test fun anythingElseStays() {
        assertEquals("Launch steps for January", secondLine("Whiteboard from the planning call", "Launch steps for January"))
        assertEquals("I'll send the deck to Riya", secondLine("Riya", " I'll send the deck to Riya "))
        assertEquals("Riya", secondLine("Riya asked about Friday", "Riya"))
    }

    @Test fun anEmptyTitleKeepsTheLine() {
        assertEquals("a line", secondLine("  ", "a line"))
        assertEquals("", secondLine("Title", ""))
    }
}
