package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.StubExtractor

const val DAY = 86_400_000L

/**
 * Screenshots as the watcher keeps them, with a scripted extractor so each test decides what is found in a picture's text:
 * "Asha Sharma" and "Ravi" are people, "Flight" a booking, "I will send" a promise, "?" a question to me (with a reply owed),
 * "FUTURE" a date ten days ahead, "PAST" a date a hundred days back.
 */
class ShotsFixture {
    lateinit var f: StoreFixture
    val store get() = f.store
    val blobs get() = f.blobs

    init {
        f = StoreFixture(extractor = StubExtractor { text, ctx ->
            buildList {
                for (name in listOf("Asha Sharma", "Ravi")) if (name in text) add(Extraction(ExtractionKind.PERSON, name, text.indexOf(name), text.indexOf(name) + name.length, 0.9f, "stub"))
                if ("Flight" in text) add(Extraction(ExtractionKind.BOOKING, "Flight 6E-512", 0, 6, 0.9f, "stub", epochMs = ctx.nowMs - 3 * DAY, attrs = mapOf(BookingAttrs.TYPE to "flight")))
                if ("I will send" in text) add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, 11, 0.9f, "stub", attrs = mapOf(PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send the deck")))
                if ("?" in text) add(Extraction(ExtractionKind.QUESTION, text.substringBefore("?") + "?", 0, text.indexOf('?') + 1, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
                if ("FUTURE" in text) add(Extraction(ExtractionKind.DATE, "in ten days", 0, 6, 0.9f, "stub", epochMs = f.clock + 10 * DAY))
                if ("PAST" in text) add(Extraction(ExtractionKind.DATE, "long ago", 0, 4, 0.9f, "stub", epochMs = f.clock - 100 * DAY))
            }
        })
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        f.store.consents.set(CaptureSource.SHARE.wire, true)
    }

    val now get() = f.clock

    /** A preview as the app would make it (any small picture). */
    fun preview(seed: Int = 1) = ByteArray(9_000) { (it * 31 + seed).toByte() }

    /** A full screenshot image. */
    fun image(seed: Int = 1) = ByteArray(40_000) { (it * 7 + seed).toByte() }

    /**
     * A screenshot taken [daysAgo] days ago, with a preview unless [thumb] is false. With [text] its picture has been read (an empty
     * text is a picture that held none); with null it still waits for its reading.
     */
    fun shot(daysAgo: Double, text: String? = "a receipt", thumb: Boolean = true, source: CaptureSource = CaptureSource.SCREENSHOT,
             kind: ItemKind = ItemKind.SCREENSHOT): String {
        val files = listOf(NewAttachment("image", "image/png", image())) + if (thumb) listOf(NewAttachment("thumb", "image/webp", preview())) else emptyList()
        val at = f.clock - (daysAgo * DAY).toLong()
        val saved = f.clock
        f.clock = at // kept when it was taken: its job waits since then
        val id = f.note("", source = source, kind = kind, createdAt = at, attachments = files)
        f.clock = saved
        if (text != null) read(id, text)
        return id
    }

    fun read(id: String, text: String) {
        val img = store.getItem(id)!!.attachments.first { it.kind == "image" }.id
        check(store.setImageText(id, img, text, 0.9f, "test-ocr"))
    }

    fun imageOf(id: String) = store.getItem(id)?.attachments?.firstOrNull { it.kind == "image" }
    fun thumbOf(id: String) = store.getItem(id)?.attachments?.firstOrNull { it.kind == "thumb" }
}
