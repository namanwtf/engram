package io.github.namanwtf.engram.core.voice

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * The two halves of a Whisper model, as the decoding loop sees them. The phone implements this with ONNX Runtime; tests script it.
 * Nothing here knows about tensors or key/value caches: [DecoderRun] keeps its own cache between steps.
 */
interface WhisperModel : AutoCloseable {
    /** Runs the encoder on one window's log-mel spectrogram ([LogMel] layout, nMels x 3000). */
    fun encode(mel: FloatArray): EncodedAudio
    /** A fresh decoder over [audio]; each run decodes one window. */
    fun decoder(audio: EncodedAudio): DecoderRun
}

/** The encoder's output for one window. */
interface EncodedAudio : AutoCloseable

interface DecoderRun : AutoCloseable {
    /** Feeds [tokens] (the whole prompt on the first call, one token after that) and returns the logits of the last position. */
    fun step(tokens: IntArray): FloatArray
}

/** What came out of one 30-second window. */
data class WindowResult(
    val text: String,
    val tokens: List<Int>,
    val language: String?,
    val languageProbability: Float,
    /** Mean probability of the text tokens the model chose (0..1). */
    val meanProbability: Float,
    val avgLogProb: Double,
    val noSpeechProbability: Float,
    /** True when the window was judged to hold no speech and its text was dropped. */
    val skipped: Boolean,
    /** True when decoding stopped at the token limit or a repetition loop instead of at `<|endoftext|>`. */
    val truncated: Boolean,
)

data class DecodeOptions(
    /** Candidates for automatic language detection. */
    val languages: List<String> = listOf("en", "hi"),
    /** Skip detection and use this language. */
    val forcedLanguage: String? = null,
    val maxTokens: Int = 224,
    /** Whisper's own rule for silence: drop a window when P(no speech) is above this and the mean log-probability below [logProbThreshold]. */
    val noSpeechThreshold: Float = 0.6f,
    val logProbThreshold: Double = -1.0,
    /** Stop when the last tokens are the same n-gram (n up to 10) repeated this many times; the repeats are cut. */
    val maxRepeats: Int = 4,
    /** More token ids never to emit (a model's `suppress_tokens` list, for example). */
    val suppress: Set<Int> = emptySet(),
)

/**
 * Greedy decoding of one window, as Whisper does it at temperature 0 without timestamps:
 * prompt `<|startoftranscript|>`, detect the language from the logits after it (only between [DecodeOptions.languages]), then
 * `<|lang|> <|transcribe|> <|notimestamps|>`; at each step suppress every special token except `<|endoftext|>` (and, on the first
 * step, `<|endoftext|>` and a lone space), take the most likely token, stop at `<|endoftext|>` or the token limit.
 */
class WhisperDecoder(private val tokenizer: WhisperTokenizer, private val options: DecodeOptions = DecodeOptions()) {
    private val languageIds: List<Pair<String, Int>> = options.languages.mapNotNull { l -> tokenizer.language(l)?.let { l to it } }

    fun decode(model: WhisperModel, mel: FloatArray, shouldStop: () -> Boolean = { false }): WindowResult? {
        model.encode(mel).use { audio ->
            model.decoder(audio).use { run ->
                val first = run.step(intArrayOf(tokenizer.startOfTranscript))
                val noSpeech = tokenizer.noSpeech?.let { softmaxAt(first, it) } ?: 0f
                val (lang, langP) = pickLanguage(first)
                val prompt = listOfNotNull(lang?.let { tokenizer.language(it) }, tokenizer.transcribe, tokenizer.noTimestamps).toIntArray()
                var logits = run.step(prompt)
                val out = ArrayList<Int>()
                var sumLogP = 0.0
                var sumP = 0.0
                var ended = false
                for (i in 0 until options.maxTokens) {
                    if (shouldStop()) return null
                    val (tok, logP) = pick(logits, first = i == 0)
                    if (tok == tokenizer.endOfText) { ended = true; break }
                    out += tok; sumLogP += logP; sumP += exp(logP)
                    val cut = repeatTail(out)
                    if (cut > 0) { repeat(cut) { out.removeAt(out.size - 1) }; break }
                    if (i < options.maxTokens - 1) logits = run.step(intArrayOf(tok))
                }
                val n = out.size
                val avgLogP = if (n == 0) 0.0 else sumLogP / n
                val meanP = if (n == 0) 0f else (sumP / n).toFloat()
                val silent = noSpeech > options.noSpeechThreshold && avgLogP < options.logProbThreshold
                val text = if (silent) "" else tokenizer.decode(out).trim()
                return WindowResult(text, if (silent) emptyList() else out, lang, langP, meanP, avgLogP, noSpeech, silent || n == 0, !ended)
            }
        }
    }

    /** The candidate language with the highest logit, and its probability among the candidates. */
    internal fun pickLanguage(logits: FloatArray): Pair<String?, Float> {
        options.forcedLanguage?.let { return it to 1f }
        if (languageIds.isEmpty()) return null to 0f
        val best = languageIds.maxBy { logits[it.second] }
        val top = logits[best.second].toDouble()
        val z = languageIds.sumOf { exp(logits[it.second] - top) }
        return best.first to (1.0 / z).toFloat()
    }

    /** The most likely allowed token and its log-probability among the allowed tokens. */
    internal fun pick(logits: FloatArray, first: Boolean): Pair<Int, Double> {
        var best = -1
        var top = Double.NEGATIVE_INFINITY
        for (id in logits.indices) {
            if (!allowed(id, first)) continue
            val v = logits[id].toDouble()
            if (v > top) { top = v; best = id }
        }
        check(best >= 0) { "every token is suppressed" }
        var z = 0.0
        for (id in logits.indices) if (allowed(id, first)) z += exp(logits[id] - top)
        return best to -ln(z)
    }

    private fun allowed(id: Int, first: Boolean): Boolean {
        if (id in options.suppress) return false
        if (id == tokenizer.endOfText) return !first
        if (first && id == tokenizer.blank) return false
        return !tokenizer.isSpecial(id)
    }

    /** How many tokens to cut when the tail is one n-gram repeated [DecodeOptions.maxRepeats] times (keeping one copy), else 0. */
    internal fun repeatTail(t: List<Int>): Int {
        val r = options.maxRepeats
        for (n in 1..10) {
            if (t.size < n * r) break
            val start = t.size - n * r
            var same = true
            for (i in start + n until t.size) if (t[i] != t[i - n]) { same = false; break }
            if (same) return n * (r - 1)
        }
        return 0
    }

    private fun softmaxAt(logits: FloatArray, id: Int): Float {
        if (id !in logits.indices) return 0f
        var top = Float.NEGATIVE_INFINITY
        for (v in logits) if (v > top) top = v
        var z = 0.0
        for (v in logits) z += exp((v - top).toDouble())
        return (exp((logits[id] - top).toDouble()) / z).toFloat()
    }
}

/** The text of a whole voice note. */
data class TranscriptResult(
    val text: String,
    /** The languages detected, most-used first ("hi", "en"). */
    val languages: List<String>,
    /** Mean probability of every text token (0..1): the confidence shown with the transcript. */
    val confidence: Float,
    val windows: Int,
    val skippedWindows: Int,
)

/**
 * Cuts a voice note into 30-second windows and decodes each. Windows are not overlapped (without timestamps Whisper cannot say where a
 * word cut at the boundary ends), so a word that falls on a boundary may be lost or doubled. Digital silence is skipped without running
 * the model, and so is a tail shorter than [MIN_TAIL_SAMPLES] after a full window.
 */
class Transcriber(
    private val model: WhisperModel,
    private val tokenizer: WhisperTokenizer,
    private val options: DecodeOptions = DecodeOptions(),
    private val mel: LogMel = LogMel(),
) {
    private val decoder = WhisperDecoder(tokenizer, options)

    /** Null when [shouldStop] said stop (the vault locked, the job was stopped). */
    fun transcribe(samples: FloatArray, shouldStop: () -> Boolean = { false }, onWindow: (done: Int, total: Int) -> Unit = { _, _ -> }): TranscriptResult? {
        val windows = windows(samples.size)
        val texts = ArrayList<String>()
        val langs = HashMap<String, Int>()
        var probSum = 0.0
        var tokenCount = 0
        var skipped = 0
        windows.forEachIndexed { i, w ->
            if (shouldStop()) return null
            if (rms(samples, w) < SILENCE_RMS) { skipped++; onWindow(i + 1, windows.size); return@forEachIndexed }
            val r = decoder.decode(model, mel.compute(samples, w.first), shouldStop) ?: return null
            if (r.skipped) skipped++ else {
                texts += r.text
                r.language?.let { langs[it] = (langs[it] ?: 0) + r.tokens.size }
                probSum += r.meanProbability.toDouble() * r.tokens.size
                tokenCount += r.tokens.size
            }
            onWindow(i + 1, windows.size)
        }
        return TranscriptResult(
            text = texts.filter { it.isNotBlank() }.joinToString(" "),
            languages = langs.entries.sortedByDescending { it.value }.map { it.key },
            confidence = if (tokenCount == 0) 0f else (probSum / tokenCount).toFloat(),
            windows = windows.size,
            skippedWindows = skipped,
        )
    }

    companion object {
        const val WINDOW = LogMel.N_SAMPLES
        /** 0.3 s. */
        const val MIN_TAIL_SAMPLES = LogMel.SAMPLE_RATE * 3 / 10
        /** About -60 dBFS: below this a window is taken as silence. */
        const val SILENCE_RMS = 0.001

        /** Sample ranges of the windows of an [n]-sample note. */
        fun windows(n: Int): List<IntRange> {
            val out = ArrayList<IntRange>()
            var start = 0
            while (start < n) {
                val end = minOf(n, start + WINDOW)
                if (end - start >= MIN_TAIL_SAMPLES || start == 0) out += start until end
                start = end
            }
            return out
        }

        fun rms(s: FloatArray, r: IntRange): Double {
            if (r.isEmpty()) return 0.0
            var sum = 0.0
            for (i in r) sum += s[i].toDouble() * s[i]
            return sqrt(sum / (r.last - r.first + 1))
        }
    }
}
