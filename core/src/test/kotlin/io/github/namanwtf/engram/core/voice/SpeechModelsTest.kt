package io.github.namanwtf.engram.core.voice

import io.github.namanwtf.engram.core.models.InstalledModel
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechModelsTest {
    private fun ready(id: String) = ModelStatus.Ready(record(id), File("/models/$id-0123456789abcdef.onnx"))
    private fun record(id: String) = InstalledModel(id, "$id-0123456789abcdef.onnx", "0".repeat(64), 10, "confirmed", "00000000", 1)
    private fun allReady(m: WhisperConfig): (String) -> ModelStatus =
        { id -> if (SpeechModels.REQUIRED_ROLES.any { id == SpeechModels.fileId(m.modelId, it) }) ready(id) else ModelStatus.NotInstalled }

    @Test fun everySpeechModelHasItsFilesInThePinTable() {
        val c = ModelCatalog.builtIn()
        for (m in SpeechModels.all) {
            val files = c.filesOf(m.modelId)
            for (role in SpeechModels.REQUIRED_ROLES + SpeechModels.ROLE_GENERATION_CONFIG) {
                val spec = c[SpeechModels.fileId(m.modelId, role)] ?: error("${m.modelId}: no $role in models.json")
                assertTrue(spec in files)
                assertEquals("speech", spec.feature)
                assertEquals(role, spec.role)
                assertEquals(m.minRamMb, spec.minRamMb.toLong(), "the pin table and the speech code agree on the RAM floor")
                assertEquals("MIT", spec.licence) // OpenAI's release of the Whisper code and weights (docs/licenses.md)
                assertEquals(if (role == SpeechModels.ROLE_ENCODER || role == SpeechModels.ROLE_DECODER) "onnx" else "text", spec.format)
                // the file comes from this model's own export, at a fixed revision
                assertTrue(spec.downloadUrl.startsWith("https://huggingface.co/onnx-community/${m.modelId.removePrefix("speech-")}/resolve/"), spec.id)
            }
            assertEquals("encoder_model_quantized.onnx", c[SpeechModels.fileId(m.modelId, "encoder")]!!.fileName)
            assertEquals("decoder_model_merged_quantized.onnx", c[SpeechModels.fileId(m.modelId, "decoder")]!!.fileName)
            assertEquals("tokenizer.json", c[SpeechModels.fileId(m.modelId, "tokenizer")]!!.fileName)
            assertEquals(Suppression.GENERATION_CONFIG, c[SpeechModels.fileId(m.modelId, "generation-config")]!!.fileName)
        }
        // nothing else claims to be a speech file
        assertTrue(c.forFeature("speech").all { s -> SpeechModels.all.any { it.modelId == s.model } })
    }

    @Test fun picksTheBestReadyModelThatFitsInRam() {
        val states = SpeechModels.all.associate { it.modelId to SpeechModels.state(it, allReady(it), SpeechFit.Fits) }
        assertEquals(SpeechModels.BASE, SpeechModels.choose(states, 3_600)!!.first.modelId)
        assertEquals(SpeechModels.TINY, SpeechModels.choose(states, 1_900)!!.first.modelId) // a 2 GB phone
        assertNull(SpeechModels.choose(states, 1_200)) // too little memory for any: voice notes stay, no transcript
        assertNull(SpeechModels.choose(emptyMap(), 8_000)) // nothing imported
        val onlyTiny = states + (SpeechModels.BASE to SpeechModelState.Partial(listOf("speech-whisper-base-decoder")))
        assertEquals(SpeechModels.TINY, SpeechModels.choose(onlyTiny, 8_000)!!.first.modelId)
    }

    @Test fun whatTheFilesAddUpTo() {
        val m = SpeechModels.tiny
        val enc = SpeechModels.fileId(m.modelId, "encoder"); val dec = SpeechModels.fileId(m.modelId, "decoder"); val tok = SpeechModels.fileId(m.modelId, "tokenizer")
        val gen = SpeechModels.fileId(m.modelId, "generation-config")
        assertEquals(SpeechModelState.NotInstalled, SpeechModels.state(m, { ModelStatus.NotInstalled }, null))
        // a generation config alone is not a model
        assertEquals(SpeechModelState.NotInstalled, SpeechModels.state(m, { if (it == gen) ready(it) else ModelStatus.NotInstalled }, null))
        assertEquals(SpeechModelState.Partial(listOf(dec, tok)), SpeechModels.state(m, { if (it == enc) ready(it) else ModelStatus.NotInstalled }, null))
        val damaged = { id: String -> if (id == dec) ModelStatus.Damaged(record(id)) else allReady(m)(id) }
        assertEquals(SpeechModelState.Damaged(listOf(dec)), SpeechModels.state(m, damaged, SpeechFit.Fits))
        val pin = { id: String -> if (id == tok) ModelStatus.PinChanged(record(id)) else allReady(m)(id) }
        assertEquals(SpeechModelState.Mismatch(listOf(tok)), SpeechModels.state(m, pin, SpeechFit.Fits))
        assertEquals(SpeechModelState.Mismatch(emptyList(), "x"), SpeechModels.state(m, allReady(m), SpeechFit.Mismatch("x")))
        assertEquals(SpeechModelState.Damaged(listOf(enc, dec, tok), unopenable = true), SpeechModels.state(m, allReady(m), SpeechFit.Unopenable("y")))
        // not opened yet: ready; the files are the inventory's own
        val r = assertIs<SpeechModelState.Ready>(SpeechModels.state(m, allReady(m), null))
        assertEquals(File("/models/$enc-0123456789abcdef.onnx"), r.files.encoder)
        assertNull(r.files.generationConfig)
        // a damaged optional file is left out, it does not stop the model
        val genDamaged = { id: String -> if (id == gen) ModelStatus.Damaged(record(id)) else allReady(m)(id) }
        assertNull(assertIs<SpeechModelState.Ready>(SpeechModels.state(m, genDamaged, SpeechFit.Fits)).files.generationConfig)
        val withGen = { id: String -> if (id == gen) ready(id) else allReady(m)(id) }
        assertEquals(File("/models/$gen-0123456789abcdef.onnx"), assertIs<SpeechModelState.Ready>(SpeechModels.state(m, withGen, SpeechFit.Fits)).files.generationConfig)
    }

    @Test fun cacheNamesFollowTheOptimumExport() {
        assertEquals("past_key_values.3.decoder.key", SpeechModels.base.past(3, "decoder", "key"))
        assertEquals("present.0.encoder.value", SpeechModels.tiny.present(0, "encoder", "value"))
        assertEquals(384, SpeechModels.tiny.width); assertEquals(512, SpeechModels.base.width)
    }

    private companion object {
        /** Whisper's 99 languages in vocabulary order: English first, Hindi 18th; the rest stand in under placeholder names. */
        val LANGS = listOf("en", "zh", "de", "es", "ru", "ko", "fr", "ja", "pt", "tr", "pl", "ca", "nl", "ar", "sv", "it", "id", "hi") + (18 until 99).map { "x$it" }

        /**
         * A tokenizer laid out as Whisper's: ordinary tokens, then `<|endoftext|>`, `<|startoftranscript|>`, the languages, the task
         * tokens, `<|notimestamps|>` and 1,501 timestamps. Multilingual: 51,865 ids, start of transcript 50,258. English-only (`.en`):
         * the same special tokens, every language included, one id lower, 51,864 ids.
         */
        fun whisperTokenizer(english: Boolean, timestamps: Boolean = true, langs: List<String> = LANGS): WhisperTokenizer {
            val ordinary = if (english) 50_256 else 50_257
            val vocab = HashMap<String, Int>(ordinary * 2).apply { for (i in 0 until ordinary) put("t$i", i) }
            val added = LinkedHashMap<String, Int>()
            var id = ordinary
            for (t in listOf("<|endoftext|>", "<|startoftranscript|>") + langs.map { "<|$it|>" } +
                listOf("<|translate|>", "<|transcribe|>", "<|startoflm|>", "<|startofprev|>", "<|nospeech|>", "<|notimestamps|>")) added[t] = id++
            if (timestamps) repeat(1501) { added["<|" + String.format(java.util.Locale.ROOT, "%.2f", it * 0.02) + "|>"] = id++ }
            return WhisperTokenizer(vocab, added)
        }

        val multilingual = whisperTokenizer(english = false)
        val englishOnly = whisperTokenizer(english = true)
    }

    @Test fun theTestTokenizersHaveWhispersLayout() {
        assertEquals(51_865, multilingual.size); assertEquals(50_258, multilingual.startOfTranscript); assertEquals(50_276, multilingual.id("<|hi|>"))
        assertEquals(51_864, englishOnly.size); assertEquals(50_257, englishOnly.startOfTranscript)
        assertEquals(50_275, englishOnly.id("<|hi|>"), "an English-only tokenizer still lists the language tokens")
    }

    /** What an Optimum export of [m] declares, with the dimensions it leaves open as -1. */
    private fun shapes(m: WhisperConfig, layers: Int = m.layers, heads: Int = m.heads, width: Int = m.width, vocab: Long = 51_865, mels: Long = 80): WhisperShapes {
        val past = HashMap<String, LongArray>()
        for (l in 0 until layers) for (k in listOf("decoder", "encoder")) for (kv in listOf("key", "value")) past[m.past(l, k, kv)] = longArrayOf(-1, heads.toLong(), -1, 64)
        return WhisperShapes(
            encoderInputs = mapOf(m.encoderInput to longArrayOf(-1, mels, 3000)),
            encoderOutputs = mapOf(m.encoderOutput to longArrayOf(-1, 1500, width.toLong())),
            cachedDecoderInputs = past + mapOf(m.decoderInputIds to longArrayOf(-1, -1), m.decoderEncoderStates to longArrayOf(-1, 1500, width.toLong()), "use_cache_branch" to longArrayOf(1)),
            decoderOutputs = mapOf(m.logits to longArrayOf(-1, -1, vocab)),
        )
    }

    @Test fun filesThatBelongTogetherFit() {
        assertEquals(SpeechFit.Fits, SpeechFit.check(SpeechModels.tiny, shapes(SpeechModels.tiny), multilingual))
        assertEquals(SpeechFit.Fits, SpeechFit.check(SpeechModels.base, shapes(SpeechModels.base), multilingual))
        // an export that leaves every size open is not held against it
        val open = shapes(SpeechModels.tiny).let { s -> s.copy(encoderOutputs = s.encoderOutputs.mapValues { longArrayOf(-1, -1, -1) }, decoderOutputs = s.decoderOutputs.mapValues { longArrayOf(-1, -1, -1) }) }
        assertEquals(SpeechFit.Fits, SpeechFit.check(SpeechModels.tiny, open, multilingual))
    }

    @Test fun filesOfAnotherModelDoNotFit() {
        val tiny = SpeechModels.tiny; val base = SpeechModels.base
        // base's encoder imported in tiny's place
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny).copy(encoderOutputs = shapes(base).encoderOutputs), multilingual))
        // base's decoder: more layers and heads
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny).copy(cachedDecoderInputs = shapes(base).cachedDecoderInputs), multilingual))
        // tiny's decoder under base: too few layers
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(base, shapes(base, layers = 4), multilingual))
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny, layers = 5), multilingual))
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny, heads = 8), multilingual))
        // large-v3 reads 128 mel bins
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny, mels = 128), multilingual))
        // an English-only (.en) model, whole or mixed with a multilingual one, though its tokenizer lists <|hi|>
        for ((decoderVocab, tok) in listOf(51_864L to englishOnly, 51_864L to multilingual, 51_865L to englishOnly, -1L to englishOnly)) {
            val why = assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny, vocab = decoderVocab), tok), "$decoderVocab ${tok.size}").why
            assertTrue("English-only" in why, why)
        }
        // the tokenizer and the decoder must agree exactly: large-v3's 51,866, or a tokenizer without its timestamp tokens
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny, vocab = 51_866), multilingual))
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny), whisperTokenizer(english = false, timestamps = false)))
        // a tokenizer without Hindi
        val why = assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny), whisperTokenizer(english = false, langs = LANGS.map { if (it == "hi") "xhi" else it }))).why
        assertTrue("<|hi|>" in why, why)
        // a file that is not a Whisper decoder at all, an encoder without its input
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny).copy(cachedDecoderInputs = mapOf("x" to longArrayOf(1))), multilingual))
        assertIs<SpeechFit.Mismatch>(SpeechFit.check(tiny, shapes(tiny).copy(encoderInputs = emptyMap()), multilingual))
    }
}
