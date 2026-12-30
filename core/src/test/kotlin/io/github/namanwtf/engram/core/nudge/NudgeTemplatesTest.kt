package io.github.namanwtf.engram.core.nudge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed per-kind wording (spec 5.1, 6.8): no captured text in an instruction, at most one cleaned display name in a title. */
class NudgeTemplatesTest {

    private val known = listOf(
        "birthday", "anniversary", "followup", "free", "promise", "todo",
        "event", "trip", "booking", "deadline", "expiry", "delivery", "routine", "price",
    )
    private val namedKinds = listOf("birthday", "anniversary", "followup", "free", "promise")

    @Test fun aMessageKindPutsTheRecipientNameInTheTitle() {
        val t = NudgeTemplates.titleFor("birthday", "Asha")!!
        assertTrue("the display name is in the title: $t", t.contains("Asha"))
        assertFalse("the placeholder is gone", t.contains("{name}"))
    }

    @Test fun aMessageKindWithNoNameFallsBackToAPlainTitle() {
        val t = NudgeTemplates.titleFor("birthday")!!
        assertFalse(t.contains("{name}"))
        assertFalse("no leftover name", t.contains("Asha"))
        assertTrue(t.isNotBlank())
    }

    @Test fun aBriefKindNeverTakesAName() {
        assertFalse(NudgeTemplates.takesName("event"))
        val withName = NudgeTemplates.titleFor("event", "Asha")!!
        assertEquals(NudgeTemplates.titleFor("event"), withName)
        assertFalse("a brief title carries no name", withName.contains("Asha"))
    }

    @Test fun aNameIsCleanedAndCut() {
        val dirty = "A\u202Esha\u0000" + "x".repeat(200) // a direction override, a control char, then far past 60
        val t = NudgeTemplates.titleFor("followup", dirty)!!
        assertFalse("control characters are stripped", t.any { it == '\u0000' || it == '\u202E' })
        // the title is the fixed wording plus a name no longer than MAX_NAME
        val overhead = NudgeTemplates.titleFor("followup", "x")!!.length - 1
        assertTrue("the name is cut to MAX_NAME", t.length <= overhead + NudgeTemplates.MAX_NAME)
    }

    @Test fun aBlankOrAllControlNameFallsBackToPlain() {
        assertEquals(NudgeTemplates.titleFor("birthday"), NudgeTemplates.titleFor("birthday", "   "))
        assertEquals(NudgeTemplates.titleFor("birthday"), NudgeTemplates.titleFor("birthday", "\u0000\u202E"))
    }

    @Test fun placeIsNeverHandedToAtom() {
        assertNull(NudgeTemplates.titleFor("place"))
        assertNull(NudgeTemplates.titleFor("place", "Pune"))
        assertNull(NudgeTemplates.instructionFor("place"))
        assertFalse(NudgeTemplates.takesName("place"))
    }

    @Test fun anUnknownKindFallsBackToAGeneralBrief() {
        val t = NudgeTemplates.titleFor("something-new-42")!!
        val i = NudgeTemplates.instructionFor("something-new-42")!!
        assertTrue(t.isNotBlank())
        assertTrue(i.isNotBlank())
        assertFalse("a general reminder names no one", NudgeTemplates.takesName("something-new-42"))
    }

    @Test fun everyKnownKindHasTitleAndInstruction() {
        for (k in known) {
            assertTrue("title for $k", !NudgeTemplates.titleFor(k).isNullOrBlank())
            assertTrue("instruction for $k", !NudgeTemplates.instructionFor(k).isNullOrBlank())
        }
    }

    @Test fun noInstructionCarriesCapturedTextOrAPlaceholder() {
        for (k in known + "unknown-kind") {
            val i = NudgeTemplates.instructionFor(k)!!
            assertFalse("no name placeholder leaks into the instruction ($k)", i.contains("{name}"))
            // the instruction tells Atom to use the signal's facts, never embedding any itself
            assertTrue("the instruction defers to the signal ($k)", i.contains("signal"))
        }
    }

    @Test fun titlesAndInstructionsStayWithinTheWireCaps() {
        // spec 5.1: title <= 200, instruction <= 4000. A long name must not push a title over.
        val longName = "N".repeat(500)
        for (k in known + "unknown-kind") {
            assertTrue("title <= 200 for $k", NudgeTemplates.titleFor(k, longName)!!.length <= 200)
            assertTrue("instruction <= 4000 for $k", NudgeTemplates.instructionFor(k)!!.length <= 4_000)
        }
    }

    @Test fun onlyNamedKindsReportTakesName() {
        for (k in namedKinds) assertTrue("$k takes a name", NudgeTemplates.takesName(k))
        for (k in known - namedKinds.toSet()) assertFalse("$k takes no name", NudgeTemplates.takesName(k))
    }
}
