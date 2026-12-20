package io.github.namanwtf.engram

import android.Manifest
import android.app.NotificationManager
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Screenshots from any screenshot folder (D416), on a real device (API 34): pictures in the folders Samsung, Xiaomi, Pixel and Honor
 * phones use are kept, a picture in another folder is not (even one whose name contains "screen"), and nothing is posted after a
 * screenshot is kept.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class ScreenshotFoldersInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)
    private val rows = ArrayList<Uri>()

    @Before fun setUp() {
        app.vault.destroy(); app.vault.create(); app.vault.lock()
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, ScreenshotWatcher.permission())
        // allowed, so that "nothing posted" below means nothing was posted, not that Android refused it
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(ScreenshotWatcher.enable(ctx))
        nm.cancelAll()
    }

    @After fun tearDown() {
        rows.forEach { runCatching { ctx.contentResolver.delete(it, null, null) } }
        ScreenshotWatcher.disable(ctx)
        app.vault.destroy()
    }

    /** A small picture in [folder] (a RELATIVE_PATH), as a phone's own screenshot would be. */
    private fun picture(folder: String) {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Screenshot_test_${System.nanoTime()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        rows += uri
        ctx.contentResolver.openOutputStream(uri)!!.use { out ->
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366AA.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    @Test fun everyScreenshotFolderIsKeptAndNothingElse() {
        picture("DCIM/Screenshots/") // Samsung, Xiaomi, OnePlus
        picture("Pictures/Screenshots/") // Pixel, Honor
        picture("Pictures/Screenshots/Chrome/") // a folder per app inside it
        picture("Pictures/Screen Recorder/") // contains "screen", is not a screenshot folder
        picture("DCIM/Camera/")
        assertEquals(3, ScreenshotWatcher.scan(ctx))
        // read once: a second scan finds nothing new
        assertEquals(0, ScreenshotWatcher.scan(ctx))
        Thread.sleep(1_000) // a post is handed to the system asynchronously: give one the chance to show
        assertEquals("nothing is posted after a screenshot", 0, nm.activeNotifications.size)
    }
}
