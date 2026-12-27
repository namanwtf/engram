package io.github.namanwtf.engram.core.nudge

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Spec 6.9: the stable nudge id and its per-person key. */
class NudgeIdTest {
    private val sig = "sg_4K2Q7A9B3C5D6E7F8G9H0JKM"
    private val day = 20_800L // an epoch-day

    @Test fun goldenValuesPinTheCrossDeviceContract() {
        // The exact derivation is part of the contract: the same nudge must get the same id on every device restored from the same
        // memory. These literals come from an independent reference implementation; a change to stable26 would (rightly) break them.
        assertEquals("n_CSGGWZMD40HEHF5R4JWW9VB645", NudgeId.of("sg_TEST", "event", 20_800L))
        assertEquals("n_EY94BFRA9YEAH4NGW5ZRAE0YBB", NudgeId.of("sg_TEST", "event", 20_800L, NudgeId.personKey("Asha", "+9198")))
    }

    @Test fun hasThePrefixAndLength() {
        val id = NudgeId.of(sig, "event", day)
        assertTrue(id.startsWith("n_"), id)
        assertEquals(28, id.length, "n_ + 26 characters")
        assertTrue(id.drop(2).all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" }, "Crockford base 32")
    }

    @Test fun isDeterministicAcrossCalls() {
        assertEquals(NudgeId.of(sig, "event", day, "asha"), NudgeId.of(sig, "event", day, "asha"), "same inputs, same id (stable across a restore)")
    }

    @Test fun eachOfSignalKindDayAndPersonChangesTheId() {
        val base = NudgeId.of(sig, "event", day)
        assertNotEquals(base, NudgeId.of("sg_OTHER", "event", day), "a different signal")
        assertNotEquals(base, NudgeId.of(sig, "trip", day), "a different kind")
        assertNotEquals(base, NudgeId.of(sig, "event", day + 1), "a different day")
        assertNotEquals(base, NudgeId.of(sig, "event", day, NudgeId.personKey("Asha")), "split to a person differs from the whole-signal nudge")
    }

    @Test fun perPersonNudgesAreDistinctButOrderIndependent() {
        val a = NudgeId.of(sig, "birthday", day, NudgeId.personKey("Asha", "+9198"))
        val b = NudgeId.of(sig, "birthday", day, NudgeId.personKey("Ravi", "+9199"))
        assertNotEquals(a, b, "two recipients, two nudge ids")
        // the same person keeps one id whatever their place in people
        assertEquals(a, NudgeId.of(sig, "birthday", day, NudgeId.personKey("Asha", "+9198")))
    }

    @Test fun personKeyFoldsPhoneAndEmailAndIgnoresCaseAndSpace() {
        assertEquals(NudgeId.personKey("Asha", "+9198"), NudgeId.personKey(" asha ", " +9198 "), "space and case do not count")
        assertNotEquals(NudgeId.personKey("Asha", "+9198"), NudgeId.personKey("Asha"), "a phone in the signal distinguishes two same-named people")
        assertNotEquals(NudgeId.personKey("Asha", email = "a@x.com"), NudgeId.personKey("Asha", email = "b@x.com"), "the email is folded in")
        assertEquals(NudgeId.personKey("Asha"), NudgeId.personKey("Asha", null, null), "an absent field folds in as empty")
    }

    @Test fun nameOnlyRecipientsAreNotDistinguished() {
        // Documented limitation (spec 2.4: no contacts permission, so name-only people are common): two different name-only "David"s
        // share a key, so the per-person split layer (spec 5.3) must guard against collapsing them. See NudgeId.personKey's doc.
        assertEquals(
            NudgeId.of(sig, "birthday", day, NudgeId.personKey("David")),
            NudgeId.of(sig, "birthday", day, NudgeId.personKey("David")),
        )
    }

    @Test fun aStraySeparatorInAFieldCannotAliasTwoPeople() {
        // A malformed phone/email holding the field separator must not shift boundaries so two different people collide.
        assertNotEquals(NudgeId.personKey("asha", "123", "x|y"), NudgeId.personKey("asha", "123|x", "y"))
    }

    @Test fun personKeyIsLocaleInvariant() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr")) // Turkish dotted-I: a locale-sensitive lowercase would diverge
            val turkish = NudgeId.personKey("İstanbul")
            Locale.setDefault(Locale.ROOT)
            assertEquals(NudgeId.personKey("İstanbul"), turkish, "the key must not depend on the device locale")
        } finally {
            Locale.setDefault(prev)
        }
    }
}
