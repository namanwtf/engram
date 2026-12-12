package io.github.namanwtf.engram.core.voice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Where an imported model's files are. The import itself (file picker, SHA-256 pins, the list on the Privacy screen) is built elsewhere;
 * speech only asks for a model's directory and gets null when the model has not been imported.
 */
fun interface ModelFiles {
    fun path(modelId: String): File?
}

/**
 * How to run one Whisper export. The defaults are the input and output names of the ONNX exports made by Hugging Face Optimum
 * (as published by onnx-community: `encoder_model*.onnx`, `decoder_model_merged*.onnx` with a `use_cache_branch` input). Another export
 * can be described by a `whisper.json` file next to the model files that overrides any of these fields.
 *
 * `whisper.json` is **not pinned** (only the model files are): it is a plain file in the app's private model directory, so only Engram,
 * or someone who can already replace the model files there, can write it. It is still read as untrusted: file names must be plain names
 * in the model directory (`[A-Za-z0-9._-]`, no `..`), and every number is clamped to a sane range ([SpeechModels.sane]).
 */
@Serializable
data class WhisperConfig(
    val modelId: String,
    val encoderFile: String = "encoder_model_quantized.onnx",
    /** A merged decoder (first step and cached steps in one file) or, with [decoderWithPastFile], the first-step decoder. */
    val decoderFile: String = "decoder_model_merged_quantized.onnx",
    /** Set for an export that has separate `decoder_model` and `decoder_with_past_model` files. */
    val decoderWithPastFile: String? = null,
    val tokenizerFile: String = "tokenizer.json",
    val nMels: Int = LogMel.N_MELS,
    val layers: Int,
    val heads: Int,
    val headDim: Int = 64,
    val encoderInput: String = "input_features",
    val encoderOutput: String = "last_hidden_state",
    val decoderInputIds: String = "input_ids",
    val decoderEncoderStates: String = "encoder_hidden_states",
    /** The boolean input of a merged decoder that picks the cached branch; null for an export without one. */
    val useCacheBranch: String? = "use_cache_branch",
    /** `{layer}` 0.., `{kind}` decoder | encoder, `{kv}` key | value. */
    val pastPattern: String = "past_key_values.{layer}.{kind}.{kv}",
    val presentPattern: String = "present.{layer}.{kind}.{kv}",
    val logits: String = "logits",
    /** Total RAM (as Android reports it, a little below the nominal size) below which this model is not offered. */
    val minRamMb: Long,
    /** Languages the language detection chooses between. Whisper knows 99; Engram is built for English and Hindi. */
    val languages: List<String> = listOf("en", "hi"),
    /** Text tokens per 30-second window: Whisper's 448-token context less the prompt and a margin (a window that needs more is split). */
    val maxTokens: Int = WhisperDecoder.MAX_TEXT_TOKENS,
) {
    fun past(layer: Int, kind: String, kv: String) = pastPattern.replace("{layer}", layer.toString()).replace("{kind}", kind).replace("{kv}", kv)
    fun present(layer: Int, kind: String, kv: String) = presentPattern.replace("{layer}", layer.toString()).replace("{kind}", kind).replace("{kv}", kv)
    val files: List<String> get() = listOfNotNull(encoderFile, decoderFile, decoderWithPastFile, tokenizerFile)
}

/** The speech models Engram knows. Model ids and file names are listed in docs/models.md so the import can pin them. */
object SpeechModels {
    const val BASE = "speech-whisper-base"
    const val TINY = "speech-whisper-tiny"
    const val OVERRIDE_FILE = "whisper.json"

    /** whisper-base: 6 layers, 8 heads, d_model 512. About 3 GB of RAM recommended. */
    val base = WhisperConfig(modelId = BASE, layers = 6, heads = 8, minRamMb = 2_700)
    /** whisper-tiny: 4 layers, 6 heads, d_model 384. Works in about 2 GB of RAM; less accurate, especially for Hindi. */
    val tiny = WhisperConfig(modelId = TINY, layers = 4, heads = 6, minRamMb = 1_700)

    /** Best first. */
    val all = listOf(base, tiny)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The model to use: the best one that is imported (all its files present) and fits in [totalRamMb]. Null when none is, and then
     * voice notes are kept without text and "Transcribe now" is not offered.
     */
    fun choose(files: ModelFiles, totalRamMb: Long): Pair<WhisperConfig, File>? {
        for (m in all) {
            if (totalRamMb < m.minRamMb) continue
            val dir = files.path(m.modelId) ?: continue
            val cfg = load(dir, m)
            if (cfg.files.all { File(dir, it).isFile }) return cfg to dir
        }
        return null
    }

    /** [default], with the fields a `whisper.json` in [dir] sets. A broken or unsafe override file is ignored. */
    fun load(dir: File, default: WhisperConfig): WhisperConfig {
        val f = File(dir, OVERRIDE_FILE)
        if (!f.isFile || f.length() > MAX_OVERRIDE_BYTES) return default
        return runCatching { merge(default, f.readText()) }.getOrDefault(default)
    }

    internal fun merge(default: WhisperConfig, overrideJson: String): WhisperConfig {
        val base = json.encodeToJsonElement(WhisperConfig.serializer(), default) as kotlinx.serialization.json.JsonObject
        val over = json.parseToJsonElement(overrideJson) as kotlinx.serialization.json.JsonObject
        val merged = kotlinx.serialization.json.JsonObject(base + over.filterKeys { it != "modelId" })
        return sane(json.decodeFromJsonElement(WhisperConfig.serializer(), merged), default)
    }

    private val FILE_NAME = Regex("[A-Za-z0-9._-]{1,128}")
    private val LANGUAGE = Regex("[a-z]{2,3}")
    private const val MAX_OVERRIDE_BYTES = 64 * 1024L
    private const val MAX_NAME = 200

    /** True for a plain file name inside the model directory: no separator, no `..`, not `.`. */
    fun isSafeFileName(name: String): Boolean = FILE_NAME.matches(name) && ".." !in name && name != "."

    /** The file [name] in [dir], refusing anything that is not a plain name there. */
    fun fileIn(dir: File, name: String): File {
        require(isSafeFileName(name)) { "unsafe model file name" }
        return File(dir, name)
    }

    /**
     * Throws for a file name that could leave the model directory or a name that is absurdly long; clamps the numbers: 80 mel bins (all
     * this code computes), 1 to 32 layers, 1 to 64 heads, a head size of 1 to 256, 1 to [WhisperDecoder.MAX_TEXT_TOKENS] tokens, a RAM
     * floor never below the built-in one, at most 10 two- or three-letter languages (English and Hindi when none is left).
     */
    fun sane(c: WhisperConfig, default: WhisperConfig): WhisperConfig {
        for (n in c.files) require(isSafeFileName(n)) { "unsafe model file name" }
        for (n in listOfNotNull(c.encoderInput, c.encoderOutput, c.decoderInputIds, c.decoderEncoderStates, c.useCacheBranch, c.pastPattern, c.presentPattern, c.logits)) {
            require(n.length in 1..MAX_NAME) { "bad tensor name" }
        }
        require(c.nMels == LogMel.N_MELS) { "only ${LogMel.N_MELS} mel bins are supported" }
        val langs = c.languages.filter { LANGUAGE.matches(it) }.distinct().take(10)
        return c.copy(
            layers = c.layers.coerceIn(1, 32),
            heads = c.heads.coerceIn(1, 64),
            headDim = c.headDim.coerceIn(1, 256),
            maxTokens = c.maxTokens.coerceIn(1, WhisperDecoder.MAX_TEXT_TOKENS),
            minRamMb = c.minRamMb.coerceIn(default.minRamMb, 65_536),
            languages = langs.ifEmpty { listOf("en", "hi") },
        )
    }
}
