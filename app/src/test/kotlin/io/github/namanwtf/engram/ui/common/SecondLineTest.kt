package io.github.namanwtf.engram.ui.common

import kotlin.test.assertEquals
import kotlin.test.Test

/** The grey line of a [CaptureRow] is left out when it only says the title again (D232). */
class SecondLineTest {
    @Test fun sameWordsAreDropped() {
        assertEquals("", secondLine("Riya asked about Friday", "Riya asked about Friday"))
        assertEquals("", secondLine("Riya asked about Friday", "  riya ASKED about friday "))
    }

    @Test fun aLineThatStartsWithTheTitleIsDropped() {
        assertEquals("", secondLine("Riya asked about Friday", "Riya asked about Friday dinner"))
        assertEquals("", secondLine(" Whiteboard ", "whiteboard from the planning call"))
    }

    @Test fun anythingElseStays() {
        assertEquals("Launch steps for January", secondLine("Whiteboard from the planning call", "Launch steps for January"))
        // the title in the middle of the line is new words around it
        assertEquals("I'll send the deck to Riya", secondLine("Riya", " I'll send the deck to Riya "))
        assertEquals("Riya", secondLine("Riya asked about Friday", "Riya"))
    }

    @Test fun anEmptyTitleKeepsTheLine() {
        assertEquals("a line", secondLine("  ", "a line"))
        assertEquals("", secondLine("Title", ""))
    }
}
