package io.github.namanwtf.engram.core.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Spec 2.4: the shared signal-id derivation that `memory.upcoming` and the nudge worker agree on. */
class SignalsTest {
    @Test fun theIdHasThePrefixAndLength() {
        val id = Signals.id("01ABC", "event", 20_800L)
        assertTrue(id.startsWith("sg_"))
        assertEquals(29, id.length) // sg_ + 26
    }

    @Test fun theIdIsDeterministic() = assertEquals(Signals.id("x", "event", 1L), Signals.id("x", "event", 1L))

    @Test fun sourceKindAndDayEachChangeTheId() {
        assertNotEquals(Signals.id("x", "event", 1L), Signals.id("y", "event", 1L))
        assertNotEquals(Signals.id("x", "event", 1L), Signals.id("x", "trip", 1L))
        assertNotEquals(Signals.id("x", "event", 1L), Signals.id("x", "event", 2L))
    }

    @Test fun theDayIsTakenInUtc() {
        assertEquals(0L, Signals.dayOf(0L)) // 1970-01-01T00:00Z
        assertEquals(1L, Signals.dayOf(86_400_000L)) // exactly one day later
        assertEquals(0L, Signals.dayOf(86_399_000L)) // still the first UTC day
    }

    @Test fun aGoldenValuePinsTheDerivation() {
        // an independent reference implementation; a change to the derivation would (rightly) break this and every stored signal id
        assertEquals("sg_VQ3P57C8S1Z11WWSJGPC8B0VFY", Signals.id("01ABC", "event", 20_800L))
    }
}
