package io.github.namanwtf.engram

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.models.ActivateResult
import io.github.namanwtf.engram.core.models.StageResult
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrEngine
import io.github.namanwtf.engram.ocr.PictureSource
import io.github.namanwtf.engram.vault.Vault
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
 * with the tests), so ONNX Runtime itself is only loaded, not run on a model.
 */
@RunWith(AndroidJUnit4::class)
class ModelsInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val packs = ModelPacks(ctx)

    @Before fun setUp() { ModelPacks.deleteAll(ctx) }
    @After fun tearDown() { ModelPacks.deleteAll(ctx); Vault(ctx).destroy() }

    @Test fun anImportedFileLivesOutsideBackupsAndGoesWithTheVault() {
        val bytes = ByteArray(4096) { if (it == 0) 0x08 else it.toByte() }
        val staged = (packs.inventory.stage(ModelPacks.OCR_DETECTOR, bytes.inputStream()) as StageResult.Ready).staged
        assertFalse(staged.pinned) // nothing is pinned yet (docs/models.md)
        assertTrue(packs.inventory.activate(staged, staged.prefix) is ActivateResult.Installed)
        val f = checkNotNull(packs.fileFor(ModelPacks.OCR_DETECTOR)) { "the confirmed file is switched on" }
        assertTrue(f.canonicalPath.startsWith(ctx.noBackupFilesDir.canonicalPath))
        Vault(ctx).destroy()
        assertFalse(f.exists())
        assertNull(ModelPacks(ctx).fileFor(ModelPacks.OCR_DETECTOR))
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
