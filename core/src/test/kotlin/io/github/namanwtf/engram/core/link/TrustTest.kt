package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrustTest {
    private val a = "aa".repeat(32)
    private val b = "bb".repeat(32)
    private val c = "cc".repeat(32)
    private val g = DataClass.READ_GENERAL
    private val p = DataClass.READ_PERSONAL
    private val w = DataClass.WRITE

    private val policy = TrustPolicy(
        listOf(
            PinnedApp("one", "com.suite.one", setOf(a), setOf(g, p, w)),
            PinnedApp("two", "com.suite.two", setOf(a), setOf(g, DataClass.CARDS)),
            PinnedApp("rotating", "com.suite.rot", setOf(a, b), setOf(g)),
            PinnedApp("unbuilt", "com.suite.unbuilt", emptySet(), DataClass.all.toSet()),
        ),
    )

    @Test fun aSharedUidGetsOnlyWhatEveryMatchedEntryAllows() {
        val both = Caller(1, listOf(CallerPackage("com.suite.one", setOf(a)), CallerPackage("com.suite.two", setOf(a))))
        val e = assertNotNull(policy.pinnedEntry(both))
        assertEquals(setOf(g), e.classes, "the intersection of {general, personal, write} and {general, cards}")
        assertEquals(setOf(a), e.certSha256)
    }

    @Test fun aSharedUidWithOneUnpinnedPackageIsNotPinned() {
        val mixed = Caller(1, listOf(CallerPackage("com.suite.one", setOf(a)), CallerPackage("com.other.app", setOf(a))))
        assertNull(policy.pinnedEntry(mixed))
        val wrongKey = Caller(1, listOf(CallerPackage("com.suite.one", setOf(a)), CallerPackage("com.suite.two", setOf(c))))
        assertNull(policy.pinnedEntry(wrongKey))
    }

    @Test fun everySignerOfAMultiSignerPackageMustBePinned() {
        assertNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.one", setOf(a, c))))), "one unpinned signer is enough to refuse")
        assertNotNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.rot", setOf(a, b))))), "both signers pinned")
        assertNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.one", emptySet())))), "no certificate at all")
    }

    @Test fun twoPinnedFingerprintsAllowAKeyRotation() {
        assertNotNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.rot", setOf(a))))))
        assertNotNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.rot", setOf(b))))))
        assertNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.rot", setOf(c))))))
    }

    @Test fun anEntryWithoutAFingerprintNeverMatches() {
        assertNull(policy.pinnedEntry(Caller(1, listOf(CallerPackage("com.suite.unbuilt", setOf(a))))))
    }

    @Test fun standingTellsTheRealAppFromAnImpersonator() {
        assertTrue(policy.standing("com.suite.one", setOf(a)) is PinnedStanding.Genuine)
        assertEquals("one", (policy.standing("com.suite.one", setOf(c)) as PinnedStanding.Impersonator).app.name)
        assertTrue(policy.standing("com.suite.one", emptySet()) is PinnedStanding.Impersonator, "a pinned name with no readable certificate is not the app")
        assertTrue(policy.standing("com.suite.one", setOf(a, c)) is PinnedStanding.Impersonator)
        assertTrue(policy.standing("com.suite.rot", setOf(b)) is PinnedStanding.Genuine)
        assertTrue(policy.standing("com.other.app", setOf(c)) is PinnedStanding.Other)
        assertTrue(policy.standing("com.suite.unbuilt", setOf(c)) is PinnedStanding.Other, "nothing to compare with: an ordinary app the user may approve")
    }

    // ---- fingerprints ----------------------------------------------------------------------------------------------------

    @Test fun fingerprintNormalize() {
        val hex = "0123456789abcdef".repeat(4)
        assertEquals(hex, Fingerprint.normalize(hex))
        assertEquals(hex, Fingerprint.normalize(hex.uppercase()))
        assertEquals(hex, Fingerprint.normalize(hex.chunked(2).joinToString(":").uppercase()))
        assertEquals(hex, Fingerprint.normalize("  " + hex.chunked(4).joinToString(" ") + "\n"))
        assertNull(Fingerprint.normalize(null))
        assertNull(Fingerprint.normalize(""))
        assertNull(Fingerprint.normalize(hex.drop(1)))
        assertNull(Fingerprint.normalize(hex + "0"))
        assertNull(Fingerprint.normalize("g".repeat(64)))
        assertNull(Fingerprint.normalize(hex.replaceRange(10, 11, "-")))
    }

    @Test fun theWholeFingerprintIsShownInTwoLines() {
        val hex = "0123456789abcdef".repeat(4)
        val lines = Fingerprint.twoLines(hex.uppercase())
        assertEquals(2, lines.size)
        assertEquals("0123 4567 89ab cdef 0123 4567 89ab cdef", lines[0])
        assertEquals(hex, lines.joinToString("").replace(" ", ""), "nothing is cut")
        assertEquals(emptyList(), Fingerprint.twoLines("abc"))
    }

    // ---- callers -------------------------------------------------------------------------------------------------------

    @Test fun aCallerWhoseCertificateLookupFailsIsUnidentified() {
        val certs = mapOf("com.x.one" to setOf(a), "com.x.two" to setOf(a))
        fun resolve(names: List<String>?, lookup: (String) -> Set<String>?) = CallerResolver.resolve(7, names, lookup)

        assertEquals(listOf("com.x.one", "com.x.two"), resolve(listOf("com.x.two", "com.x.one")) { certs[it] }.packages.map { it.packageName })
        assertTrue(resolve(listOf("com.x.one", "com.x.gone")) { certs[it] }.packages.isEmpty(), "one package that cannot be read: nobody is identified")
        assertTrue(resolve(listOf("com.x.one", "com.x.two")) { if (it == "com.x.two") throw IllegalStateException("boom") else certs[it] }.packages.isEmpty())
        assertTrue(resolve(listOf("com.x.one")) { emptySet() }.packages.isEmpty(), "an empty certificate list is a failure, not a match")
        assertTrue(resolve(null) { certs[it] }.packages.isEmpty())
        assertTrue(resolve(emptyList()) { certs[it] }.packages.isEmpty())
        assertEquals("uid:7", resolve(null) { certs[it] }.label)
        // and an unidentified caller is never pinned, however its UID is shared
        assertNull(policy.pinnedEntry(resolve(listOf("com.suite.one", "com.suite.gone")) { if (it == "com.suite.one") setOf(a) else null }))
    }

    // ---- consents ------------------------------------------------------------------------------------------------------

    private fun consents(f: StoreFixture) = LinkConsents(f.db) { f.clock }
    private fun granted(f: StoreFixture) = consents(f).granted("com.x.app", setOf(a))

    @Test fun approvingAReadClassAlsoApprovesTheOnesBelowIt() {
        val f = StoreFixture()
        consents(f).grant("com.x.app", a, DataClass.READ_SENSITIVE)
        assertEquals(setOf(g, p, DataClass.READ_SENSITIVE), granted(f))
        val h = StoreFixture()
        consents(h).grant("com.x.app", a, p)
        assertEquals(setOf(g, p), granted(h))
        val k = StoreFixture()
        consents(k).grant("com.x.app", a, g)
        consents(k).grant("com.x.app", a, w)
        assertEquals(setOf(g, w), granted(k), "write is its own class")
    }

    @Test fun revokingAReadClassAlsoRevokesTheOnesAboveIt() {
        val f = StoreFixture()
        consents(f).grant("com.x.app", a, DataClass.READ_SENSITIVE)
        consents(f).grant("com.x.app", a, w)
        consents(f).revoke("com.x.app", p)
        assertEquals(setOf(g, w), granted(f), "personal and sensitive are off, general stays")
        consents(f).revoke("com.x.app", g)
        assertEquals(setOf(w), granted(f))
        assertEquals(setOf(g, p, DataClass.READ_SENSITIVE), consents(f).denied("com.x.app"))
        // turning personal back on brings general with it, not sensitive
        consents(f).grant("com.x.app", a, p)
        assertEquals(setOf(g, p, w), granted(f))
        assertEquals(setOf(DataClass.READ_SENSITIVE), consents(f).denied("com.x.app"))
    }

    @Test fun refusingAReadClassRefusesTheOnesAboveIt() {
        val f = StoreFixture()
        consents(f).deny("com.x.app", a, p)
        assertEquals(emptySet(), granted(f))
        assertEquals(setOf(p, DataClass.READ_SENSITIVE), consents(f).denied("com.x.app"))
        assertEquals(listOf(a), consents(f).list().map { it.certSha256 }.distinct())
    }

    @Test fun grantsReadExactlyOneClassPerSensitivity() {
        val gr = Grants(null, setOf(g, DataClass.READ_SENSITIVE), emptySet())
        assertTrue(gr.canRead(Sensitivity.GENERAL))
        assertTrue(!gr.canRead(Sensitivity.PERSONAL), "no hierarchy is guessed: sensitive does not stand in for personal")
        assertTrue(gr.canRead(Sensitivity.SENSITIVE))
        assertEquals(setOf(Sensitivity.GENERAL, Sensitivity.SENSITIVE), gr.readable)
    }

    // ---- what the approval screen shows of another app --------------------------------------------------------------------

    @Test fun aLabelIsMadeSafeAndShort() {
        assertEquals("Maps", LinkDisplay.safeLabel("Maps", "x"))
        assertEquals("Valence Bank", LinkDisplay.safeLabel("Valence‮ ​Bank", "x"), "bidi override and zero-width characters are removed")
        assertEquals("a b", LinkDisplay.safeLabel("a\n\n\tb", "x"), "control characters and newlines go")
        assertEquals("ab", LinkDisplay.safeLabel("a b", "x"))
        assertEquals("a b", LinkDisplay.safeLabel("a          b", "x"), "runs of spaces become one")
        assertEquals("pkg.name", LinkDisplay.safeLabel("‮⁦ \n", "pkg.name"), "nothing left: the fallback")
        assertEquals("pkg.name", LinkDisplay.safeLabel(null, "pkg.name"))
        assertEquals("pkg.name", LinkDisplay.safeLabel("", "pkg.name"))
        val long = LinkDisplay.safeLabel("w".repeat(500), "x")
        assertEquals(40, long.length)
        assertTrue(long.endsWith("…"))
        val emoji = LinkDisplay.safeLabel("😀".repeat(100), "x")
        assertEquals(40, emoji.codePointCount(0, emoji.length), "cut on a code point, never inside a surrogate pair")
        assertTrue(emoji.none { Character.isLowSurrogate(it) && !Character.isHighSurrogate(emoji[emoji.indexOf(it) - 1]) })
        assertEquals("a", LinkDisplay.safeLabel("a\uD800", "x"), "a lone surrogate goes")
    }
}
