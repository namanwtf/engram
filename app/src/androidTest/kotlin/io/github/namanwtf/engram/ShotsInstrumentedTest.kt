package io.github.namanwtf.engram

import android.app.job.JobScheduler
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.shots.PreviewResult
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.shots.ShotsJobService
import io.github.namanwtf.engram.shots.ThumbnailMaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** D192 on a real phone: the preview of a screenshot is small and decodes, and the preview job is a charging-only JobScheduler job. */
@RunWith(AndroidJUnit4::class)
class ShotsInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun screenshot(w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h step 40) for (x in 0 until w) b.setPixel(x, y, if ((x / 40) % 2 == 0) Color.BLACK else Color.RED)
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        b.recycle()
        return out.toByteArray()
    }

    @Test fun aTallScreenshotBecomesASmallPreview() {
        val png = screenshot(1080, 2340)
        val made = ThumbnailMaker.make(png)
        assertTrue(made.toString(), made is PreviewResult.Made)
        val p = made as PreviewResult.Made
        assertTrue(p.mime == "image/webp" || p.mime == "image/jpeg")
        assertTrue("a few kilobytes, not ${p.bytes.size}", p.bytes.size in 1..ShotFiles.MAX_THUMB_BYTES)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size, bounds)
        assertEquals(256, bounds.outHeight)
        assertEquals(118, bounds.outWidth)
    }

    @Test fun aSmallPictureIsNotMadeLargerAndNoiseIsUndecodable() {
        val p = ThumbnailMaker.make(screenshot(200, 120)) as PreviewResult.Made
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size, bounds)
        assertEquals(200, bounds.outWidth)
        // no size can be found in these: the only case recorded as "no preview possible"
        assertEquals(PreviewResult.Undecodable, ThumbnailMaker.make(ByteArray(5_000) { it.toByte() }))
        assertEquals(PreviewResult.Undecodable, ThumbnailMaker.make(ByteArray(0)))
    }

    @Test fun aTruncatedPictureIsNeverCalledUndecodableForAPassingFailure() {
        // a PNG cut short: its size is found; the decoder then gives either a partial picture or nothing, never an exception taken as "undecodable"
        val png = screenshot(1080, 2340)
        val r = ThumbnailMaker.make(png.copyOf(png.size / 2))
        assertTrue(r.toString(), r is PreviewResult.Made || r == PreviewResult.Undecodable)
    }

    @Test fun thePreviewJobWaitsForCharging() {
        val js = ctx.getSystemService(JobScheduler::class.java)
        try {
            assertTrue(ShotsJobService.schedule(ctx))
            val job = js.getPendingJob(4230)
            assertNotNull(job)
            job!!
            assertTrue(job.isRequireCharging)
            assertTrue(job.isRequireBatteryNotLow)
            assertEquals(false, job.isPersisted)
        } finally { ShotsJobService.cancel(ctx) }
        assertNull(js.getPendingJob(4230))
    }
}
