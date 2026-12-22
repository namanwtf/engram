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
        val main = read("MainActivity.kt")
        assertTrue("secureFor(hide, words, typing)" in main)
        assertTrue("secureFor(engram.hideInScreenshots.value, showingWords.value, typingWords.value)" in main)
        val code = src.walk().filter { it.isFile && it.name.endsWith(".kt") }.associate { it.name to it.readText() }
        val secureDialogs = code.filter { (name, text) -> name != "HardenedWindow.kt" && "SecureDialog" in text }.keys.sorted()
        assertEquals(listOf("BackupScreen.kt", "ExportSection.kt"), secureDialogs, "only where the words or the export phrase are typed")
        val forcedOn = code.filter { (_, text) -> "SecureFlagPolicy.SecureOn" in text || "LayoutParams.FLAG_SECURE" in text }.keys.sorted()
        assertEquals(listOf("HardenedWindow.kt", "ScreenSecurity.kt"), forcedOn, "the flag is forced in one place each, nowhere else")
        val words = listOf("ui/lock/RecoveryScreen.kt", "ui/onboarding/RestoreStep.kt")
        for (path in words) assertTrue("SecureWhileTypingWords()" in read(path), path)
    }
}
