package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.StubExtractor
import java.io.ByteArrayOutputStream

/** A phrase and its export root, as the vault gives them out (Vault.exportRootFor). */
class Phrase {
    val entropy: ByteArray = Recovery.newEntropy()
    val words: String = Recovery.toPhrase(entropy)
    val root: ByteArray get() = ExportFormat.exportRoot(entropy)
}

private const val DAY = 86_400_000L

/** The same scripted extractor as the card tests: people, a question, a promise, a booking, by substring. */
fun scripted(clock: () -> Long) = StubExtractor { text, ctx ->
    buildList {
        for (name in listOf("Asha Sharma", "Ravi")) if (name in text) add(Extraction(ExtractionKind.PERSON, name, text.indexOf(name), text.indexOf(name) + name.length, 0.9f, "stub"))
        if ("Mumbai" in text) add(Extraction(ExtractionKind.PLACE, "Mumbai", text.indexOf("Mumbai"), text.indexOf("Mumbai") + 6, 0.8f, "stub"))
        if ("?" in text && ctx.direction == Direction.INCOMING) add(Extraction(ExtractionKind.QUESTION, text.substringBefore("?").trim() + "?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
        if ("I will send" in text) add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, text.length, 0.9f, "stub", attrs = mapOf(
            PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send the deck", PromiseAttrs.DUE to (clock() - DAY).toString())))
        if ("Flight" in text) add(Extraction(ExtractionKind.BOOKING, "Flight 6E-512 DEL to BOM", 0, text.length, 0.9f, "stub", epochMs = clock() + 20 * 3_600_000L,
            attrs = mapOf(BookingAttrs.TYPE to "flight", BookingAttrs.REF to "ABC123", BookingAttrs.START to (clock() + 20 * 3_600_000L).toString())))
    }
}

fun fixture(): StoreFixture {
    lateinit var f: StoreFixture
    f = StoreFixture(extractor = scripted { f.clock })
    return f
}

/** An export as the app makes one: written, then (the document closed) its audit row. */
fun exportOf(f: StoreFixture, p: Phrase): ByteArray {
    val out = ByteArrayOutputStream()
    val e = Exporter(f.store)
    e.logExported(e.export(p.root, out))
    return out.toByteArray()
}

/**
 * An export with a body written by hand, for the cases Engram itself never writes. Of schema 10 unless said: an item's record then has
 * no pin (schema 11, D419, which [ExportPinnedTest] crafts itself), and such a file is still one this build restores.
 */
internal fun craft(p: Phrase, schema: Int = ExportFormat.FORMAT2_SCHEMA, build: (RecordWriter) -> Unit): ByteArray {
    val out = ByteArrayOutputStream()
    val (h, key) = ExportFormat.newHeader(p.root, 1_000L, schema = schema)
    out.write(h.bytes)
    val body = StreamAead.Writer(key, out, h.bytes)
    build(RecordWriter(body))
    body.finish()
    return out.toByteArray()
}

/** Offset of the first body byte (after the export header). */
fun bodyStart(file: ByteArray): Int = 7 + (((file[5].toInt() and 0xff) shl 8) or (file[6].toInt() and 0xff))
