package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaFifteen
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.SensitiveClass
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D439, spec 2.1, 3.1, 3.2 and 6.2: the facts store. */
class FactsTest {
    private val day = 86_400_000L

    private fun StoreFixture.fact(text: String, type: FactType = FactType.FACT, origin: FactOrigin = FactOrigin.EXTRACTED, supersedes: List<String> = emptyList(),
                                  sensitive: SensitiveClass? = null, author: String = "atom", canSupersede: Boolean = true, validFrom: Long? = null,
                                  validTo: Long? = null, source: String? = null, about: String? = null) =
        NewFact(text, type, about, validFrom, validTo, supersedes, null, source, origin, sensitive, author, canSupersede, clock)

    private fun StoreFixture.remember(text: String, type: FactType = FactType.FACT, origin: FactOrigin = FactOrigin.EXTRACTED, supersedes: List<String> = emptyList(),
                                      sensitive: SensitiveClass? = null, canSupersede: Boolean = true, validTo: Long? = null) =
        store.facts.remember(fact(text, type, origin, supersedes, sensitive, canSupersede = canSupersede, validTo = validTo))

    private fun stored(r: RememberResult) = assertIs<RememberResult.Stored>(r)

    @Test fun aFactIsKeptCleanedWithItsAuthorAndTime() {
        val f = StoreFixture()
        val r = stored(f.store.facts.remember(f.fact("  Prefers   window seats ", type = FactType.PREF, source = "chat", about = " travel ")))
        assertTrue(r.id.startsWith("f_")); assertFalse(r.gated); assertFalse(r.duplicate); assertEquals(emptyList(), r.superseded)
        val k = f.store.facts.get(r.id)!!
        assertEquals("Prefers window seats", k.text); assertEquals(FactType.PREF, k.type); assertEquals("travel", k.about)
        assertEquals("chat", k.source); assertEquals("atom", k.author); assertEquals(f.clock, k.validFrom); assertNull(k.validTo)
        assertTrue(k.inProfile); assertFalse(k.pinned); assertTrue(FactRules.ID.matches(k.id))
        // with no source, the source is who wrote it
        assertEquals("atom", f.store.facts.get(stored(f.remember("Likes tea")).id)!!.source)
        // empty, too long or ending before it begins is the caller's mistake
        assertFailsWith<IllegalArgumentException> { f.store.facts.remember(f.fact("Is in Goa", validTo = f.clock - 1)) }
        assertFailsWith<IllegalArgumentException> { f.remember("   ") }
        assertFailsWith<IllegalArgumentException> { f.remember("x".repeat(FactRules.MAX_TEXT_CHARS + 1)) }
    }

    @Test fun schemaFifteenAddsTwoEmptyTablesToAnOlderMemory() {
        val file = Files.createTempFile("engram-v14", ".db").toFile()
        try {
            val old = JdbcSqlDb.migrated(file)
            old.dropSchemaFifteen()
            old.execute("PRAGMA user_version = 14")
            old.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('A1', 'note', 'manual', 1, 1, '', 'kept', 'personal', 'E1')")
            old.close()
            val db = JdbcSqlDb(file)
            assertNull(Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(0L, db.count("SELECT COUNT(*) FROM facts")); assertEquals(0L, db.count("SELECT COUNT(*) FROM fact_rejections"))
            assertEquals(1L, db.count("SELECT COUNT(*) FROM items WHERE id = 'A1' AND text = 'kept'"))
            // the table keeps to the store's words: a type, origin or class it does not know is refused
            for (bad in listOf("type = 'opinion'", "origin = 'guess'", "sensitive = 'food'", "gated = 2", "text = ''")) {
                val cols = "id, type, text, norm, valid_from, origin, gated, source, author, created_at, updated_at, sensitive"
                val vals = mutableMapOf("type" to "'fact'", "origin" to "'user'", "sensitive" to "NULL", "gated" to "0", "text" to "'a'")
                val (k, v) = bad.split(" = ")
                vals[k] = v
                assertFailsWith<Exception>(bad) {
                    db.execute("INSERT INTO facts($cols) VALUES('f_1', ${vals["type"]}, ${vals["text"]}, 'a', 1, ${vals["origin"]}, ${vals["gated"]}, 's', 'a', 1, 1, ${vals["sensitive"]})")
                }
            }
            db.close()
        } finally { file.delete() }
    }

    @Test fun whatAFactIsAboutIsCutCleanly() {
        val f = StoreFixture()
        val k = f.store.facts.get(stored(f.store.facts.remember(f.fact("Likes tea", about = "x".repeat(79) + " yz"))).id)!!
        assertEquals("x".repeat(79), k.about) // no space left at the end
        val e = f.store.facts.get(stored(f.store.facts.remember(f.fact("Likes coffee", about = "x".repeat(79) + "\uD83D\uDE00"))).id)!!
        assertEquals("x".repeat(79), e.about) // never half a character
    }

    @Test fun theSameFactIsNotKeptTwice() {
        val f = StoreFixture()
        val a = stored(f.remember("Likes masala chai"))
        val b = stored(f.remember("  likes   MASALA chai"))
        assertEquals(a.id, b.id); assertTrue(b.duplicate); assertFalse(b.gated)
        assertEquals(1, f.store.facts.all().size)
        // another type is another fact
        val c = stored(f.remember("Likes masala chai", type = FactType.PREF))
        assertFalse(c.duplicate); assertEquals(2, f.store.facts.all().size)
        // a closed fact is not the same as a new one with its words
        val d = stored(f.remember("Works at Acme"))
        f.clock += 1000
        stored(f.remember("Works at Globex", supersedes = listOf(d.id)))
        f.clock += 1000
        val again = stored(f.remember("Works at Acme"))
        assertFalse(again.duplicate); assertTrue(again.id != d.id)
    }

    @Test fun aNewerFactClosesTheOlderAndDeletesNothing() {
        val f = StoreFixture()
        val old = stored(f.remember("Works at Acme"))
        f.clock += day
        val new = stored(f.remember("Works at Globex", supersedes = listOf(old.id, old.id, "f_NOSUCH")))
        assertEquals(listOf(old.id), new.superseded)
        val o = f.store.facts.get(old.id)!!
        assertEquals(f.clock, o.validTo); assertEquals(new.id, o.supersededBy); assertFalse(o.currentAt(f.clock))
        assertEquals(2, f.store.facts.all().size)
        assertEquals(listOf("Works at Globex"), f.store.facts.profile().map { it.text })
        // what is closed is not closed again
        f.clock += day
        val third = stored(f.remember("Works at Initech", supersedes = listOf(old.id)))
        assertEquals(emptyList(), third.superseded)
        assertEquals(new.id, f.store.facts.get(old.id)!!.supersededBy)
    }

    @Test fun whatACallerMayNotSeeItCannotClose() {
        val f = StoreFixture()
        val sensitive = stored(f.remember("Takes insulin"))
        val guess = stored(f.remember("Might like jazz", origin = FactOrigin.INFERRED))
        val plain = stored(f.remember("Works at Acme"))
        // a sensitive fact and a guess are closed by no caller
        val r = stored(f.remember("Works at Globex", supersedes = listOf(sensitive.id, guess.id)))
        assertEquals(emptyList(), r.superseded)
        assertNull(f.store.facts.get(sensitive.id)!!.validTo); assertNull(f.store.facts.get(guess.id)!!.validTo)
        // a caller that may not read facts closes none
        val blind = stored(f.remember("Works at Initech", supersedes = listOf(plain.id), canSupersede = false))
        assertEquals(emptyList(), blind.superseded); assertNull(f.store.facts.get(plain.id)!!.validTo)
        // a guess closes nothing until it is confirmed
        val g = stored(f.remember("Moved to Initech", origin = FactOrigin.INFERRED, supersedes = listOf(plain.id)))
        assertTrue(g.gated); assertEquals(emptyList(), g.superseded); assertNull(f.store.facts.get(plain.id)!!.validTo)
    }

    @Test fun anAppClosesWhatIsInTheProfileOrWhatItWroteItself() {
        val f = StoreFixture()
        fun by(author: String, text: String, type: FactType = FactType.FACT, supersedes: List<String> = emptyList()) =
            stored(f.store.facts.remember(f.fact(text, type, supersedes = supersedes, author = author)))
        val othersLesson = by("valence", "Check the cache first", FactType.LESSON)
        val othersHidden = by("valence", "Plays chess")
        f.store.facts.setInProfile(othersHidden.id, false)
        val othersShown = by("valence", "Works at Acme")
        val ownLesson = by("atom", "Retry after a timeout", FactType.LESSON)
        val ownHidden = by("atom", "Learns Python")
        f.store.facts.setInProfile(ownHidden.id, false)
        f.clock += 1000
        val r = by("atom", "Works at Globex", supersedes = listOf(othersLesson.id, othersHidden.id, othersShown.id, ownLesson.id, ownHidden.id))
        // another app's lesson and a line the person took out of the profile are not this app's to close
        assertEquals(listOf(othersShown.id, ownLesson.id, ownHidden.id), r.superseded)
        assertNull(f.store.facts.get(othersLesson.id)!!.validTo); assertNull(f.store.facts.get(othersHidden.id)!!.validTo)
    }

    @Test fun aGuessWaitsForThePersonOrThreeDays() {
        val f = StoreFixture()
        val g = stored(f.remember("Likes jazz", origin = FactOrigin.INFERRED))
        assertTrue(g.gated)
        assertEquals(emptyList(), f.store.facts.profile())
        // the same day again does not count twice
        f.clock += 3_600_000
        assertTrue(stored(f.remember("likes jazz", origin = FactOrigin.INFERRED)).gated)
        f.clock += day
        val second = stored(f.remember("Likes jazz", origin = FactOrigin.INFERRED))
        assertTrue(second.gated); assertTrue(second.duplicate); assertEquals(g.id, second.id)
        f.clock += day
        val third = stored(f.remember("Likes jazz", origin = FactOrigin.INFERRED))
        assertFalse(third.gated); assertEquals(g.id, third.id)
        assertEquals(listOf("Likes jazz"), f.store.facts.profile().map { it.text })
        assertEquals(FactOrigin.INFERRED, f.store.facts.get(g.id)!!.origin)
    }

    @Test fun aGuessSaidInSoManyWordsOrConfirmedIsNoLongerOne() {
        val f = StoreFixture()
        val g = stored(f.remember("Likes jazz", origin = FactOrigin.INFERRED))
        val said = stored(f.remember("Likes jazz", origin = FactOrigin.USER))
        assertEquals(g.id, said.id); assertFalse(said.gated); assertTrue(said.duplicate)
        assertEquals(FactOrigin.USER, f.store.facts.get(g.id)!!.origin)

        val h = stored(f.remember("Plays chess", origin = FactOrigin.INFERRED))
        assertTrue(f.store.facts.confirm(h.id))
        assertFalse(f.store.facts.confirm(h.id)) // already confirmed
        assertFalse(f.store.facts.get(h.id)!!.gated)
        assertEquals(setOf("Likes jazz", "Plays chess"), f.store.facts.profile().map { it.text }.toSet())
        // an ungated fact guessed again stays ungated
        assertFalse(stored(f.remember("Plays chess", origin = FactOrigin.INFERRED)).gated)
    }

    @Test fun notTrueDeletesTheFactAndRefusesItsWords() {
        val f = StoreFixture()
        val a = stored(f.remember("Works at Acme"))
        f.clock += 1
        val b = stored(f.remember("Works at Globex", supersedes = listOf(a.id)))
        assertTrue(f.store.facts.reject(b.id))
        assertFalse(f.store.facts.reject(b.id))
        assertNull(f.store.facts.get(b.id))
        // what it replaced no longer names it
        assertNull(f.store.facts.get(a.id)!!.supersededBy)
        assertEquals(RememberResult.Refused(RememberResult.Reason.REJECTED), f.remember("works at  GLOBEX"))
        assertEquals(RememberResult.Refused(RememberResult.Reason.REJECTED), f.remember("Works at Globex", origin = FactOrigin.USER))
        // only the hash is kept
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM fact_rejections WHERE hash = ?", listOf(FactRules.rejectionHash("Works at Globex"))))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM fact_rejections WHERE hash LIKE '%Globex%'"))
    }

    @Test fun aSecretIsNeverKept() {
        val f = StoreFixture()
        for (s in listOf("My OTP is 482913", "Card 4111 1111 1111 1111", "PAN ABCDE1234F", "The wifi password is Hunter22", "CVV 482")) {
            assertEquals(RememberResult.Refused(RememberResult.Reason.SECRET), f.remember(s), s)
        }
        assertEquals(RememberResult.Refused(RememberResult.Reason.SECRET), f.store.facts.remember(f.fact("Bank", about = "account number 123456789012")))
        assertEquals(RememberResult.Refused(RememberResult.Reason.SECRET), f.store.facts.remember(f.fact("Bank", source = "OTP 482913")))
        assertEquals(0, f.store.facts.all().size)
    }

    @Test fun theClassOnlyGoesUp() {
        val f = StoreFixture()
        val a = stored(f.remember("Takes insulin", sensitive = null))
        assertEquals(SensitiveClass.HEALTH, f.store.facts.get(a.id)!!.sensitive)
        val b = stored(f.remember("Likes tea", sensitive = SensitiveClass.MONEY))
        assertEquals(SensitiveClass.MONEY, f.store.facts.get(b.id)!!.sensitive)
        // said again with no class, it keeps its class; with another class, it keeps the first
        stored(f.remember("Likes tea")); stored(f.remember("Likes tea", sensitive = SensitiveClass.LEGAL))
        assertEquals(SensitiveClass.MONEY, f.store.facts.get(b.id)!!.sensitive)
        // a fact with none takes one when it is said again with one
        val c = stored(f.remember("Plays chess"))
        stored(f.remember("Plays chess", sensitive = SensitiveClass.BELIEFS))
        assertEquals(SensitiveClass.BELIEFS, f.store.facts.get(c.id)!!.sensitive)
        assertEquals(emptyList(), f.store.facts.profile())
    }

    @Test fun theProfileTakesWhatThePersonAllowsPinnedFirstThenNewest() {
        val f = StoreFixture()
        val a = stored(f.remember("Prefers window seats", type = FactType.PREF)); f.clock += 1000
        val b = stored(f.remember("Works at Acme")); f.clock += 1000
        stored(f.remember("Check the cache first", type = FactType.LESSON)); f.clock += 1000 // never a lesson
        stored(f.remember("Takes insulin")); f.clock += 1000 // never a sensitive one
        stored(f.remember("Likes jazz", origin = FactOrigin.INFERRED)); f.clock += 1000 // never a guess
        val hidden = stored(f.remember("Plays chess")); f.clock += 1000
        stored(f.store.facts.remember(f.fact("Was in Goa", validFrom = f.clock - 10, validTo = f.clock - 1))); f.clock += 1000 // ended
        val c = stored(f.remember("Learns Python")); f.clock += 1000
        assertTrue(f.store.facts.setInProfile(hidden.id, false))
        assertEquals(listOf(c.id, b.id, a.id), f.store.facts.profile().map { it.id })
        assertTrue(f.store.facts.setPinned(a.id, true))
        assertEquals(listOf(a.id, c.id, b.id), f.store.facts.profile().map { it.id })
        assertEquals("atom", f.store.facts.profile().first().source)
        assertFalse(f.store.facts.setPinned("f_NOSUCH", true))
        assertFalse(f.store.facts.setInProfile("f_NOSUCH", true))
        // a fact that ends later is still current
        val later = stored(f.remember("Is in Goa this week", validTo = f.clock + day))
        assertTrue(later.id in f.store.facts.profile().map { it.id })
    }

    @Test fun theProfileIsCutPerLineAndInAll() {
        val f = StoreFixture()
        for (i in 0 until 9) { stored(f.remember("Fact $i " + "x".repeat(FactRules.MAX_TEXT_CHARS - 8))); f.clock += 1000 }
        val lines = f.store.facts.profile()
        assertTrue(lines.all { it.text.length == Facts.PROFILE_LINE_CHARS })
        // 200 + 1 per line: five lines fit in 1200 (1005), the sixth would make 1205
        assertEquals(5, lines.size)
        assertTrue(lines.sumOf { it.text.length + 1 } <= Facts.PROFILE_CAP_CHARS)
        assertEquals("Fact 8", lines.first().text.substring(0, 6))
        // the cap ends the list at the first line that does not fit, as a caller reads it
        val g = StoreFixture()
        stored(g.remember("a".repeat(10))); g.clock += 1000
        stored(g.remember("b".repeat(200))); g.clock += 1000
        stored(g.remember("c".repeat(10))); g.clock += 1000
        assertEquals(listOf(10, 200), g.store.facts.profile(capChars = 215).map { it.text.length })
        assertEquals(listOf(10), g.store.facts.profile(capChars = 205).map { it.text.length })
        // the edge: each line's length plus one, 1200 at most. 195 + 5 x 200 would be 196 + 1005 = 1201: four of the 200 fit
        val h = StoreFixture()
        for (i in 0 until 5) { stored(h.remember("$i" + "y".repeat(199))); h.clock += 1000 }
        stored(h.remember("z".repeat(195))); h.clock += 1000
        assertEquals(listOf(195, 200, 200, 200, 200), h.store.facts.profile().map { it.text.length })
        // six lines of 199 are exactly 1200, and all six fit; a seventh does not
        val k = StoreFixture()
        for (i in 0 until 7) { stored(k.remember("$i" + "w".repeat(198))); k.clock += 1000 }
        val six = k.store.facts.profile()
        assertEquals(6, six.size); assertEquals(1200, six.sumOf { it.text.length + 1 })
        // a line is never cut inside a surrogate pair
        assertEquals("a", Facts.cut("a\uD83D\uDE00", 2))
        assertEquals("ab", Facts.cut("ab", 2))
    }

    @Test fun aQueuedFactIsRememberedWhenFiled() {
        val f = StoreFixture()
        val queued = NewCapture(CaptureSource.LINK, ItemKind.NOTE, "", createdAt = f.clock, actor = "io.github.namanwtf.valence", fact = f.fact("Likes tea", author = "valence"))
        val r = assertIs<CaptureResult.Stored>(f.store.capture(queued))
        assertTrue(r.itemId.startsWith("f_"))
        assertEquals("valence", f.store.facts.get(r.itemId)!!.author)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items"))
        // the audit says what came of it, never the words
        val entry = f.store.audit.list(5).first()
        assertEquals(AuditAction.REMEMBER, entry.action); assertEquals("io.github.namanwtf.valence", entry.actor) // the app, as for every other Link write
        assertFalse("tea" in entry.detail)
        val secret = NewCapture(CaptureSource.LINK, ItemKind.NOTE, "", createdAt = f.clock, fact = f.fact("My OTP is 482913"))
        assertEquals(CaptureResult.Refused("secret"), f.store.capture(secret))
        assertEquals(1, f.store.facts.all().size)
    }

    @Test fun forgettingAllForgetsFactsAndForgettingANoteItsFacts() {
        val f = StoreFixture()
        val note = f.note("I work at Acme")
        stored(f.remember("Works at Acme"))
        f.db.execute("UPDATE facts SET note_id = ?", listOf(note))
        stored(f.remember("Likes tea"))
        f.store.facts.reject(stored(f.remember("Is a cat")).id)
        f.store.forgetter.forgetItems(listOf(note))
        assertEquals(listOf("Likes tea"), f.store.facts.all().map { it.text })
        f.store.forgetter.forgetAll()
        assertEquals(0, f.store.facts.all().size)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM fact_rejections"))
    }
}
