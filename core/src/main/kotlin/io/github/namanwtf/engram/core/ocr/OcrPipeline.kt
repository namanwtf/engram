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

/**
 * Detection, then for each box a straightened crop, recognition with each of the chosen scripts' models (the most confident reading
 * wins), then reading order. Everything here is plain Kotlin; only the two networks are behind interfaces (ONNX Runtime on the phone,
 * fakes in tests).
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
) {
    init { require(recognizers.isNotEmpty()) { "no recognition model" } }

    /** Reads [image]. [shouldStop] is asked between boxes; when it says yes, what was read so far is returned with `stopped = true`. */
    fun read(image: RgbImage, shouldStop: () -> Boolean = { false }): OcrResult {
        val input = DetPreprocess.tensor(image, detMinSide, detMaxSide)
        val map = detector.probabilityMap(input)
        require(map.size == input.width * input.height) { "detector output ${map.size}, expected ${input.width}x${input.height}" }
        val found = post.boxes(map, input.width, input.height, image.width, image.height)
        val read = ArrayList<ReadBox>()
        var stopped = false
        for (box in found.sortedWith(compareBy<TextBox>({ it.quad.centerY }, { it.quad.minX })).take(maxBoxes)) {
            if (shouldStop()) { stopped = true; break }
            val crop = PerspectiveCrop.crop(image, box.quad)
            val tensor = RecPreprocess.tensor(crop)
            var best: Decoded? = null
            var bestScript: OcrScript? = null
            for (r in recognizers) {
                val out = r.run(tensor)
                val d = CtcDecoder.decode(out.scores, out.steps, out.classes, r.dictionary)
                if (best == null || d.confidence > best.confidence) { best = d; bestScript = r.script }
            }
            val b = best ?: continue
            if (b.text.isBlank() || b.confidence < dropScore) continue
            read.add(ReadBox(box.quad, b.text.trim(), b.confidence, bestScript))
        }
        val lines = ReadingOrder.lines(read).map { l ->
            val text = l.joinToString(" ") { it.text }
            var w = 0; var s = 0.0
            for (b in l) { w += b.text.length; s += b.confidence * b.text.length }
            val script = l.groupingBy { it.script }.eachCount().maxByOrNull { it.value }?.key
            OcrLine(text, if (w == 0) 0f else (s / w).toFloat(), l.map { it.quad }, script)
        }
        return OcrResult(lines, found.size, stopped)
    }
}
