package io.github.namanwtf.engram.core.ocr

import kotlin.math.max
import kotlin.math.min

/** The writing systems Engram can read from pictures. Each needs its own recognition model and dictionary (docs/models.md). */
enum class OcrScript(val wire: String) {
    LATIN("latin"), DEVANAGARI("devanagari");

    companion object { fun parse(s: String?) = entries.firstOrNull { it.wire == s } }
}

/** Which scripts to read, from the phone's language and the "also read Hindi" setting. */
object OcrLanguages {
    /** Languages of India and Nepal usually written in Devanagari. */
    private val DEVANAGARI_LANGUAGES = setOf("hi", "mr", "ne", "sa", "kok", "mai", "bho", "doi", "new")

    /**
     * Latin is always read (English, Hinglish, numbers, the names of apps and places). Devanagari is read when the phone's language is
     * written in it, or when the person switched on "also read Hindi"; it comes first when it is the phone's own script.
     */
    fun scripts(localeLanguage: String, alsoHindi: Boolean): List<OcrScript> {
        val devanagariPhone = localeLanguage.lowercase() in DEVANAGARI_LANGUAGES
        return when {
            devanagariPhone -> listOf(OcrScript.DEVANAGARI, OcrScript.LATIN)
            alsoHindi -> listOf(OcrScript.LATIN, OcrScript.DEVANAGARI)
            else -> listOf(OcrScript.LATIN)
        }
    }
}

/** Runs the detection network: a [Chw] picture in, a probability map of the same height and width out. */
fun interface DetectionModel {
    fun probabilityMap(input: Chw): FloatArray
}

/** The raw output of a recognition network for one line: [steps] rows of [classes] scores. */
class RecOutput(val scores: FloatArray, val steps: Int, val classes: Int)

interface RecognitionModel {
    val script: OcrScript
    val dictionary: CtcDictionary
    fun run(input: Chw): RecOutput
}

data class OcrLine(val text: String, val confidence: Float, val boxes: List<Quad>, val script: OcrScript?)

data class OcrResult(val lines: List<OcrLine>, val boxesFound: Int, val stopped: Boolean) {
    /** The lines top to bottom, the words of a line left to right. */
    val text: String get() = lines.joinToString("\n") { it.text }

    /** Mean CTC confidence over every character kept (a long confident line counts more than a short doubtful one). 0 when nothing was read. */
    val confidence: Float get() {
        var w = 0; var s = 0.0
        for (l in lines) { val n = max(1, l.text.length); w += n; s += l.confidence * n }
        return if (w == 0) 0f else (s / w).toFloat()
    }
}

/** A recognised box before lines are formed. */
data class ReadBox(val quad: Quad, val text: String, val confidence: Float, val script: OcrScript?)

object ReadingOrder {
    /**
     * Groups boxes into lines and orders them: top to bottom, and left to right inside a line. A box joins the current line when its
     * vertical extent overlaps the line's by at least half of the smaller height; otherwise it starts a new line. Boxes are taken by
     * their vertical centre, so a slightly taller word does not jump ahead of its neighbours.
     */
    fun lines(boxes: List<ReadBox>): List<List<ReadBox>> {
        if (boxes.isEmpty()) return emptyList()
        val sorted = boxes.sortedWith(compareBy<ReadBox>({ it.quad.centerY }, { it.quad.minX }))
        val lines = ArrayList<MutableList<ReadBox>>()
        var top = 0.0; var bottom = 0.0
        for (b in sorted) {
            val bt = b.quad.minY; val bb = b.quad.maxY
            val current = lines.lastOrNull()
            if (current != null) {
                val overlap = min(bottom, bb) - max(top, bt)
                val smaller = min(bottom - top, bb - bt)
                if (smaller > 0 && overlap >= 0.5 * smaller) {
                    current.add(b); top = min(top, bt); bottom = max(bottom, bb); continue
                }
            }
            lines.add(mutableListOf(b)); top = bt; bottom = bb
        }
        return lines.map { l -> l.sortedBy { it.quad.minX } }
    }
}

/** A horizontal band of a tall picture: detection runs on rows [top, bottom); boxes whose centre falls in [ownTop, ownBottom) are its own. */
data class Strip(val top: Int, val bottom: Int, val ownTop: Int, val ownBottom: Int)

object Strips {
    /** Pictures taller than this many times their width are read in bands. */
    const val ASPECT = 2.5

    /**
     * Cuts a picture taller than [aspect] times its width into square-ish bands overlapping by [overlap] of their height; a shorter
     * picture is one band. Shrinking a long screenshot to fit the detector whole would make its text too small to find, and decoding
     * it whole would take too much memory. Each band owns the rows up to the middle of its overlaps, so a line that crosses a cut is
     * kept once, from the band that holds all of it (as long as it is lower than the overlap).
     */
    fun plan(width: Int, height: Int, aspect: Double = ASPECT, overlap: Double = 0.1): List<Strip> {
        if (height <= width * aspect) return listOf(Strip(0, height, 0, height))
        val sh = min(height, max(width, 64))
        val step = max(1, sh - max(1, (sh * overlap).toInt()))
        val tops = ArrayList<Int>()
        var t = 0
        while (t + sh < height) { tops += t; t += step }
        tops += height - sh
        return tops.mapIndexed { i, top ->
            val bottom = top + sh
            val ownTop = if (i == 0) 0 else (top + tops[i - 1] + sh) / 2
            val ownBottom = if (i == tops.lastIndex) height else (tops[i + 1] + bottom) / 2
            Strip(top, bottom, ownTop, ownBottom)
        }
    }

    /** True when two boxes (taken as their bounding rectangles) overlap by more than half of the smaller one: the same text found twice. */
    fun sameText(a: Quad, b: Quad): Boolean {
        val ix = min(a.maxX, b.maxX) - max(a.minX, b.minX)
        val iy = min(a.maxY, b.maxY) - max(a.minY, b.minY)
        if (ix <= 0 || iy <= 0) return false
        val smaller = min((a.maxX - a.minX) * (a.maxY - a.minY), (b.maxX - b.minX) * (b.maxY - b.minY))
        return smaller > 0 && ix * iy > 0.5 * smaller
    }
}

/**
 * Detection, then for each box a straightened crop, recognition with each of the chosen scripts' models (the most confident reading
 * wins), then reading order. A picture much taller than wide is read in overlapping bands ([Strips]). Everything here is plain Kotlin;
 * only the two networks are behind interfaces (ONNX Runtime on the phone, fakes in tests).
 */
class OcrPipeline(
    private val detector: DetectionModel,
    private val recognizers: List<RecognitionModel>,
    private val post: DbPostProcess = DbPostProcess(),
    /** Readings below this confidence are dropped (PaddleOCR's `drop_score`). */
    private val dropScore: Float = 0.5f,
    /** At most this many boxes are read, so one busy picture cannot run for minutes. */
    private val maxBoxes: Int = 300,
    private val detMinSide: Int = 736,
    private val detMaxSide: Int = 2000,
    /** Pictures taller than this many times their width are read in bands. */
    private val stripAspect: Double = Strips.ASPECT,
    private val stripOverlap: Double = 0.1,
) {
    init { require(recognizers.isNotEmpty()) { "no recognition model" } }

    /**
     * Reads [image]. [shouldStop] is asked between boxes; when it says yes, what was read so far is returned with `stopped = true`.
     * Throws [DictionaryMismatch] when a recogniser's output does not fit its dictionary (nothing is returned that could be shifted),
     * and [ModelRunFailure] when a network's output has the wrong shape.
     */
    fun read(image: ImageSource, shouldStop: () -> Boolean = { false }): OcrResult {
        val read = ArrayList<ReadBox>()
        val kept = ArrayList<Quad>()
        var stopped = false
        var boxes = 0
        strips@ for (strip in Strips.plan(image.width, image.height, stripAspect, stripOverlap)) {
            if (shouldStop()) { stopped = true; break }
            val band = image.rows(strip.top, strip.bottom)
            try {
                val input = DetPreprocess.tensor(band, detMinSide, detMaxSide)
                val map = detector.probabilityMap(input)
                input.data.fill(0f)
                if (map.size != input.width * input.height) throw ModelRunFailure(null, "detector output ${map.size}, expected ${input.width}x${input.height}")
                val found = post.boxes(map, input.width, input.height, band.width, band.height)
                for (box in found.sortedWith(compareBy<TextBox>({ it.quad.centerY }, { it.quad.minX }))) {
                    val global = box.quad.shifted(strip.top.toDouble())
                    if (global.centerY < strip.ownTop || global.centerY >= strip.ownBottom) continue // the neighbouring band's
                    if (kept.any { Strips.sameText(it, global) }) continue
                    if (boxes >= maxBoxes) break@strips
                    if (shouldStop()) { stopped = true; break@strips }
                    kept += global; boxes++
                    val crop = PerspectiveCrop.crop(band, box.quad)
                    val tensor = RecPreprocess.tensor(crop)
                    crop.argb.fill(0)
                    var best: Decoded? = null
                    var bestScript: OcrScript? = null
                    for (r in recognizers) {
                        val out = r.run(tensor)
                        if (out.steps <= 0 || out.classes <= 0 || out.scores.size < out.steps * out.classes) throw ModelRunFailure(r.script, "recognition output ${out.steps}x${out.classes}")
                        if (!r.dictionary.matches(out.classes)) throw DictionaryMismatch(r.script, out.classes, r.dictionary.size)
                        val d = CtcDecoder.decode(out.scores, out.steps, out.classes, r.dictionary)
                        if (best == null || d.confidence > best.confidence) { best = d; bestScript = r.script }
                    }
                    tensor.data.fill(0f)
                    val b = best ?: continue
                    if (b.text.isBlank() || b.confidence < dropScore) continue
                    read.add(ReadBox(global, b.text.trim(), b.confidence, bestScript))
                }
            } finally {
                if (band !== image) band.argb.fill(0)
            }
        }
        val lines = ReadingOrder.lines(read).map { l ->
            val text = l.joinToString(" ") { it.text }
            var w = 0; var s = 0.0
            for (b in l) { w += b.text.length; s += b.confidence * b.text.length }
            val script = l.groupingBy { it.script }.eachCount().maxByOrNull { it.value }?.key
            OcrLine(text, if (w == 0) 0f else (s / w).toFloat(), l.map { it.quad }, script)
        }
        return OcrResult(lines, boxes, stopped)
    }
}
