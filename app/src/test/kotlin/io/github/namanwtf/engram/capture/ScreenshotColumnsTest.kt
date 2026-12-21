package io.github.namanwtf.engram.capture

import android.app.Application
import android.provider.MediaStore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * D426: the screenshot watcher and the past screenshots read the same columns, by position, and the file name (which says the app a
 * screenshot was taken in) is the one after the type. Nothing beyond the images access Engram already has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ScreenshotColumnsTest {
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
