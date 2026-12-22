package io.github.namanwtf.engram.ui.settings

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.NoHost
import io.github.namanwtf.engram.ui.state.BackupView
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Backup page tells the window when the backup words are on screen (D435): from the moment they are being read (no first frame
 * of them before the window is secure), while shown, and not after they are hidden or the page is gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupWordsWindowTest {
    @get:Rule val rule = createComposeRule()

    private class Recorder : EngramHost by NoHost {
        val calls = mutableListOf<Boolean>()
        override fun wordsOnScreen(shown: Boolean) { calls += shown }
    }

    private val host = Recorder()
    private val words = BackupView.Shown(List(12) { "word$it" })

    @Test fun theWindowKnowsWhileTheWordsAreOnScreen() {
        var view by mutableStateOf<BackupView>(BackupView.Hidden)
        var open by mutableStateOf(true)
        rule.setContent {
            CompositionLocalProvider(LocalEngramHost provides host) {
                EngramTheme(dark = false) { if (open) BackupContent(view, noScreenLock = false, onBack = null, actions = object : BackupActions {}) }
            }
        }
        fun now(): Boolean { rule.waitForIdle(); return host.calls.last() }
        assertFalse(now(), "the page without the words can be captured")
        view = BackupView.Loading
        assertTrue(now(), "secure before the words arrive")
        view = words
        assertTrue(now(), "the words on screen")
        view = BackupView.Hidden
        assertFalse(now(), "hidden again")
        view = words
        assertTrue(now())
        open = false
        assertFalse(now(), "the page gone with the words shown: the window is let go")
    }

    @Test fun onlyTheWordsMakeItSecure() {
        // the typing dialog is secure on its own (SecureDialog)
        val others = listOf(BackupView.Hidden, BackupView.None, BackupView.ConfirmNew, BackupView.Failed, BackupView.Typing())
        for (v in others) assertFalse(secureForWords(v), v.toString())
        assertTrue(secureForWords(BackupView.Loading))
        assertTrue(secureForWords(words))
    }
}
