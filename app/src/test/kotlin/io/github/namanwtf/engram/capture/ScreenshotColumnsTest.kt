package io.github.namanwtf.engram.capture

import android.app.Application
import android.provider.MediaStore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewOrigin
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * D426: a screenshot's file name says which app it was taken in, where the phone writes it there, and that app is what its capture
 * tells. The screenshot watcher and the past screenshots read the same columns, by position, the file name after the type. Nothing
 * beyond the images access Engram already has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ScreenshotColumnsTest {
    @Test fun aScreenshotKeepsTheAppItsFileNameSays() {
        val bytes = ByteArray(3)
        val c = ScreenshotWatcher.captureOf(1_700_000_000L, "image/jpeg", bytes, null, "shot:1", "Screenshot_20261209-200312_Chrome.jpg")
        assertEquals(NewOrigin(app = "Chrome"), c.origin)
        assertEquals(CaptureSource.SCREENSHOT, c.source)
        assertEquals(1_700_000_000_000L, c.createdAt)
        assertEquals("shot:1", c.sourceKey)
        assertEquals(NewOrigin(app = "com.android.chrome"), ScreenshotWatcher.captureOf(1L, null, bytes, null, "shot:2", "Screenshot_2026-12-09-20-03-12-123_com.android.chrome.png").origin)
        // a Pixel's name says no app; no name at all: no origin told (the store still keeps the time)
        assertNull(ScreenshotWatcher.captureOf(1L, null, bytes, null, "shot:3", "Screenshot_20261209-200312.png").origin)
        assertNull(ScreenshotWatcher.captureOf(1L, null, bytes, null, "shot:4", null).origin)
    }

    @Test fun theColumnsKeepReadsAreInTheirPlaces() {
        val c = ScreenshotWatcher.keepColumns
        assertEquals(ScreenshotWatcher.FOLDER_COLUMNS + 4, c.size)
        assertEquals(ScreenshotWatcher.folderColumns.toList(), c.take(ScreenshotWatcher.FOLDER_COLUMNS))
        assertEquals(MediaStore.Images.Media._ID, c[ScreenshotWatcher.FOLDER_COLUMNS])
        assertEquals(MediaStore.Images.Media.DATE_ADDED, c[ScreenshotWatcher.FOLDER_COLUMNS + 1])
        assertEquals(MediaStore.Images.Media.MIME_TYPE, c[ScreenshotWatcher.FOLDER_COLUMNS + 2])
        assertEquals(MediaStore.Images.Media.DISPLAY_NAME, c[ScreenshotWatcher.FOLDER_COLUMNS + 3])
    }
}
