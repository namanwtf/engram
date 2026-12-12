package io.github.namanwtf.engram.core.voice

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNull

class SpeechModelsTest {
    private fun dirWith(vararg files: String): File = Files.createTempDirectory("model").toFile().also { d -> files.forEach { File(d, it).writeText("x") } }
    private val all = SpeechModels.base.files.toTypedArray()

    @Test fun picksTheBestImportedModelThatFitsInRam() {
        val base = dirWith(*all); val tiny = dirWith(*all)
        val both = ModelFiles { id -> mapOf(SpeechModels.BASE to base, SpeechModels.TINY to tiny)[id] }
        assertEquals(SpeechModels.BASE, SpeechModels.choose(both, 3_600)!!.first.modelId)
        assertEquals(SpeechModels.TINY, SpeechModels.choose(both, 1_900)!!.first.modelId) // a 2 GB phone
        assertNull(SpeechModels.choose(both, 1_200)) // too little memory for any: voice notes stay, no transcript
        assertNull(SpeechModels.choose({ null }, 8_000)) // nothing imported
    }

    @Test fun aModelWithAMissingFileIsNotUsed() {
        val half = dirWith(SpeechModels.base.encoderFile, SpeechModels.base.tokenizerFile)
        assertNull(SpeechModels.choose({ if (it == SpeechModels.BASE) half else null }, 8_000))
    }

    @Test fun whisperJsonOverridesNamesButNotTheId() {
        val d = dirWith("enc.onnx", "dec.onnx", "dec_past.onnx", "tokenizer.json")
        File(d, SpeechModels.OVERRIDE_FILE).writeText(
            """{"modelId":"other","encoderFile":"enc.onnx","decoderFile":"dec.onnx","decoderWithPastFile":"dec_past.onnx","useCacheBranch":null,"logits":"out_logits","unknown":1}""",
        )
        val (cfg, dir) = SpeechModels.choose({ if (it == SpeechModels.BASE) d else null }, 8_000)!!
        assertEquals(d, dir)
        assertEquals(SpeechModels.BASE, cfg.modelId)
        assertEquals("dec_past.onnx", cfg.decoderWithPastFile)
        assertNull(cfg.useCacheBranch)
        assertEquals("out_logits", cfg.logits)
        assertEquals(6, cfg.layers) // not overridden
        File(d, SpeechModels.OVERRIDE_FILE).writeText("{ not json")
        assertEquals(SpeechModels.base, SpeechModels.load(d, SpeechModels.base))
    }

    @Test fun cacheNamesFollowTheOptimumExport() {
        assertEquals("past_key_values.3.decoder.key", SpeechModels.base.past(3, "decoder", "key"))
        assertEquals("present.0.encoder.value", SpeechModels.tiny.present(0, "encoder", "value"))
    }

    @Test fun anOverrideThatLeavesTheModelDirectoryIsIgnored() {
        val d = dirWith(*all)
        for (bad in listOf("../../databases/engram.db", "/data/data/x/files/engram.db", "..", ".", "a/b.onnx", "sub\\x.onnx", "", "x".repeat(200))) {
            for (field in listOf("encoderFile", "decoderFile", "decoderWithPastFile", "tokenizerFile")) {
                File(d, SpeechModels.OVERRIDE_FILE).writeText("""{"$field":${kotlinx.serialization.json.JsonPrimitive(bad)}}""")
                assertEquals(SpeechModels.base, SpeechModels.load(d, SpeechModels.base), "$field = $bad")
            }
        }
        assertFailsWith<IllegalArgumentException> { SpeechModels.fileIn(d, "../x") }
        assertEquals(File(d, "enc.onnx"), SpeechModels.fileIn(d, "enc.onnx"))
        assertTrue(SpeechModels.isSafeFileName("encoder_model-q8.v2.onnx"))
    }

    @Test fun numbersInAnOverrideAreClamped() {
        val d = dirWith(*all)
        File(d, SpeechModels.OVERRIDE_FILE).writeText(
            """{"layers":100000,"heads":-3,"headDim":99999,"maxTokens":5000000,"minRamMb":10,"languages":["en","../x","HI","hi","en"]}""",
        )
        val c = SpeechModels.load(d, SpeechModels.base)
        assertEquals(32, c.layers); assertEquals(1, c.heads); assertEquals(256, c.headDim)
        assertEquals(WhisperDecoder.MAX_TEXT_TOKENS, c.maxTokens)
        assertEquals(SpeechModels.base.minRamMb, c.minRamMb, "an override cannot lower the RAM floor")
        assertEquals(listOf("en", "hi"), c.languages)
        File(d, SpeechModels.OVERRIDE_FILE).writeText("""{"nMels":128}""")
        assertEquals(SpeechModels.base, SpeechModels.load(d, SpeechModels.base), "large-v3 style 128 mel bins are not supported")
    }
}

