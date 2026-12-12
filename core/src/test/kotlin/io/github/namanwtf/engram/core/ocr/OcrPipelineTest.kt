package io.github.namanwtf.engram.core.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The whole pipeline with fake networks: everything but the two ONNX models is the real code. */
class OcrPipelineTest {
    private val white = 0xFFFFFFFF.toInt()

    private fun grey(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v

    /** A white page with filled "words": (x0, y0, x1, y1, grey level). */
    private fun page(w: Int, h: Int, words: List<IntArray>): RgbImage {
        val px = IntArray(w * h) { white }
        for (r in words) for (y in r[1]..r[3]) for (x in r[0]..r[2]) px[y * w + x] = grey(r[4])
        return RgbImage(w, h, px)
    }

    /** "Detects" dark pixels: probability 0.95 where the blue channel is darker than the ImageNet mean (normalised value below 0). */
    private val detector = DetectionModel { input ->
        val plane = input.width * input.height
        FloatArray(plane) { i -> if (input.data[i] < 0f) 0.95f else 0.01f }
    }

    /** "Recognises" a word by the darkest grey in its crop: each grey level stands for one word. */
    private class FakeRec(override val script: OcrScript, private val words: Map<Int, String>, private val p: Float, private val extraClasses: Int = 0) : RecognitionModel {
        override val dictionary = CtcDictionary("abcdefghijklmnopqrstuvwxyzहिंदी".map { it.toString() })
        var calls = 0
        override fun run(input: Chw): RecOutput {
            calls++
            val plane = input.width * input.height
            var min = 1f
            for (i in 0 until plane) if (input.data[i] < min) min = input.data[i]
            val level = ((min * 0.5f + 0.5f) * 255f).toInt() // undo the [-1, 1] normalisation
            val word = words.entries.minByOrNull { kotlin.math.abs(it.key - level) }!!.value
            val n = dictionary.size + extraClasses
            val steps = word.length * 2
            val out = FloatArray(steps * n)
            word.forEachIndexed { k, ch ->
                val c = dictionary.classes.indexOf(ch.toString())
                for (j in 0 until n) out[(2 * k) * n + j] = if (j == c) p else (1 - p) / (n - 1)
                for (j in 0 until n) out[(2 * k + 1) * n + j] = if (j == 0) 0.99f else 0.01f / (n - 1)
            }
            return RecOutput(out, steps, n)
        }
    }

    private val words = mapOf(0x10 to "hello", 0x30 to "world", 0x50 to "again")

    // "world" is drawn first in memory order and to the right; "again" is on the next line
    private val img = page(256, 128, listOf(intArrayOf(120, 20, 200, 40, 0x30), intArrayOf(20, 22, 100, 42, 0x10), intArrayOf(20, 80, 110, 100, 0x50)))

    private fun pipeline(vararg recs: RecognitionModel) = OcrPipeline(detector, recs.toList(), detMinSide = 32, detMaxSide = 4096)

    @Test fun readsLinesInReadingOrder() {
        val r = pipeline(FakeRec(OcrScript.LATIN, words, 0.9f)).read(img)
        assertEquals("hello world\nagain", r.text)
        assertEquals(3, r.boxesFound)
        assertEquals(0.9f, r.confidence, 1e-3f)
        assertEquals(OcrScript.LATIN, r.lines.first().script)
    }

    @Test fun theMostConfidentScriptWinsPerBox() {
        val latin = FakeRec(OcrScript.LATIN, words, 0.6f)
        val deva = FakeRec(OcrScript.DEVANAGARI, mapOf(0x10 to "हिंदी", 0x30 to "हिंदी", 0x50 to "हिंदी"), 0.95f)
        val r = pipeline(latin, deva).read(img)
        assertEquals("हिंदी हिंदी\nहिंदी", r.text)
        assertEquals(3, latin.calls); assertEquals(3, deva.calls)
        assertEquals(OcrScript.DEVANAGARI, r.lines[0].script)
    }

    @Test fun lowConfidenceReadingsAreDropped() {
        val r = pipeline(FakeRec(OcrScript.LATIN, words, 0.3f)).read(img)
        assertEquals("", r.text)
        assertEquals(0f, r.confidence)
    }

    @Test fun stopsBetweenBoxesWhenAsked() {
        var n = 0
        val r = pipeline(FakeRec(OcrScript.LATIN, words, 0.9f)).read(img) { n++ >= 1 }
        assertTrue(r.stopped)
        assertEquals(1, r.text.split(" ").size, r.text) // one box was read before the stop
    }

    @Test fun aBlankPageReadsNothing() {
        val r = pipeline(FakeRec(OcrScript.LATIN, words, 0.9f)).read(RgbImage.of(64, 64))
        assertEquals(0, r.boxesFound); assertEquals("", r.text)
    }

    @Test fun readingOrderGroupsByVerticalOverlap() {
        fun box(x: Double, y: Double, w: Double, h: Double, t: String) = ReadBox(Quad(Pt(x, y), Pt(x + w, y), Pt(x + w, y + h), Pt(x, y + h)), t, 0.9f, null)
        val lines = ReadingOrder.lines(listOf(box(200.0, 52.0, 40.0, 20.0, "d"), box(10.0, 10.0, 50.0, 20.0, "a"), box(100.0, 14.0, 40.0, 22.0, "b"), box(10.0, 50.0, 60.0, 20.0, "c")))
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), lines.map { l -> l.map { it.text } })
    }

    @Test fun languageChoice() {
        assertEquals(listOf(OcrScript.LATIN), OcrLanguages.scripts("en", alsoHindi = false))
        assertEquals(listOf(OcrScript.LATIN, OcrScript.DEVANAGARI), OcrLanguages.scripts("en", alsoHindi = true))
        assertEquals(listOf(OcrScript.DEVANAGARI, OcrScript.LATIN), OcrLanguages.scripts("hi", alsoHindi = false))
        assertEquals(listOf(OcrScript.DEVANAGARI, OcrScript.LATIN), OcrLanguages.scripts("mr", alsoHindi = true))
    }

    @Test fun aRecognizerWhoseOutputDoesNotFitItsDictionaryStopsTheReading() {
        val e = assertFailsWith<DictionaryMismatch> { pipeline(FakeRec(OcrScript.DEVANAGARI, words, 0.9f, extraClasses = 1)).read(img) }
        assertEquals(OcrScript.DEVANAGARI, e.script)
    }

    @Test fun stripsCoverATallPictureWithOverlapsAndOwnEachRowOnce() {
        assertEquals(listOf(Strip(0, 500, 0, 500)), Strips.plan(400, 500))
        val strips = Strips.plan(200, 1200)
        assertTrue(strips.size > 5)
        assertEquals(0, strips.first().top); assertEquals(1200, strips.last().bottom)
        strips.forEach { assertEquals(200, it.bottom - it.top) }
        strips.zipWithNext().forEach { (a, b) ->
            assertTrue(b.top < a.bottom, "neighbours overlap")
            assertTrue(a.bottom - b.top >= 20, "by at least a tenth")
            assertEquals(a.ownBottom, b.ownTop, "every row is owned by exactly one band")
            assertTrue(a.ownBottom in b.top..a.bottom)
        }
        assertEquals(0, strips.first().ownTop); assertEquals(1200, strips.last().ownBottom)
    }

    @Test fun aTallScreenshotIsReadInBandsAndALineOnACutIsReadOnce() {
        // 200 x 1200: bands of 200 rows overlapping by 20; "world" crosses the cut between the first two bands (at rows 180..200)
        val tall = page(200, 1200, listOf(intArrayOf(20, 20, 100, 30, 0x10), intArrayOf(20, 192, 110, 202, 0x30), intArrayOf(30, 1150, 120, 1160, 0x50)))
        val rec = FakeRec(OcrScript.LATIN, words, 0.9f)
        val r = OcrPipeline(detector, listOf(rec), detMinSide = 32, detMaxSide = 4096).read(tall)
        assertEquals("hello\nworld\nagain", r.text)
        assertEquals(3, r.boxesFound)
        assertEquals(3, rec.calls, "each line is recognised once, not once per band that sees it")
        // boxes are in the coordinates of the whole picture
        assertTrue(r.lines.last().boxes.single().centerY in 1140.0..1170.0, r.lines.last().boxes.toString())
    }

    @Test fun exifOrientationTurnsThePicture() {
        // 3 x 2:  a b c / d e f
        val img = RgbImage(3, 2, intArrayOf(1, 2, 3, 4, 5, 6))
        assertEquals(listOf(4, 1, 5, 2, 6, 3), img.oriented(6).argb.toList()) // a quarter clockwise: 2 x 3
        assertEquals(2, img.oriented(6).width)
        assertEquals(listOf(3, 6, 2, 5, 1, 4), img.oriented(8).argb.toList())
        assertEquals(listOf(6, 5, 4, 3, 2, 1), img.oriented(3).argb.toList())
        assertEquals(listOf(3, 2, 1, 6, 5, 4), img.oriented(2).argb.toList())
        assertEquals(listOf(4, 5, 6, 1, 2, 3), img.oriented(4).argb.toList())
        assertEquals(listOf(1, 4, 2, 5, 3, 6), img.oriented(5).argb.toList())
        assertEquals(listOf(6, 3, 5, 2, 4, 1), img.oriented(7).argb.toList())
        assertTrue(img.oriented(1) === img && img.oriented(0) === img)
        assertEquals(listOf(4, 5, 6), img.rows(1, 2).argb.toList())
    }
}
