package io.github.namanwtf.engram.ui.common

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowClipboardManager
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The backup words on the clipboard (D100, D435), on Android's clipboard: marked sensitive, gone after a minute if still Engram's,
 * something copied since left alone, and, when Engram is in the background and Android will not say whose clip it is, cleared at the
 * next focus rather than forgotten.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, shadows = [SensitiveClipCopyTest.BackgroundClipboard::class])
class SensitiveClipCopyTest {
    /** Android's clipboard, which tells an app in the background nothing about the clip (Android 10+). */
    @Implements(ClipboardManager::class)
    class BackgroundClipboard : ShadowClipboardManager() {
        @Implementation override fun getPrimaryClipDescription(): ClipDescription? = if (silent) null else super.getPrimaryClipDescription()

        companion object { @JvmStatic var silent = false }
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val cm = app.getSystemService(ClipboardManager::class.java)
    private val words = "alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima"

    private fun after(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun text(): String? = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.takeIf { it.isNotEmpty() }

    @After fun reset() { BackgroundClipboard.silent = false; SensitiveClip.inFront = false }

    @Test fun aMinute() { assertEquals(60_000L, SensitiveClip.CLEAR_AFTER_MS) }

    @Test fun theWordsAreMarkedSensitive() {
        SensitiveClip.copy(app, words)
        val clip = assertNotNull(cm.primaryClip)
        assertEquals(words, clip.getItemAt(0).text.toString())
        assertEquals(SensitiveClip.LABEL, clip.description.label.toString())
        assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE), "kept out of the preview and the keyboard")
        assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, SensitiveClip.EXTRA_IS_SENSITIVE)
    }

    @Test fun clearedAfterAMinute() {
        SensitiveClip.inFront = true
        SensitiveClip.copy(app, words)
        after(SensitiveClip.CLEAR_AFTER_MS - 1)
        assertEquals(words, text(), "still there before the minute is over")
        after(1)
        assertNull(text(), "gone after a minute")
    }

    @Test fun somethingCopiedSinceIsLeftAlone() {
        SensitiveClip.inFront = true
        SensitiveClip.copy(app, words)
        cm.setPrimaryClip(ClipData.newPlainText("link", "https://example.org"))
        after(SensitiveClip.CLEAR_AFTER_MS)
        assertEquals("https://example.org", text())
        SensitiveClip.onFocus(app)
        assertEquals("https://example.org", text(), "and not at the next focus either")
    }

    @Test fun inTheBackgroundTheClearWaitsForTheNextFocus() {
        SensitiveClip.copy(app, words)
        BackgroundClipboard.silent = true // Engram left: Android says nothing about the clip
        after(SensitiveClip.CLEAR_AFTER_MS)
        assertEquals(words, text(), "not cleared blindly")
        // back in front: Android tells the truth again, and the clip is still Engram's
        BackgroundClipboard.silent = false
        SensitiveClip.inFront = true
        SensitiveClip.onFocus(app)
        assertNull(text(), "cleared at the next focus")
    }

    @Test fun inTheBackgroundAClipCopiedSinceSurvivesTheNextFocus() {
        SensitiveClip.copy(app, words)
        BackgroundClipboard.silent = true
        after(SensitiveClip.CLEAR_AFTER_MS)
        BackgroundClipboard.silent = false
        cm.setPrimaryClip(ClipData.newPlainText("note", "milk"))
        SensitiveClip.inFront = true
        SensitiveClip.onFocus(app)
        assertEquals("milk", text())
    }

    @Test fun aFocusBeforeTheMinuteClearsNothing() {
        SensitiveClip.inFront = true
        SensitiveClip.copy(app, words)
        after(1_000)
        SensitiveClip.onFocus(app)
        assertEquals(words, text())
        assertFalse(text().isNullOrEmpty())
    }
}
