package io.github.namanwtf.engram.capture

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.core.model.CaptureSource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D292: the exported shortcut door reads one string extra, "mode", that must name a mode exactly, and opens the unexported capture pill
 * with a new intent that carries the mode and where it came from, and nothing of what it was given.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ShortcutRequestTest {
    @Test fun onlyAStringNamingAModeExactlyIsAMode() {
        assertEquals(QuickMode.NOTE, ShortcutRequest.parse("note"))
        assertEquals(QuickMode.RECORD, ShortcutRequest.parse("record"))
        assertEquals(QuickMode.PICTURE, ShortcutRequest.parse("picture"))
        for (bad in listOf(null, "", "NOTE", "Note", " note", "note ", "note\u0000", "camera", "voice", "tile", "record;picture")) {
            assertNull(ShortcutRequest.parse(bad), "\"$bad\"")
        }
        for (notAString in listOf<Any>(1, QuickMode.NOTE, arrayOf("note"), listOf("note"), Bundle(), Uri.parse("note"))) {
            assertNull(ShortcutRequest.parse(notAString), notAString.toString())
        }
    }

    @Test fun anIntentWithoutAModeOrWithAnotherTypeHasNone() {
        assertNull(ShortcutRequest.modeOf(null))
        assertNull(ShortcutRequest.modeOf(Intent()))
        assertNull(ShortcutRequest.modeOf(Intent().putExtra("mode", 2)))
        assertNull(ShortcutRequest.modeOf(Intent().putExtra("mode", arrayOf("note"))))
        assertEquals(QuickMode.RECORD, ShortcutRequest.modeOf(Intent().putExtra("mode", "record").putExtra("other", "x")))
    }

    @Test fun thePillIsOpenedWithOnlyTheModeAndWhereItCameFrom() {
        val given = Intent(ApplicationProvider.getApplicationContext(), ShortcutActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setData(Uri.parse("content://elsewhere/secret"))
            .putExtra("mode", "picture")
            .putExtra(QuickCaptureActivity.EXTRA_SOURCE, CaptureSource.TILE.wire) // claims to be the tile: ignored
            .putExtra(Intent.EXTRA_TEXT, "words from another app")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://elsewhere/file"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        given.clipData = ClipData.newRawUri("x", Uri.parse("content://elsewhere/clip"))
        val activity = Robolectric.buildActivity(ShortcutActivity::class.java, given).create().get()
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(QuickCaptureActivity::class.java.name, started.component?.className)
        assertEquals(setOf(QuickCaptureActivity.EXTRA_MODE, QuickCaptureActivity.EXTRA_SOURCE), started.extras!!.keySet())
        assertEquals("picture", started.getStringExtra(QuickCaptureActivity.EXTRA_MODE))
        assertEquals(CaptureSource.MANUAL.wire, started.getStringExtra(QuickCaptureActivity.EXTRA_SOURCE), "a shortcut is never the tile")
        assertNull(started.data)
        assertNull(started.clipData)
        assertNull(started.action)
        assertEquals(0, started.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        assertTrue(activity.isFinishing)
    }

    @Test fun noModeOpensNothing() {
        val given = Intent(ApplicationProvider.getApplicationContext(), ShortcutActivity::class.java).putExtra("mode", "camera")
        val activity = Robolectric.buildActivity(ShortcutActivity::class.java, given).create().get()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(activity.isFinishing)
    }
}
