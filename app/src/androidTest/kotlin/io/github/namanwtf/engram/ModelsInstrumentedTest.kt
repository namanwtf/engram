package io.github.namanwtf.engram

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.models.ActivateResult
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.StageResult
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrEngine
import io.github.namanwtf.engram.ocr.PictureSource
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.voice.Speech
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.voice.VoiceTranscription
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * The Android side of model packs that a JVM test cannot reach: the files live in noBackupFilesDir, "delete the vault" removes them,
 * the RAM check reads the real phone, and pictures decode into the pipeline's image type. No real model is used (none can be shipped
 * with the tests), so ONNX Runtime itself is only loaded, not run on a model; OcrInstrumentedTest and VoiceInstrumentedTest run the real
 * files, from the Models workflow only. The made-up bytes here are imported against the table without its pins (a real pin refuses
 * them, which ModelInventoryTest shows for every entry), so these tests keep testing storage once the files are pinned (D385).
 */
@RunWith(AndroidJUnit4::class)
class ModelsInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val packs = ModelPacks(ctx, ModelCatalog.builtIn().let { c -> ModelCatalog(c.models.map { it.copy(sha256 = null, sizeBytes = null) }) })

    @Before fun setUp() { ModelPacks.deleteAll(ctx) }
    @After fun tearDown() { ModelPacks.deleteAll(ctx); Vault(ctx).destroy() }

    @Test fun anImportedFileLivesOutsideBackupsAndGoesWithTheVault() {
        val bytes = ByteArray(4096) { if (it == 0) 0x08 else it.toByte() }
        val staged = (packs.inventory.stage(ModelPacks.OCR_DETECTOR, bytes.inputStream()) as StageResult.Ready).staged
        assertFalse(staged.pinned) // the pins are taken out of this table: made-up bytes
        assertTrue(packs.inventory.activate(staged, staged.prefix) is ActivateResult.Installed)
        val f = checkNotNull(packs.fileFor(ModelPacks.OCR_DETECTOR)) { "the confirmed file is switched on" }
        assertTrue(f.canonicalPath.startsWith(ctx.noBackupFilesDir.canonicalPath))
        Vault(ctx).destroy()
        assertFalse(f.exists())
        assertNull(ModelPacks(ctx).fileFor(ModelPacks.OCR_DETECTOR))
    }

    private fun install(id: String, bytes: ByteArray) {
        val staged = (packs.inventory.stage(id, bytes.inputStream()) as StageResult.Ready).staged
        assertTrue(id, packs.inventory.activate(staged, staged.prefix) is ActivateResult.Installed)
    }

    private val onnx = ByteArray(4096) { if (it == 0) 0x08 else (it * 3).toByte() }
    private fun tiny(role: String) = SpeechModels.fileId(SpeechModels.TINY, role)

    @Test fun anImportedSpeechModelGoesWithTheVaultAndLeavesOcrAlone() {
        install(ModelPacks.OCR_DETECTOR, onnx)
        install(tiny("encoder"), onnx); install(tiny("decoder"), onnx + 1); install(tiny("tokenizer"), "{}".toByteArray())
        val st = packs.speechState(SpeechModels.tiny) as SpeechModelState.Ready
        // the speech code opens the import's own files: in noBackupFilesDir/models, content-addressed, no folder per model
        for (f in listOf(st.files.encoder, st.files.decoder, st.files.tokenizer)) {
            assertEquals(ModelPacks.dir(ctx).canonicalPath, f.parentFile!!.canonicalPath)
            assertTrue(f.name, f.name.startsWith(SpeechModels.TINY + "-"))
        }
        // removing a speech file leaves the OCR file alone, and the reverse
        val det = checkNotNull(packs.fileFor(ModelPacks.OCR_DETECTOR))
        assertTrue(packs.inventory.remove(tiny("decoder")))
        assertTrue(det.isFile)
        assertTrue(packs.speechState(SpeechModels.tiny) is SpeechModelState.Partial)
        install(tiny("decoder"), onnx + 1)
        assertTrue(packs.inventory.remove(ModelPacks.OCR_DETECTOR))
        assertTrue(packs.speechState(SpeechModels.tiny) is SpeechModelState.Ready)

        val files = ModelPacks.dir(ctx).listFiles()!!.filter { it.isFile }
        assertTrue(files.size >= 3)
        Vault(ctx).destroy()
        files.forEach { assertFalse(it.name, it.exists()) }
        val fresh = ModelPacks(ctx)
        assertEquals(SpeechModelState.NotInstalled, fresh.speechState(SpeechModels.tiny))
        assertEquals(SpeechModelState.NotInstalled, fresh.speechState(SpeechModels.base))
        assertFalse(Speech.status(ctx.applicationContext as EngramApp) is SpeechStatus.Ready)
    }

    @Test fun speechFilesThatCannotBeOpenedAreShownDamagedAndNotOffered() {
        val app = ctx.applicationContext as EngramApp
        if (app.models.spec(tiny("encoder"))!!.pinned) {
            // once tiny is pinned, bytes that are not the model never get in, so nothing can be installed only to fail at opening
            assertTrue(app.models.inventory.stage(tiny("encoder"), onnx.inputStream()) is StageResult.Rejected)
            assertNull(app.models.fileFor(tiny("encoder")))
            return
        }
        install(tiny("encoder"), onnx); install(tiny("decoder"), onnx + 2); install(tiny("tokenizer"), """{"model":{"vocab":{}}}""".toByteArray())
        VoiceTranscription.probeNew(app, onDemand = true) // opens them once, under the model lock: the tokenizer is not one
        val st = packs.speechState(SpeechModels.tiny)
        assertTrue("$st", st is SpeechModelState.Damaged && st.unopenable)
        assertFalse(Speech.status(app) is SpeechStatus.Ready)
        assertEquals(null, app.models.work.holder) // the lock was let go
    }

    @Test fun theRamCheckReadsThePhone() {
        val d = packs.device()
        assertTrue(d.totalRamMb > 256)
        assertEquals(android.os.Build.VERSION.SDK_INT, d.sdk)
        // with nothing imported OCR asks for the models (or says the phone is too small), never "ready"
        assertFalse(packs.ocr(listOf(OcrScript.LATIN)) is ModelPacks.OcrAvailability.Ready)
    }

    @Test fun picturesDecodeWithTransparencyOnWhite() {
        val bmp = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        bmp.setPixel(3, 4, Color.BLACK)
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val src = checkNotNull(PictureSource.open(png)) { "a PNG decodes" }
        val img = src.rows(0, src.height)
        assertEquals(40, img.width); assertEquals(20, img.height)
        assertEquals(0xFFFFFFFF.toInt(), img.pixel(0, 0))
        assertEquals(0xFF000000.toInt(), img.pixel(3, 4))
        src.close()
        assertNull(PictureSource.open(byteArrayOf(1, 2, 3)))
    }

    @Test fun aTallScreenshotIsDecodedOneBandAtATime() {
        val bmp = Bitmap.createBitmap(300, 3000, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        for (x in 10 until 50) bmp.setPixel(x, 2500, Color.BLACK)
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val src = checkNotNull(PictureSource.open(png))
        assertEquals(300, src.width); assertEquals(3000, src.height)
        val band = src.rows(2400, 2700)
        assertEquals(300, band.width); assertEquals(300, band.height)
        assertEquals(0xFF000000.toInt(), band.pixel(20, 100))
        src.close()
    }

    @Test fun aLargePictureIsDecodedAtMostAtTheDetectorsSize() {
        // The pixels are read into one 12 MB array on the Java heap; log the limit this process really runs with (D250).
        Log.i("ModelsTest", "app heap limit ${Runtime.getRuntime().maxMemory() / 1_048_576} MB")
        val bmp = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val jpeg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        bmp.recycle()
        val src = checkNotNull(PictureSource.open(jpeg))
        assertTrue("${src.width}x${src.height}", maxOf(src.width, src.height) <= PictureSource.MAX_SIDE)
        assertTrue(src.width > src.height)
        src.close()
    }

    @Test fun withoutModelsTheEngineSaysWhatIsMissing() {
        val r = OcrEngine.load(packs, listOf(OcrScript.LATIN))
        assertTrue(r is OcrEngine.Load.Missing)
    }
}
