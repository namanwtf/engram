package io.github.namanwtf.engram.core.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Whisper's byte-level BPE vocabulary (the GPT-2 scheme), for turning token ids back into text. Decoding needs only the vocabulary: each
 * token is a string of "byte characters" (GPT-2's `bytes_to_unicode` table maps every byte to a printable character), so the bytes of
 * a run of tokens are joined first and decoded as UTF-8 at the end. That matters for Hindi: one Devanagari letter is three UTF-8 bytes
 * and the model often splits it across tokens. The merges in tokenizer.json are only needed to *encode* text, which Engram never does.
 *
 * Special tokens (`<|endoftext|>`, `<|startoftranscript|>`, `<|en|>`, `<|hi|>`, `<|transcribe|>`, `<|notimestamps|>`, timestamps…) are
 * looked up by name, so the ids are whatever the imported model's tokenizer.json says.
 */
class WhisperTokenizer(vocab: Map<String, Int>, added: Map<String, Int> = emptyMap()) {
    private val idToToken: Array<String?>
    private val byName: Map<String, Int> = vocab + added
    private val addedIds: Set<Int> = added.values.toSet()

    init {
        // a hostile tokenizer.json must not make this allocate gigabytes: Whisper's vocabulary has 51,865 ids
        require(byName.size <= MAX_ID + 1) { "the tokenizer has too many tokens" }
        for ((_, id) in byName) require(id in 0..MAX_ID) { "token id $id out of range" }
        val maxId = byName.values.maxOrNull() ?: -1
        idToToken = arrayOfNulls(maxId + 1)
        for ((t, id) in byName) idToToken[id] = t
    }

    val size: Int get() = idToToken.size

    fun id(token: String): Int? = byName[token]
    fun token(id: Int): String? = idToToken.getOrNull(id)

    val endOfText: Int = need("<|endoftext|>")
    val startOfTranscript: Int = need("<|startoftranscript|>")
    val transcribe: Int = need("<|transcribe|>")
    val noTimestamps: Int = need("<|notimestamps|>")
    val translate: Int? = id("<|translate|>")
    /** Called `<|nocaptions|>` in the first releases of the vocabulary. */
    val noSpeech: Int? = id("<|nospeech|>") ?: id("<|nocaptions|>")
    /** The token of a single space, which may not be the first token of a transcript (Whisper's "suppress blank"). */
    val blank: Int? = id("Ġ")

    fun language(code: String): Int? = id("<|$code|>")

    /** Special tokens: everything from `<|endoftext|>` up (Whisper's vocabulary puts them last) and anything named `<|...|>`. */
    fun isSpecial(id: Int): Boolean {
        if (id >= endOfText) return true
        if (id in addedIds) { val t = token(id) ?: return true; return t.startsWith("<|") && t.endsWith("|>") }
        return false
    }

    /** The text of [ids]; special tokens are left out. Bytes that are not valid UTF-8 (a cut-off letter) become U+FFFD. */
    fun decode(ids: List<Int>): String {
        val bytes = java.io.ByteArrayOutputStream()
        for (id in ids) {
            if (isSpecial(id)) continue
            val t = token(id) ?: continue
            for (ch in t) {
                val b = if (ch.code < UNICODE_TO_BYTE.size) UNICODE_TO_BYTE[ch.code] else -1
                if (b >= 0) bytes.write(b) else bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** The timestamp tokens `<|0.00|>` … `<|30.00|>`. */
    fun timestamps(): Set<Int> = byName.filterKeys { TIMESTAMP.matches(it) }.values.toSet()

    /** The id of the single token whose text is exactly [text] (its UTF-8 bytes in GPT-2 characters), if the vocabulary has one. */
    fun idOfText(text: String): Int? = id(tokenString(text))

    private fun need(name: String): Int = id(name) ?: throw IllegalArgumentException("the tokenizer has no $name token")

    companion object {
        /** The largest token id accepted (four times Whisper's vocabulary). */
        const val MAX_ID = 1 shl 18
        private val TIMESTAMP = Regex("""<\|[0-9]{1,2}\.[0-9]{2}\|>""")

        /** GPT-2's bytes_to_unicode, inverted: char code -> byte, or -1. */
        private val UNICODE_TO_BYTE: IntArray = IntArray(512) { -1 }.also { inv ->
            val bs = ((('!'.code)..('~'.code)) + (('¡'.code)..('¬'.code)) + (('®'.code)..('ÿ'.code))).toMutableList()
            val cs = bs.toMutableList()
            var n = 0
            for (b in 0 until 256) if (b !in bs) { bs += b; cs += 256 + n; n++ }
            for (i in bs.indices) inv[cs[i]] = bs[i]
        }

        /** The printable character GPT-2 uses for [byte] (for building test vocabularies). */
        fun byteChar(byte: Int): Char = (0 until 512).first { UNICODE_TO_BYTE[it] == byte }.toChar()

        /** Encodes [text] as one vocabulary token string (its UTF-8 bytes in GPT-2 characters); for tests and tools. */
        fun tokenString(text: String): String = text.toByteArray(Charsets.UTF_8).joinToString("") { byteChar(it.toInt() and 0xff).toString() }

        /** Reads a Hugging Face tokenizer.json: `model.vocab` and `added_tokens`. Anything malformed is an [IllegalArgumentException]. */
        fun fromJson(text: String): WhisperTokenizer {
            try {
                val root = Json.parseToJsonElement(text).jsonObject
                val model = root["model"]?.jsonObject ?: throw IllegalArgumentException("tokenizer.json has no model")
                val vocab = (model["vocab"] as? JsonObject ?: throw IllegalArgumentException("tokenizer.json has no vocabulary"))
                    .mapValues { it.value.jsonPrimitive.int }
                val added = root["added_tokens"]?.jsonArray?.associate { e ->
                    val o = e.jsonObject
                    val content = o["content"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("an added token has no content")
                    val id = o["id"]?.jsonPrimitive?.int ?: throw IllegalArgumentException("an added token has no id")
                    content to id
                }.orEmpty()
                return WhisperTokenizer(vocab, added)
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException("tokenizer.json cannot be read", e)
            }
        }
    }
}
