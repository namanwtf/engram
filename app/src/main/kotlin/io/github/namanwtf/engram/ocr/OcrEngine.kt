package io.github.namanwtf.engram.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import io.github.namanwtf.engram.core.ocr.Chw
import io.github.namanwtf.engram.core.ocr.CtcDictionary
import io.github.namanwtf.engram.core.ocr.DetectionModel
import io.github.namanwtf.engram.core.ocr.ModelProbe
import io.github.namanwtf.engram.core.ocr.ModelRunFailure
import io.github.namanwtf.engram.core.ocr.OcrItem
import io.github.namanwtf.engram.core.ocr.OcrPipeline
import io.github.namanwtf.engram.core.ocr.OcrResult
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.ocr.RecOutput
import io.github.namanwtf.engram.core.ocr.RecognitionModel
import io.github.namanwtf.engram.models.ModelPacks
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * PP-OCR on ONNX Runtime: the detection session, one recognition session per script, and the plain-Kotlin pipeline of `:core` around
 * them. Only files that [ModelPacks] checked are opened, and only ONNX Runtime parses them. Runs on the CPU with two threads (no NNAPI:
 * its behaviour differs between phones and it cannot be tested here). Not thread-safe: [OcrRunner] uses one engine at a time.
 *
 * Inputs go through one direct buffer that is kept and reused, so a tensor is not copied a second time on its way into the runtime.
 */
class OcrEngine private constructor(
    private val sessions: List<OrtSession>,
    private val pipeline: OcrPipeline,
    private val buffer: InputBuffer,
    /** Stored with the text so a later reader can tell which models read it. */
    val modelId: String,
    /** The stored file name of each script's recogniser, to record a mismatch or failure found at a run. */
    val recognizerFiles: Map<OcrScript, String>,
    /** The stored file name of the detector. */
    val detectorFile: String,
) : Closeable {

    /** Reads a picture given as encoded bytes (PNG, JPEG, WebP, HEIF). Null when Android cannot decode it. */
    fun read(encoded: ByteArray, shouldStop: () -> Boolean): OcrResult? {
        val src = PictureSource.open(encoded) ?: return null
        return try { pipeline.read(src, shouldStop) } finally { src.close() }
    }

    override fun close() { sessions.forEach { runCatching { it.close() } }; buffer.release() }

    sealed interface Load {
        data class Ok(val engine: OcrEngine) : Load
        /** No usable recogniser: the files are missing, or a recogniser has no character list (neither imported nor inside the model). */
        data class Missing(val ids: List<String>) : Load
        /** Every recogniser states a class count that does not fit its dictionary. */
        data class Mismatch(val scripts: List<OcrScript>) : Load
        /** ONNX Runtime refused a file, or there was not enough memory to open the models. */
        data class Failed(val why: String, val outOfMemory: Boolean) : Load
    }

    /** One direct float buffer, grown when a larger input comes and reused after; the tensor made from it is closed before the next. */
    class InputBuffer {
        private var buf: FloatBuffer? = null

        fun tensor(env: OrtEnvironment, input: Chw): OnnxTensor {
            val n = input.data.size
            val b = buf?.takeIf { it.capacity() >= n }
                ?: ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { buf = it }
            b.clear(); b.put(input.data, 0, n); b.flip()
            return OnnxTensor.createTensor(env, b, input.shape)
        }

        /** Clears the buffer (it held picture data) and lets it go. */
        fun release() {
            buf?.let { b -> b.clear(); val zeros = FloatArray(4096); while (b.hasRemaining()) b.put(zeros, 0, minOf(zeros.size, b.remaining())) }
            buf = null
        }
    }

    private class OnnxDetector(private val env: OrtEnvironment, private val s: OrtSession, private val buffer: InputBuffer) : DetectionModel {
        private val name = s.inputNames.first()
        override fun probabilityMap(input: Chw): FloatArray = failing(null) {
            buffer.tensor(env, input).use { t ->
                s.run(mapOf(name to t)).use { res -> floats(res.get(0) as? OnnxTensor ?: throw ModelRunFailure(null, "detector output is not a tensor")) } // [1, 1, H, W]
            }
        }
    }

    private class OnnxRecognizer(
        private val env: OrtEnvironment, private val s: OrtSession, private val buffer: InputBuffer,
        override val script: OcrScript, override val dictionary: CtcDictionary,
    ) : RecognitionModel {
        private val name = s.inputNames.first()
        override fun run(input: Chw): RecOutput = failing(script) {
            buffer.tensor(env, input).use { t ->
                s.run(mapOf(name to t)).use { res ->
                    val out = res.get(0) as? OnnxTensor ?: throw ModelRunFailure(script, "recognition output is not a tensor")
                    val shape = out.info.shape // [1, steps, classes]
                    if (shape.size != 3) throw ModelRunFailure(script, "unexpected recognition output ${shape.toList()}")
                    RecOutput(floats(out), shape[1].toInt(), shape[2].toInt())
                }
            }
        }
    }

    companion object {
        /**
         * Opens the models for [scripts] that are installed and usable (see [ModelPacks.ocr]). Records what it finds in [ModelPacks.probes].
         * The caller holds the shared model lock ([ModelPacks.work]).
         */
        fun load(packs: ModelPacks, scripts: List<OcrScript>): Load {
            // each file's hash is computed again before the runtime parses it (once per process, D82); a changed file is not opened
            val detFile = packs.verifiedFile(ModelPacks.OCR_DETECTOR) ?: return Load.Missing(listOf(ModelPacks.OCR_DETECTOR))
            val env = OrtEnvironment.getEnvironment()
            val opened = ArrayList<OrtSession>()
            var current: File = detFile
            try {
                options().use { opts ->
                    val det = env.createSession(detFile.absolutePath, opts).also { opened += it }
                    packs.probes.put(detFile.name, ModelProbe(opened = true))
                    val buffer = InputBuffer()
                    val recs = ArrayList<RecognitionModel>()
                    val missing = ArrayList<String>()
                    val mismatched = ArrayList<OcrScript>()
                    val used = ArrayList<String>()
                    val files = HashMap<OcrScript, String>()
                    for (script in scripts) {
                        val recFile = packs.verifiedFile(ModelPacks.recognizerId(script)) ?: continue
                        current = recFile
                        val session = env.createSession(recFile.absolutePath, opts)
                        val probe = probeOf(session)
                        packs.probes.put(recFile.name, probe)
                        val dict = packs.dictionary(script) ?: probe.embeddedTokens?.let { embedded(session) }
                        val stated = probe.classes
                        when {
                            dict == null -> { missing += ModelPacks.dictionaryId(script); session.close() }
                            stated != null && !dict.matches(stated) -> { mismatched += script; session.close() }
                            else -> {
                                opened += session
                                recs += OnnxRecognizer(env, session, buffer, script, dict)
                                used += script.wire
                                files[script] = recFile.name
                            }
                        }
                    }
                    if (recs.isEmpty()) {
                        opened.forEach { runCatching { it.close() } }
                        return if (mismatched.isNotEmpty()) Load.Mismatch(mismatched)
                        else Load.Missing(missing.ifEmpty { scripts.map { ModelPacks.recognizerId(it) } })
                    }
                    val id = "ppocr-onnx:" + used.joinToString("+")
                    return Load.Ok(OcrEngine(opened, OcrPipeline(OnnxDetector(env, det, buffer), recs), buffer, id, files, detFile.name))
                }
            } catch (e: OutOfMemoryError) {
                opened.forEach { runCatching { it.close() } }
                return Load.Failed("OutOfMemoryError", outOfMemory = true)
            } catch (e: Exception) {
                opened.forEach { runCatching { it.close() } }
                val memory = OcrItem.outOfMemory(e)
                // the runtime refused this file (not for want of memory): it is marked so OCR is not offered with it until it is imported again
                if (e is OrtException && !memory) packs.probes.put(current.name, ModelProbe(opened = false))
                return Load.Failed(e.javaClass.simpleName, outOfMemory = memory)
            }
        }

        /**
         * Opens [file] once to learn what the screens need before OCR is offered: whether it opens at all, the character list inside it,
         * and the recogniser's class count when the model states it. Null when there was not enough memory to tell.
         */
        fun probe(file: File): ModelProbe? = try {
            options().use { opts -> OrtEnvironment.getEnvironment().createSession(file.absolutePath, opts).use { probeOf(it) } }
        } catch (_: OutOfMemoryError) { null } catch (e: OrtException) { if (OcrItem.outOfMemory(e)) null else ModelProbe(opened = false) } catch (_: Exception) { null }

        private fun options() = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        private fun probeOf(s: OrtSession): ModelProbe {
            val tokens = embedded(s)?.let { it.size - 2 }
            val shape = runCatching { (s.outputInfo.values.first().info as? TensorInfo)?.shape }.getOrNull()
            // a recogniser's output is [batch, steps, classes]; a detector's is [batch, 1, H, W] and states no class count
            val classes = shape?.takeIf { it.size == 3 }?.get(2)?.takeIf { it > 0 }?.toInt()
            return ModelProbe(opened = true, embeddedTokens = tokens, classes = classes)
        }

        /** The character list some converted models carry in their metadata ("character"). */
        private fun embedded(s: OrtSession): CtcDictionary? {
            val meta = runCatching { s.metadata.customMetadata["character"] }.getOrNull() ?: return null
            return runCatching { CtcDictionary.parse(meta) }.getOrNull()
        }

        /** Runs [block], turning a runtime error into a [ModelRunFailure] of this network (a problem of the model, not of the picture). */
        private inline fun <T> failing(script: OcrScript?, block: () -> T): T = try {
            block()
        } catch (e: OrtException) {
            throw ModelRunFailure(script, e.message.orEmpty().take(200), e)
        }

        /** The output as a float array, without a second copy when the runtime already gave one backed by an array. */
        private fun floats(t: OnnxTensor): FloatArray {
            val fb = t.floatBuffer
            if (fb.hasArray() && fb.arrayOffset() == 0 && fb.position() == 0 && fb.array().size == fb.remaining()) return fb.array()
            return FloatArray(fb.remaining()).also { fb.get(it) }
        }
    }
}
