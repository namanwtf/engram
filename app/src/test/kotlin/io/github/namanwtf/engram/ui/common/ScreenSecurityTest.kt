package io.github.namanwtf.engram.ui.common

import android.app.Application
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Screenshots of Engram are allowed by default (D261, D435); the backup words are the one thing never captured, whatever the switch
 * says; the switch "Hide Engram in screenshots and recent apps" still blanks every other window, live.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ScreenSecurityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun screenshotsAreAllowedByDefault() {
        assertFalse(AppPrefs.HIDE_DEFAULT)
        assertFalse(AppPrefs(app).hideInScreenshots, "a new install has never used the switch")
        assertFalse(secureFor(hide = AppPrefs.HIDE_DEFAULT, wordsShown = false, typingWords = false), "every ordinary screen can be captured")
    }

    @Test fun theBackupWordsAreSecureWhateverTheSwitchSays() {
        for (hide in listOf(false, true)) {
            assertTrue(secureFor(hide, wordsShown = true, typingWords = false), "words on screen, hide=$hide")
            assertTrue(secureFor(hide, wordsShown = false, typingWords = true), "words being typed, hide=$hide")
            assertTrue(secureFor(hide, wordsShown = true, typingWords = true), "both, hide=$hide")
        }
    }

    @Test fun theSwitchHidesEverythingElse() {
        assertTrue(secureFor(hide = true, wordsShown = false, typingWords = false))
        assertFalse(secureFor(hide = false, wordsShown = false, typingWords = false))
        // the person's choice is kept, on and then off again
        val prefs = AppPrefs(app)
        prefs.hideInScreenshots = true
        assertTrue(AppPrefs(app).hideInScreenshots)
        prefs.hideInScreenshots = false
        assertFalse(AppPrefs(app).hideInScreenshots)
    }

    @Test fun aWindowWithoutWordsFollowsTheSwitchLive() {
        val hide = MutableStateFlow(false)
        val a = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        fun secure() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        a.secureWhileHiding(hide)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(secure(), "off by default: the approval of another app and the quick note can be captured")
        hide.value = true
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(secure(), "the switch turned on: blank at once")
        hide.value = false
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(secure())
    }

    @Test fun aWindowStartsSecureWhenTheSwitchIsAlreadyOn() {
        val a = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        a.secureWhileHiding(MutableStateFlow(true))
        assertTrue(a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0, "secure before anything is drawn")
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * The main window (MainActivity hands its host calls, pause and resume to [MainWindowSecurity]), on a real window. A change of the
     * words is applied inside the call, before the next frame.
     */
    @Test fun theMainWindowIsSecureWhileTheWordsAreOnScreen() {
        val hide = MutableStateFlow(false)
        val a = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        fun secure() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        val w = MainWindowSecurity(a, hide)
        w.start()
        idle()
        assertFalse(secure(), "screenshots allowed by default")
        w.wordsOnScreen(true)
        assertTrue(secure(), "the words on screen: secure with the switch off")
        w.wordsOnScreen(false)
        assertFalse(secure())
        w.typingWords(true)
        assertTrue(secure(), "the words being typed")
        w.typingWords(false)
        assertFalse(secure())
        hide.value = true; idle()
        assertTrue(secure(), "the switch on")
        w.wordsOnScreen(true); w.wordsOnScreen(false)
        assertTrue(secure(), "words gone, the switch still on")
        hide.value = false; idle()
        assertFalse(secure())
    }

    @Test fun leavingWithTheWordsShownStaysSecureUntilBackInFront() {
        val hide = MutableStateFlow(false)
        val a = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        fun secure() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        val w = MainWindowSecurity(a, hide)
        w.start()
        w.wordsOnScreen(true)
        assertTrue(secure(), "applied inside the call, before the pause that may follow at once")
        w.paused()
        assertTrue(secure())
        w.wordsOnScreen(false) // the Backup screen hides the words on the same pause
        assertTrue(secure(), "not lifted before Android takes the recents picture")
        w.resumed()
        assertFalse(secure(), "back in front: the switch decides again")
        // paused without the words: the setting is followed, also while paused
        w.paused()
        hide.value = true; idle()
        assertTrue(secure())
        w.resumed()
        assertTrue(secure())
    }

    @Test fun theMainWindowStartsSecureWhenTheSwitchIsAlreadyOn() {
        val a = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        MainWindowSecurity(a, MutableStateFlow(true)).start()
        assertTrue(a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0, "secure before anything is drawn")
    }

    /**
     * Which window uses which rule. The activities need the whole app to start, which these tests cannot build (the Keystore), so the
     * wiring is read from the code: the approval of another app and the quick note follow the switch; the main window takes the
     * backup words into account; the only dialogs secure whatever the switch says are the ones where the words are typed.
     */
    @Test fun eachWindowUsesItsRule() {
        val src = File("src/main/kotlin/io/github/namanwtf/engram")
        fun read(path: String) = File(src, path).readText()
        for (path in listOf("link/LinkApprovalActivity.kt", "capture/QuickCaptureActivity.kt")) {
            val code = read(path)
            assertTrue("secureWhileHiding(engram.hideInScreenshots)" in code, path)
            assertFalse("LayoutParams.FLAG_SECURE" in code, "$path sets FLAG_SECURE only through the switch")
        }
        // MainActivity cannot be built here: it hands everything of the rule to MainWindowSecurity (tested above), and only that
        val main = read("MainActivity.kt")
        for (line in listOf(
            "MainWindowSecurity(this, engram.hideInScreenshots)", "security.start() // before anything is drawn\n        super.onCreate(",
            "override fun wordsOnScreen(shown: Boolean) = security.wordsOnScreen(shown)",
            "override fun typingWords(typing: Boolean) = security.typingWords(typing)", "security.paused()", "security.resumed()",
        )) assertTrue(line in main, line)
        assertFalse("setSecure(" in main, "the main window's flag is set only by MainWindowSecurity")
        // the Backup screen's Copy is the sensitive clip that clears itself (SensitiveClipTest)
        assertTrue("override fun copy(words: List<String>) = SensitiveClip.copy(context, words.joinToString(\" \"))" in read("ui/settings/BackupScreen.kt"))
        val code = src.walk().filter { it.isFile && it.name.endsWith(".kt") }.associate { it.name to it.readText() }
        val secureDialogs = code.filter { (name, text) -> name != "HardenedWindow.kt" && "SecureDialog" in text }.keys.sorted()
        assertEquals(listOf("BackupScreen.kt", "ExportSection.kt"), secureDialogs, "only where the words or the export phrase are typed")
        val forcedOn = code.filter { (_, text) -> "SecureFlagPolicy.SecureOn" in text || "LayoutParams.FLAG_SECURE" in text }.keys.sorted()
        assertEquals(listOf("HardenedWindow.kt", "ScreenSecurity.kt"), forcedOn, "the flag is forced in one place each, nowhere else")
        // nor is it forced off: a dialog with SecureOff would be captured even with the switch on
        // (every other dialog inherits the window's flag)
        val forcedOff = code.filter { (_, text) -> "SecureOff" in text }.keys.sorted()
        assertEquals(emptyList(), forcedOff, "no window or dialog is ever forced capturable")
        val words = listOf("ui/lock/RecoveryScreen.kt", "ui/onboarding/RestoreStep.kt")
        for (path in words) assertTrue("SecureWhileTypingWords()" in read(path), path)
    }
}
