package io.github.namanwtf.engram.core.voice

import io.github.namanwtf.engram.core.models.ModelStatus
import java.io.File

/**
 * The installed, checked files of the pin table (`models.json`), by entry id. On the phone this is the model import's inventory: each
 * file is its content-addressed copy in `noBackupFilesDir/models`, switched on only after its SHA-256 was checked (decisions D79).
 */
fun interface ModelFiles {
    fun file(id: String): File?
}

/** The files of one Whisper model, each one checked file of the import. */
data class SpeechFiles(
    val encoder: File,
    /** A merged decoder (first step and cached steps in one file) or, with [decoderWithPast], the first-step decoder. */
    val decoder: File,
    val tokenizer: File,
    /** Whisper's `generation_config.json` (its suppression lists), when imported; without it the list is built from the vocabulary. */
    val generationConfig: File? = null,
    /** For an export with separate `decoder_model` and `decoder_with_past_model` files (no such entry is in the pin table yet). */
    val decoderWithPast: File? = null,
) {
    /** Every file of the set, for a record of what was opened together. */
    val all: List<File> get() = listOfNotNull(encoder, decoder, decoderWithPast, tokenizer)
}

/**
 * How to run one Whisper export. The defaults are the input and output names of the ONNX exports made by Hugging Face Optimum
 * (as published by onnx-community: `encoder_model*.onnx`, `decoder_model_merged*.onnx` with a `use_cache_branch` input).
 *
 * There is no `whisper.json` override any more (D80): every file Engram opens is a file of the pin table, and another export needs its
 * own entries there, so a new build anyway.
 */
data class WhisperConfig(
    val modelId: String,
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
    /** The encoder's width (d_model): 384 for tiny, 512 for base. */
    val width: Int get() = heads * headDim
}

/** What one speech model's files add up to, for the Models screen, the voice notes and the charging job. */
sealed interface SpeechModelState {
    /** None of its required files is imported. */
    data object NotInstalled : SpeechModelState
    /** Some required files are imported, these are not (pin-table ids). */
    data class Partial(val missing: List<String>) : SpeechModelState
    /** Every required file is installed and checked; transcription can run if the phone has the memory. */
    data class Ready(val files: SpeechFiles) : SpeechModelState
    /** A file is gone, has changed on disk, or ONNX Runtime could not open it ([unopenable]): import those files again. */
    data class Damaged(val ids: List<String>, val unopenable: Boolean = false) : SpeechModelState
    /**
     * The files do not belong together or are not what this version expects: [pinChanged] lists files whose hash differs from the pin of
     * this build; otherwise [why] says how the opened models disagree (another model's encoder, an English-only tokenizer...).
     */
    data class Mismatch(val pinChanged: List<String>, val why: String? = null) : SpeechModelState
}

/** The speech models Engram knows. Their files are entries of `models.json` with the ids `<model id>-<role>` (docs/models.md). */
object SpeechModels {
    const val BASE = "speech-whisper-base"
    const val TINY = "speech-whisper-tiny"

    const val ROLE_ENCODER = "encoder"
    const val ROLE_DECODER = "decoder"
    const val ROLE_TOKENIZER = "tokenizer"
    const val ROLE_GENERATION_CONFIG = "generation-config"
    const val ROLE_DECODER_WITH_PAST = "decoder-with-past"

    /** Without these a model does not run. */
    val REQUIRED_ROLES = listOf(ROLE_ENCODER, ROLE_DECODER, ROLE_TOKENIZER)
    /** Used when imported. */
    val OPTIONAL_ROLES = listOf(ROLE_GENERATION_CONFIG, ROLE_DECODER_WITH_PAST)

    /** The whisper-tiny files bundled into the APK (D450): every required file and the generation config (no decoder-with-past). */
    val TINY_FILES = (REQUIRED_ROLES + ROLE_GENERATION_CONFIG).map { fileId(TINY, it) }

    /** whisper-base: 6 layers, 8 heads, d_model 512. About 3 GB of RAM recommended. */
    val base = WhisperConfig(modelId = BASE, layers = 6, heads = 8, minRamMb = 2_700)
    /** whisper-tiny: 4 layers, 6 heads, d_model 384. Works in about 2 GB of RAM; less accurate, especially for Hindi. */
    val tiny = WhisperConfig(modelId = TINY, layers = 4, heads = 6, minRamMb = 1_700)

    /** Best first. */
    val all = listOf(base, tiny)

    fun config(modelId: String): WhisperConfig? = all.firstOrNull { it.modelId == modelId }

    /** The pin-table id of one file of a model. */
    fun fileId(modelId: String, role: String) = "$modelId-$role"

    /** The model's files when every required one is given by [files], else null. */
    fun files(model: WhisperConfig, files: ModelFiles): SpeechFiles? {
        fun f(role: String) = files.file(fileId(model.modelId, role))
        return SpeechFiles(
            encoder = f(ROLE_ENCODER) ?: return null,
            decoder = f(ROLE_DECODER) ?: return null,
            tokenizer = f(ROLE_TOKENIZER) ?: return null,
            generationConfig = f(ROLE_GENERATION_CONFIG),
            decoderWithPast = f(ROLE_DECODER_WITH_PAST),
        )
    }

    /**
     * What a model's files add up to. [status] gives the import's status of each file id; [fit] is what opening the files together
     * showed (null until they have been opened). A problem with an optional file does not stop the model (its own row says so).
     */
    fun state(model: WhisperConfig, status: (String) -> ModelStatus, fit: SpeechFit?): SpeechModelState {
        val required = REQUIRED_ROLES.associate { fileId(model.modelId, it) to status(fileId(model.modelId, it)) }
        if (required.values.all { it == ModelStatus.NotInstalled }) return SpeechModelState.NotInstalled
        val pinChanged = required.filterValues { it is ModelStatus.PinChanged }.keys.toList()
        if (pinChanged.isNotEmpty()) return SpeechModelState.Mismatch(pinChanged)
        val damaged = required.filterValues { it is ModelStatus.Damaged }.keys.toList()
        if (damaged.isNotEmpty()) return SpeechModelState.Damaged(damaged)
        val missing = required.filterValues { it == ModelStatus.NotInstalled }.keys.toList()
        if (missing.isNotEmpty()) return SpeechModelState.Partial(missing)
        when (fit) {
            is SpeechFit.Mismatch -> return SpeechModelState.Mismatch(emptyList(), fit.why)
            is SpeechFit.Unopenable -> return SpeechModelState.Damaged(required.keys.toList(), unopenable = true)
            SpeechFit.Fits, null -> Unit
        }
        // optional files are used only when they are installed and sound
        val ready = files(model) { id -> (status(id) as? ModelStatus.Ready)?.file } ?: return SpeechModelState.Partial(missing)
        return SpeechModelState.Ready(ready)
    }

    /**
     * The model to use: the best one that is ready and fits in [totalRamMb]. Null when none is, and then voice notes are kept without
     * text, "Transcribe now" is not offered and the charging job is not armed.
     */
    fun choose(states: Map<String, SpeechModelState>, totalRamMb: Long): Pair<WhisperConfig, SpeechFiles>? {
        for (m in all) {
            if (totalRamMb < m.minRamMb) continue
            val s = states[m.modelId] as? SpeechModelState.Ready ?: continue
            return m to s.files
        }
        return null
    }
}

/** What an ONNX export declares about its tensors (from ONNX Runtime's session metadata); -1 for a dimension the export leaves open. */
data class WhisperShapes(
    val encoderInputs: Map<String, LongArray>,
    val encoderOutputs: Map<String, LongArray>,
    /** The decoder that gets the cache: the merged decoder, or the decoder-with-past of a split pair. */
    val cachedDecoderInputs: Map<String, LongArray>,
    val decoderOutputs: Map<String, LongArray>,
)

/** Whether the files of a speech model work together, as found by opening them once (decisions D83). */
sealed interface SpeechFit {
    data object Fits : SpeechFit
    /** They open, but do not belong together or are not the model this id names. */
    data class Mismatch(val why: String) : SpeechFit
    /** ONNX Runtime refused a file, or the tokenizer could not be read (not for want of memory). */
    data class Unopenable(val why: String) : SpeechFit

    companion object {
        /**
         * Compares what the opened sessions declare with [cfg] and the tokenizer: the encoder reads 80 mel bins and is as wide as this
         * model (384 for tiny, 512 for base); the decoder's cache has exactly this model's layers, heads and head size; the decoder writes
         * exactly as many tokens as the tokenizer has; neither is an English-only (`.en`) model; the tokenizer knows the languages Engram
         * detects. A dimension the export leaves open is not held against it. Metadata only: nothing is run.
         *
         * English-only Whisper models cannot be told by their language tokens: their tokenizers list all of them too, every special id
         * one lower. They are told by their vocabulary of [ENGLISH_ONLY_VOCAB] and by `<|startoftranscript|>` not being
         * [MULTILINGUAL_START]; a multilingual tokenizer under an English-only decoder is caught by the size.
         */
        fun check(cfg: WhisperConfig, shapes: WhisperShapes, tokenizer: WhisperTokenizer): SpeechFit {
            fun known(d: Long?) = d != null && d > 0
            val input = shapes.encoderInputs[cfg.encoderInput] ?: return Mismatch("the encoder has no input ${cfg.encoderInput}")
            if (input.size == 3 && known(input[1]) && input[1] != cfg.nMels.toLong()) return Mismatch("the encoder reads ${input[1]} mel bins, not ${cfg.nMels}")
            val hidden = shapes.encoderOutputs[cfg.encoderOutput] ?: return Mismatch("the encoder has no output ${cfg.encoderOutput}")
            if (known(hidden.lastOrNull()) && hidden.last() != cfg.width.toLong()) return Mismatch("the encoder is ${hidden.last()} wide, this model ${cfg.width}")
            val dec = shapes.cachedDecoderInputs
            if (cfg.decoderInputIds !in dec) return Mismatch("the decoder has no input ${cfg.decoderInputIds}")
            val states = dec[cfg.decoderEncoderStates]
            if (states != null && known(states.lastOrNull()) && states.last() != cfg.width.toLong()) return Mismatch("the decoder expects an encoder ${states.last()} wide, not ${cfg.width}")
            for (layer in 0 until cfg.layers) for (kind in listOf("decoder", "encoder")) for (kv in listOf("key", "value")) {
                val name = cfg.past(layer, kind, kv)
                val shape = dec[name] ?: return Mismatch("the decoder has no cache input $name (another model or export)")
                // [batch, heads, length, head size]
                if (shape.size == 4 && known(shape[1]) && shape[1] != cfg.heads.toLong()) return Mismatch("the decoder has ${shape[1]} heads, this model ${cfg.heads}")
                if (shape.size == 4 && known(shape[3]) && shape[3] != cfg.headDim.toLong()) return Mismatch("the decoder's head size is ${shape[3]}, not ${cfg.headDim}")
            }
            if (cfg.past(cfg.layers, "decoder", "key") in dec) return Mismatch("the decoder has more than ${cfg.layers} layers (another model)")
            val logits = shapes.decoderOutputs[cfg.logits] ?: return Mismatch("the decoder has no output ${cfg.logits}")
            val written = logits.lastOrNull()?.takeIf { it > 0 }
            if (written == ENGLISH_ONLY_VOCAB.toLong()) return Mismatch("the decoder writes $written tokens: an English-only (.en) model")
            if (tokenizer.startOfTranscript != MULTILINGUAL_START) return Mismatch("the tokenizer starts at ${tokenizer.startOfTranscript}: an English-only (.en) tokenizer")
            if (written != null && tokenizer.size.toLong() != written) return Mismatch("the tokenizer has ${tokenizer.size} tokens, the decoder writes $written")
            val noLanguage = cfg.languages.filter { tokenizer.id("<|$it|>") == null }
            if (noLanguage.isNotEmpty()) return Mismatch("the tokenizer has no " + noLanguage.joinToString { "<|$it|>" })
            return Fits
        }

        /** Tokens an English-only Whisper decoder writes (the multilingual tiny to medium write 51,865). */
        const val ENGLISH_ONLY_VOCAB = 51_864
        /** The id of `<|startoftranscript|>` in the multilingual vocabulary (50,257 in the English-only one). */
        const val MULTILINGUAL_START = 50_258
    }
}
