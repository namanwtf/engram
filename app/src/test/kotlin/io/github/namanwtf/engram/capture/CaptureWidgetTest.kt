package io.github.namanwtf.engram.capture

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D400, D401: the widget's two buttons start the shortcut door with an explicit, immutable intent that carries only the mode, and the
 * door then opens the pill with only the mode and the source `manual`, as for a shortcut. Placing the widget draws its two buttons.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CaptureWidgetTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun eachButtonStartsTheShortcutDoorWithOnlyItsMode() {
        assertEquals(listOf(QuickMode.NOTE, QuickMode.RECORD), CaptureWidget.MODES)
        for (mode in CaptureWidget.MODES) {
            val i = CaptureWidget.intent(app, mode)
            assertEquals(ShortcutActivity::class.java.name, i.component!!.className, "explicit, to the door")
            assertEquals(app.packageName, i.component!!.packageName)
            assertEquals(setOf(ShortcutRequest.EXTRA_MODE), i.extras!!.keySet(), "only the mode")
            assertEquals(mode, ShortcutRequest.modeOf(i))
            assertNull(i.data)
            assertNull(i.clipData)
        }
    }

    @Test fun thePendingIntentsAreImmutableAndDistinct() {
        val note = CaptureWidget.pendingIntent(app, QuickMode.NOTE)
        val record = CaptureWidget.pendingIntent(app, QuickMode.RECORD)
        for ((pi, mode) in listOf(note to QuickMode.NOTE, record to QuickMode.RECORD)) {
            val shadow = shadowOf(pi)
            assertTrue(shadow.isActivity)
            assertTrue(pi.isImmutable, "FLAG_IMMUTABLE: the launcher cannot fill anything in")
            assertTrue(shadow.flags and PendingIntent.FLAG_IMMUTABLE != 0)
            assertEquals(setOf(ShortcutRequest.EXTRA_MODE), shadow.savedIntent.extras!!.keySet())
            assertEquals(mode.wire, shadow.savedIntent.getStringExtra(ShortcutRequest.EXTRA_MODE))
        }
        assertTrue(note != record, "two buttons, two pending intents")
    }

    @Test fun theDoorOpensThePillWithOnlyTheModeAndTheSource() {
        for (mode in CaptureWidget.MODES) {
            val activity = Robolectric.buildActivity(ShortcutActivity::class.java, CaptureWidget.intent(app, mode)).create().get()
            val started = assertNotNull(shadowOf(activity).nextStartedActivity)
            assertEquals(QuickCaptureActivity::class.java.name, started.component!!.className)
            assertEquals(setOf("mode", "source"), started.extras!!.keySet())
            assertEquals(mode.wire, started.getStringExtra("mode"))
            assertEquals("manual", started.getStringExtra("source"))
            assertTrue(activity.isFinishing)
        }
    }

    @Test fun placingTheWidgetDrawsItsTwoButtonsAndNothingElse() {
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        val id = manager.createWidget(CaptureWidget::class.java, R.layout.capture_widget)
        val view = assertNotNull(manager.getViewFor(id))
        assertNotNull(view.findViewById(R.id.widget_note))
        assertNotNull(view.findViewById(R.id.widget_record))
        assertEquals(app.getString(R.string.widget_note_description), view.findViewById<android.view.View>(R.id.widget_note).contentDescription)
        // a tap on Note starts the shortcut door with the note mode
        view.findViewById<android.view.View>(R.id.widget_note).performClick()
        val started: Intent = assertNotNull(shadowOf(app).nextStartedActivity, "the tap started something")
        assertEquals(ShortcutActivity::class.java.name, started.component!!.className)
        assertEquals("note", started.getStringExtra(ShortcutRequest.EXTRA_MODE))
    }
}
