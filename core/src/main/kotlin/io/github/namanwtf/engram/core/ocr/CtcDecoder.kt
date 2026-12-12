package io.github.namanwtf.engram.core.ocr

import kotlin.math.exp

/**
 * The recogniser's alphabet in PaddleOCR's layout: class 0 is the CTC blank, then one class per line of the dictionary file, then a
 * space (PaddleOCR's `use_space_char`). A dictionary line is one token: usually one code point; for Devanagari the vowel signs and the
 * virama are tokens of their own, and the model emits them in logical (Unicode) order after their consonant.
 */
class CtcDictionary(tokens: List<String>, withSpace: Boolean = true) {
    val classes: List<String> = buildList { add(""); addAll(tokens); if (withSpace) add(" ") }
    val size get() = classes.size

    /** True when a model with [modelClasses] output classes was trained on this list: blank, one class per token, and the space. */
    fun matches(modelClasses: Int) = modelClasses == size

    companion object {
        const val MAX_TOKENS = 50_000
        const val MAX_TOKEN_CHARS = 16

        /**
         * Reads a PaddleOCR dictionary (one token per line, UTF-8). A trailing CR is dropped from each line and empty lines at the end
         * are ignored; an empty line inside the file stays a class (PaddleOCR counts it, so the class numbers stay aligned). The file is
         * refused when it is not a plausible dictionary (too many or too long lines).
         */
        fun parse(text: String): CtcDictionary {
            val lines = text.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }.dropLastWhile { it.isEmpty() }
            require(lines.isNotEmpty()) { "the dictionary is empty" }
            require(lines.size <= MAX_TOKENS) { "the dictionary has ${lines.size} lines" }
            require(lines.all { it.length <= MAX_TOKEN_CHARS }) { "a dictionary line is too long" }
            return CtcDictionary(lines)
        }
    }
}

/**
 * The recogniser's output has a different number of classes than its dictionary (blank + tokens + space). Every class after the first
 * difference would map to the wrong character, so nothing is decoded: the pair is refused instead of storing shifted text.
 */
class DictionaryMismatch(val script: OcrScript?, val modelClasses: Int, val dictionaryClasses: Int) :
    IllegalStateException("the model has $modelClasses classes, the dictionary $dictionaryClasses")

data class Decoded(val text: String, val confidence: Float, val kept: Int)

/** Greedy CTC decoding: the best class per time step, repeats merged, blanks dropped. Confidence is the mean probability of the kept steps. */
object CtcDecoder {
    /**
     * [scores] holds [steps] rows of [classes] values (the model's output for one line). Rows that are not probabilities (a model exported
     * without its final softmax) are turned into probabilities first, so the confidence means the same for every model. Throws
     * [DictionaryMismatch] when [classes] is not the dictionary's size.
     */
    fun decode(scores: FloatArray, steps: Int, classes: Int, dict: CtcDictionary): Decoded {
        require(scores.size >= steps * classes) { "output too short" }
        if (!dict.matches(classes)) throw DictionaryMismatch(null, classes, dict.size)
        val sb = StringBuilder()
        var prev = -1
        var sum = 0.0
        var kept = 0
        val row = FloatArray(classes)
        for (t in 0 until steps) {
            System.arraycopy(scores, t * classes, row, 0, classes)
            toProbabilities(row)
            var best = 0
            for (c in 1 until classes) if (row[c] > row[best]) best = c
            if (best != 0 && best != prev) {
                sb.append(dict.classes[best]); sum += row[best]; kept++
            }
            prev = best
        }
        return Decoded(sb.toString(), if (kept == 0) 0f else (sum / kept).toFloat(), kept)
    }

    /** Softmax in place unless the row already is a probability distribution (all values in [0, 1], summing to about 1). */
    internal fun toProbabilities(row: FloatArray) {
        var s = 0.0
        var inRange = true
        for (v in row) { if (v < 0f || v > 1f || v.isNaN()) inRange = false; s += v }
        if (inRange && s in 0.98..1.02) return
        var m = Float.NEGATIVE_INFINITY
        for (v in row) if (v > m) m = v
        var z = 0.0
        for (i in row.indices) { val e = exp((row[i] - m).toDouble()); row[i] = e.toFloat(); z += e }
        for (i in row.indices) row[i] = (row[i] / z).toFloat()
    }
}
