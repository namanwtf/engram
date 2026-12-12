package io.github.namanwtf.engram.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.namanwtf.engram.core.ocr.Chw
import io.github.namanwtf.engram.core.ocr.CtcDictionary
import io.github.namanwtf.engram.core.ocr.DetectionModel
import io.github.namanwtf.engram.core.ocr.OcrPipeline
import io.github.namanwtf.engram.core.ocr.OcrResult
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.ocr.RecOutput
import io.github.namanwtf.engram.core.ocr.RecognitionModel
import io.github.namanwtf.engram.core.ocr.RgbImage
import io.github.namanwtf.engram.models.ModelPacks
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

/**
 * PP-OCR on ONNX Runtime: the detection session, one recognition session per script, and the plain-Kotlin pipeline of `:core` around
 * them. Only files that [ModelPacks] checked are opened, and only ONNX Runtime parses them. Runs on the CPU with two threads (no NNAPI:
 * its behaviour differs between phones and it cannot be tested here). Not thread-safe: [OcrRunner] uses one engine at a time.
 */
class OcrEngine private constructor(
    private val env: OrtEnvironment,
    private val sessions: List<OrtSession>,
    private val pipeline: OcrPipeline,
    /** Stored with the text so a later reader can tell which models read it. */
    val modelId: String,
) : Closeable {

    /** Reads a picture given as encoded bytes (PNG, JPEG, WebP). Null when Android cannot decode it. */
    fun read(encoded: ByteArray, shouldStop: () -> Boolean): OcrResult? {
        val img = decode(encoded) ?: return null
        return pipeline.read(img, shouldStop)
    }

    override fun close() { sessions.forEach { runCatching { it.close() } } }

    sealed interface Load {
        data class Ok(val engine: OcrEngine) : Load
        /** No usable recogniser: the files are missing, or a recogniser has no character list (neither imported nor inside the model). */
        data class Missing(val ids: List<String>) : Load
        data class Failed(val why: String) : Load
    }

    private class OnnxDetector(private val env: OrtEnvironment, private val s: OrtSession) : DetectionModel {
        private val input = s.inputNames.first()
        override fun probabilityMap(input: Chw): FloatArray = run(env, s, this.input, input)
    }

    private class OnnxRecognizer(
        private val env: OrtEnvironment, private val s: OrtSession, override val script: OcrScript, override val dictionary: CtcDictionary,
    ) : RecognitionModel {
        private val input = s.inputNames.first()
        override fun run(input: Chw): RecOutput {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input.data), input.shape).use { t ->
                s.run(mapOf(this.input to t)).use { res ->
                    val out = res.get(0) as OnnxTensor
                    val shape = out.info.shape // [1, steps, classes]
                    require(shape.size == 3) { "unexpected recognition output ${shape.toList()}" }
                    val fb = out.floatBuffer
                    val data = FloatArray(fb.remaining()).also { fb.get(it) }
                    return RecOutput(data, shape[1].toInt(), shape[2].toInt())
                }
            }
        }
    }

    companion object {
        /** Opens the models for [scripts] that are installed. */
        fun load(packs: ModelPacks, scripts: List<OcrScript>): Load {
            val detFile = packs.fileFor(ModelPacks.OCR_DETECTOR) ?: return Load.Missing(listOf(ModelPacks.OCR_DETECTOR))
            val env = OrtEnvironment.getEnvironment()
            val opened = ArrayList<OrtSession>()
            try {
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                val det = env.createSession(detFile.absolutePath, opts).also { opened += it }
                val recs = ArrayList<RecognitionModel>()
                val missing = ArrayList<String>()
                val used = ArrayList<String>()
                for (script in scripts) {
                    val recId = ModelPacks.recognizerId(script)
                    val recFile = packs.fileFor(recId) ?: continue
                    val session = env.createSession(recFile.absolutePath, opts).also { opened += it }
                    val dict = dictionary(packs, script, session)
                    if (dict == null) { missing += ModelPacks.dictionaryId(script); opened.remove(session); session.close(); continue }
                    recs += OnnxRecognizer(env, session, script, dict)
                    used += script.wire
                }
                if (recs.isEmpty()) {
                    opened.forEach { runCatching { it.close() } }
                    return Load.Missing(missing.ifEmpty { scripts.map { ModelPacks.recognizerId(it) } })
                }
                val id = "ppocr-onnx:" + used.joinToString("+")
                return Load.Ok(OcrEngine(env, opened, OcrPipeline(OnnxDetector(env, det), recs), id))
            } catch (e: Exception) {
                opened.forEach { runCatching { it.close() } }
                return Load.Failed(e.javaClass.simpleName)
            } catch (e: OutOfMemoryError) {
                opened.forEach { runCatching { it.close() } }
                return Load.Failed("OutOfMemoryError")
            }
        }

        /** The imported dictionary file of the script, else the list some converted models carry in their metadata ("character"). */
        private fun dictionary(packs: ModelPacks, script: OcrScript, s: OrtSession): CtcDictionary? {
            packs.fileFor(ModelPacks.dictionaryId(script))?.let { f -> return runCatching { CtcDictionary.parse(readText(f)) }.getOrNull() }
            val meta = runCatching { s.metadata.customMetadata["character"] }.getOrNull() ?: return null
            return runCatching { CtcDictionary.parse(meta) }.getOrNull()
        }

        private fun readText(f: File): String = f.readBytes().toString(Charsets.UTF_8)

        private fun run(env: OrtEnvironment, s: OrtSession, name: String, input: Chw): FloatArray {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input.data), input.shape).use { t ->
                s.run(mapOf(name to t)).use { res ->
                    val out = res.get(0) as OnnxTensor
                    val fb = out.floatBuffer // [1, 1, H, W]
                    return FloatArray(fb.remaining()).also { fb.get(it) }
                }
            }
        }

        /** Largest side and pixel count a picture is decoded at (bounded memory: about 48 MB for the pixels at most). */
        private const val MAX_SIDE = 4096
        private const val MAX_PIXELS = 12_000_000

        /** Decodes, down-sampling big pictures, and puts transparent pixels on white (a transparent PNG would otherwise read as black). */
        fun decode(encoded: ByteArray): RgbImage? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > MAX_SIDE || bounds.outHeight / sample > MAX_SIDE ||
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > MAX_PIXELS) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val bmp = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, opts) ?: return null
            try {
                val w = bmp.width; val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                for (i in px.indices) {
                    val p = px[i]
                    val a = p ushr 24
                    if (a == 255) continue
                    fun on(c: Int) = (c * a + 255 * (255 - a)) / 255
                    px[i] = (0xff shl 24) or (on((p shr 16) and 0xff) shl 16) or (on((p shr 8) and 0xff) shl 8) or on(p and 0xff)
                }
                return RgbImage(w, h, px)
            } finally { bmp.recycle() }
        }
    }
}
