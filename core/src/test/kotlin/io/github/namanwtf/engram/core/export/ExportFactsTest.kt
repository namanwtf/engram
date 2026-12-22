package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.store.FactRules
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** Schema 15 (D439): what Engram knows about the person goes out and comes back; only what the store itself writes is read. */
class ExportFactsTest {
    private val p = Phrase()

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM facts"))
        return e.reason
    }

    /** A fact row in the order of [Table.FACTS]. */
    private fun fact(id: String = "f_A1", type: String = "fact", text: String = "Likes tea", norm: String = FactRules.norm(text), about: String? = null,
                     from: Long = 1L, to: Long? = null, by: String? = null, origin: String = "extracted", confidence: Double? = null, gated: Long = 0L,
                     days: String = "", source: String = "atom", author: String = "atom", note: String? = null, sensitive: String? = null,
                     inProfile: Long = 1L, pinned: Long = 0L) =
        listOf(id, type, text, norm, about, from, to, by, origin, confidence, gated, days, source, author, note, sensitive, inProfile, pinned, 1L, 1L)

    private fun item(id: String) = listOf(id, "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E$id", "active", null, null, null, 0L, "note", "capture")

    @Test fun factsAndRejectionsGoOutAndComeBack() {
        val a = fixture()
        fun keep(text: String, origin: FactOrigin = FactOrigin.EXTRACTED, supersedes: List<String> = emptyList()) =
            assertIs<RememberResult.Stored>(a.store.facts.remember(NewFact(text, FactType.FACT, "work", null, null, supersedes, 0.5, "chat", origin, null, "atom", true, a.clock))).id
        val old = keep("Works at Acme")
        a.clock += 1000
        keep("Works at Globex", supersedes = listOf(old))
        keep("Likes jazz", FactOrigin.INFERRED)
        val pinned = keep("Prefers window seats")
        a.store.facts.setPinned(pinned, true)
        a.store.facts.reject(keep("Is a cat"))
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.FACTS_SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        val b = restore(bytes)
        assertEquals(a.store.facts.all(), b.store.facts.all())
        b.clock = a.clock // what is current depends on the time
        assertEquals(a.store.facts.profile(), b.store.facts.profile())
        assertEquals(RememberResult.Refused(RememberResult.Reason.REJECTED),
            b.store.facts.remember(NewFact("is a cat", author = "atom", at = b.clock)))
    }

    @Test fun anOlderFileHasNoFactsAndCannotHoldThem() {
        assertEquals(0L, restore(craft(p, schema = 14) { w -> w.end() }).db.count("SELECT COUNT(*) FROM facts"))
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 14) { w -> w.row(Table.FACTS, fact()); w.end() }))
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 14) { w -> w.row(Table.FACT_REJECTIONS, listOf("a".repeat(64), 1L)); w.end() }))
    }

    @Test fun aSchemaFifteenFileHoldsOnlyWhatTheStoreWrites() {
        fun file(vararg rows: Pair<Table, List<Any?>>) = craft(p, schema = 15) { w -> for ((t, v) in rows) w.row(t, v); w.end() }
        val ok = restore(file(Table.ITEMS to item("N1"), Table.FACTS to fact(note = "N1", about = "food", confidence = 0.4, by = "f_B2", to = 5L),
            Table.FACTS to fact("f_B2", text = "Likes coffee", origin = "inferred", gated = 1L, days = "20000,20001"),
            Table.FACT_REJECTIONS to listOf("0".repeat(64), 1L)))
        assertEquals(2, ok.store.facts.all().size)
        // the compared form is worked out again from the words, whatever the file says
        val odd = restore(file(Table.FACTS to fact(norm = "likes coffee")))
        assertEquals(listOf("likes tea"), odd.db.query("SELECT norm FROM facts") { it.getString(0) })
        for ((why, bytes) in listOf(
            "an id Engram does not make" to file(Table.FACTS to fact("A1")),
            "an id with odd characters" to file(Table.FACTS to fact("f_A-1")),
            "two facts with one id" to file(Table.FACTS to fact(), Table.FACTS to fact()),
            "an unknown type" to file(Table.FACTS to fact(type = "opinion")),
            "an empty text" to file(Table.FACTS to fact(text = "")),
            "a text too long" to file(Table.FACTS to fact(text = "x".repeat(FactRules.MAX_TEXT_CHARS + 1))),
            "a text not cleaned" to file(Table.FACTS to fact(text = " Likes  tea")),
            "an about not cleaned" to file(Table.FACTS to fact(about = "  food")),
            "an about too long" to file(Table.FACTS to fact(about = "y".repeat(FactRules.MAX_ABOUT_CHARS + 1))),
            "an end before its start" to file(Table.FACTS to fact(from = 10L, to = 5L)),
            "a replacement that is not a fact id" to file(Table.FACTS to fact(by = "X")),
            "an unknown origin" to file(Table.FACTS to fact(origin = "guess")),
            "a confidence beyond 1" to file(Table.FACTS to fact(confidence = 1.5)),
            "a gated fact that is not a guess" to file(Table.FACTS to fact(gated = 1L)),
            "a gate that is not 0 or 1" to file(Table.FACTS to fact(origin = "inferred", gated = 2L)),
            "days that are not days" to file(Table.FACTS to fact(origin = "inferred", gated = 1L, days = "monday")),
            "too many days" to file(Table.FACTS to fact(origin = "inferred", gated = 1L, days = "1,2,3,4")),
            "no source" to file(Table.FACTS to fact(source = "")),
            "no author" to file(Table.FACTS to fact(author = "")),
            "a note not in the file" to file(Table.FACTS to fact(note = "N9")),
            "an unknown class" to file(Table.FACTS to fact(sensitive = "food")),
            "a flag that is not 0 or 1" to file(Table.FACTS to fact(pinned = 2L)),
            "a rejection that is not a hash" to file(Table.FACT_REJECTIONS to listOf("Is a cat", 1L)),
            "one rejection twice" to file(Table.FACT_REJECTIONS to listOf("0".repeat(64), 1L), Table.FACT_REJECTIONS to listOf("0".repeat(64), 1L)),
        )) assertEquals(ExportException.Reason.DAMAGED, rejected(bytes), why)
    }
}
