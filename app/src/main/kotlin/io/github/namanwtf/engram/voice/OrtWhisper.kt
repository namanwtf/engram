package io.github.namanwtf.engram.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.namanwtf.engram.core.voice.DecoderRun
import io.github.namanwtf.engram.core.voice.EncodedAudio
import ai.onnxruntime.TensorInfo
import io.github.namanwtf.engram.core.voice.LogMel
import io.github.namanwtf.engram.core.voice.SpeechFiles
import io.github.namanwtf.engram.core.voice.WhisperConfig
import io.github.namanwtf.engram.core.voice.WhisperModel
import io.github.namanwtf.engram.core.voice.WhisperShapes
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * A Whisper ONNX export (encoder + decoder with key/value cache) on ONNX Runtime, CPU only, in this process. Each [decoder] run starts
 * with the uncached branch on the whole prompt and then feeds one token per step on the cached branch, the shapes every export traces. The input and output names
 * come from [WhisperConfig] (Hugging Face Optimum exports). Only the inputs a session really declares are fed, so a merged decoder
 * (`use_cache_branch`) and a split pair (`decoder_model` + `decoder_with_past`) both work. The files are the import's checked,
 * content-addressed files ([SpeechFiles]); nothing here builds a path from a name.
 *
 * Not verified in this repository: no model file can be downloaded where it is built, so this class is compiled but has not run against
 * a real export. The decoding logic around it is unit-tested with a scripted model.
 */
class OrtWhisper(private val cfg: WhisperConfig, files: SpeechFiles, threads: Int = defaultThreads()) : WhisperModel {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val encoder: OrtSession
    private val decoder: OrtSession
    private val decoderWithPast: OrtSession?

    init {
        val opened = ArrayList<OrtSession>()
        try {
            encoder = env.createSession(files.encoder.path, opts).also { opened += it }
            decoder = env.createSession(files.decoder.path, opts).also { opened += it }
            decoderWithPast = files.decoderWithPast?.let { env.createSession(it.path, opts).also { s -> opened += s } }
        } catch (e: Throwable) {
            opened.forEach { runCatching { it.close() } }
            opts.close()
            throw e
        }
    }

    /** What the sessions declare, for [io.github.namanwtf.engram.core.voice.SpeechFit.check] (metadata only, nothing is run). */
    fun shapes(): WhisperShapes {
        fun of(m: Map<String, ai.onnxruntime.NodeInfo>) = m.mapValues { (_, n) -> (n.info as? TensorInfo)?.shape ?: LongArray(0) }
        val cached = decoderWithPast ?: decoder
        return WhisperShapes(of(encoder.inputInfo), of(encoder.outputInfo), of(cached.inputInfo), of(cached.outputInfo))
    }

    private class Encoded(val result: OrtSession.Result, val hidden: OnnxTensor) : EncodedAudio {
        override fun close() = result.close()
    }

    override fun encode(mel: FloatArray): EncodedAudio {
        require(mel.size == cfg.nMels * LogMel.N_FRAMES) { "mel has ${mel.size} values" }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1, cfg.nMels.toLong(), LogMel.N_FRAMES.toLong())).use { input ->
            val res = encoder.run(mapOf(cfg.encoderInput to input))
            val hidden = res.get(cfg.encoderOutput).orElse(null) as? OnnxTensor
            if (hidden == null) { res.close(); error("the encoder has no output ${cfg.encoderOutput}") }
            return Encoded(res, hidden)
        }
    }

    override fun decoder(audio: EncodedAudio): DecoderRun = Run(audio as Encoded)

    private inner class Run(private val audio: Encoded) : DecoderRun {
        private val past = HashMap<String, OnnxTensor>()
        /** The first result holds the encoder half of the cache for the whole window; the latest holds the decoder half. */
        private var firstResult: OrtSession.Result? = null
        private var lastResult: OrtSession.Result? = null

        override fun step(tokens: IntArray): FloatArray {
            val first = firstResult == null
            val session = if (!first && decoderWithPast != null) decoderWithPast else decoder
            val names = session.inputNames
            val owned = ArrayList<OnnxTensor>()
            try {
                val inputs = HashMap<String, OnnxTensor>()
                val ids = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(tokens.size) { tokens[it].toLong() }), longArrayOf(1, tokens.size.toLong())).also { owned += it }
                inputs[cfg.decoderInputIds] = ids
                if (cfg.decoderEncoderStates in names) inputs[cfg.decoderEncoderStates] = audio.hidden
                cfg.useCacheBranch?.takeIf { it in names }?.let { inputs[it] = OnnxTensor.createTensor(env, booleanArrayOf(!first)).also { t -> owned += t } }
                for (layer in 0 until cfg.layers) for (kind in KINDS) for (kv in KV) {
                    val name = cfg.past(layer, kind, kv)
                    if (name !in names) continue
                    inputs[name] = past[name] ?: emptyCache().also { owned += it }
                }
                val res = session.run(inputs)
                val logits = try {
                    lastLogits(res)
                } catch (t: Throwable) {
                    res.close() // nothing of this result is kept: the cache still points at the previous one
                    throw t
                }
                for (layer in 0 until cfg.layers) for (kind in KINDS) for (kv in KV) {
                    // the encoder half is computed once, at the first step; later steps may echo it or leave it out
                    if (kind == "encoder" && !first) continue
                    val t = res.get(cfg.present(layer, kind, kv)).orElse(null) as? OnnxTensor ?: continue
                    past[cfg.past(layer, kind, kv)] = t
                }
                val previous = lastResult
                lastResult = res
                if (first) firstResult = res else if (previous !== firstResult) previous?.close()
                return logits
            } finally {
                owned.forEach { runCatching { it.close() } }
            }
        }

        private fun lastLogits(res: OrtSession.Result): FloatArray {
            val t = res.get(cfg.logits).orElse(null) as? OnnxTensor ?: error("the decoder has no output ${cfg.logits}")
            val shape = t.info.shape // [1, seq, vocab]
            val seq = shape[shape.size - 2].toInt(); val vocab = shape[shape.size - 1].toInt()
            val out = FloatArray(vocab)
            val fb = t.floatBuffer
            fb.position((seq - 1) * vocab)
            fb.get(out)
            return out
        }

        /** A cache with no positions yet: [1, heads, 0, headDim]. */
        private fun emptyCache(): OnnxTensor =
            OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, cfg.heads.toLong(), 0, cfg.headDim.toLong()))

        override fun close() {
            past.clear()
            lastResult?.let { if (it !== firstResult) it.close() }
            firstResult?.close()
            lastResult = null; firstResult = null
        }
    }

    override fun close() {
        runCatching { encoder.close() }
        runCatching { decoder.close() }
        runCatching { decoderWithPast?.close() }
        runCatching { opts.close() }
    }

    private companion object {
        val KINDS = listOf("decoder", "encoder")
        val KV = listOf("key", "value")
        fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
