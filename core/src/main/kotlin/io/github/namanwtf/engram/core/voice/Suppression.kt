package io.github.namanwtf.engram.core.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The tokens never to emit ([always]) and never to start with ([atBegin]). */
data class Suppress(val always: Set<Int>, val atBegin: Set<Int>)

/**
 * Whisper's token suppression. A model's `generation_config.json` (published with the Hugging Face exports) lists `suppress_tokens`
 * (non-speech symbols such as `♪`, `(`, `[`, `<<`) and `begin_suppress_tokens` (a blank and `<|endoftext|>`); when the model directory
 * has no such file, the same non-speech list is built from the vocabulary the way Whisper's own `non_speech_tokens` builds it. The
 * timestamp tokens are suppressed in both cases (Engram decodes without timestamps). `<|endoftext|>` is never in [Suppress.always].
 */
object Suppression {
    const val GENERATION_CONFIG = "generation_config.json"

    private val json = Json { ignoreUnknownKeys = true }

    /** The suppression for [tok]: from [generationConfig] (the file's text) when it lists any, else built from the vocabulary. */
    fun forModel(tok: WhisperTokenizer, generationConfig: String?): Suppress {
        val fromFile = generationConfig?.let { runCatching { fromGenerationConfig(it) }.getOrNull() }
        val always = (fromFile?.always?.takeIf { it.isNotEmpty() } ?: nonSpeech(tok)) + tok.timestamps() - tok.endOfText
        return Suppress(always, fromFile?.atBegin.orEmpty())
    }

    /** The two lists of a generation_config.json, or null when it has neither. Ids outside 0..[WhisperTokenizer.MAX_ID] are dropped. */
    fun fromGenerationConfig(text: String): Suppress? {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return null
        fun ids(key: String): Set<Int>? = (root[key] as? JsonArray)?.mapNotNull { e -> runCatching { e.jsonPrimitive.intOrNull }.getOrNull() }
            ?.filter { it in 0..WhisperTokenizer.MAX_ID }?.toSet()
        val always = ids("suppress_tokens"); val begin = ids("begin_suppress_tokens")
        if (always == null && begin == null) return null
        return Suppress(always.orEmpty(), begin.orEmpty())
    }

    /**
     * Whisper's non-speech tokens, looked up in the vocabulary: each symbol, alone or after a space, when it is a single token, and
     * for the musical signs the first token of their bytes even when they take several. (Whisper finds that first token with the BPE
     * merges; here it is the longest vocabulary token the bytes start with, which is the same for the byte-level tokens these are.)
     */
    fun nonSpeech(tok: WhisperTokenizer): Set<Int> {
        val symbols = "\"#()*+/:;<=>@[\\]^_`{|}~「」『』".map { it.toString() } +
            "<< >> <<< >>> -- --- -( -[ (' (\" (( )) ((( ))) [[ ]] {{ }} ♪♪ ♪♪♪".split(' ')
        val misc = "♩♪♫♬♭♮♯".map { it.toString() }
        val out = HashSet<Int>()
        listOfNotNull(tok.idOfText(" -"), tok.idOfText(" '")).forEach { out += it }
        for (sym in symbols + misc) for (text in listOf(sym, " $sym")) {
            val whole = tok.idOfText(text)
            if (whole != null) { out += whole; continue }
            if (sym in misc) firstToken(tok, text)?.let { out += it }
        }
        return out
    }

    private fun firstToken(tok: WhisperTokenizer, text: String): Int? {
        val chars = WhisperTokenizer.tokenString(text)
        for (end in chars.length downTo 1) tok.id(chars.substring(0, end))?.let { return it }
        return null
    }
}
