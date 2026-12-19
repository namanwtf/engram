package io.github.namanwtf.engram

import android.app.Application
import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D372 on a real preferences file: the old AI keys are read once, moved to "Use Atom's AI", and removed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AiPrefsMigrationTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val file get() = context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)

    private fun old(mode: String?, personal: Boolean?, work: Boolean?) {
        file.edit().clear().apply {
            mode?.let { putString(AppPrefs.OLD_AI_MODE, it) }
            personal?.let { putBoolean(AppPrefs.OLD_AI_PERSONAL, it) }
            work?.let { putBoolean(AppPrefs.OLD_AI_WORK, it) }
        }.commit()
    }

    private fun oldKeysGone() {
        for (k in listOf(AppPrefs.OLD_AI_MODE, AppPrefs.OLD_AI_PERSONAL, AppPrefs.OLD_AI_WORK)) assertFalse(file.contains(k), k)
    }

    @Test fun cloudWithPersonalOffBecomesOnAndTheOldKeysGo() {
        old("cloud", personal = false, work = true)
        assertTrue(AppPrefs(context).aiUseAtom)
        oldKeysGone()
        assertTrue(file.getBoolean(AppPrefs.KEY_AI_USE, false))
    }

    @Test fun onDeviceWithPersonalOffBecomesOn() {
        old("on_device", personal = false, work = null)
        assertTrue(AppPrefs(context).aiUseAtom)
        oldKeysGone()
    }

    @Test fun anOffThePersonChoseStaysOff() {
        old("off", personal = true, work = null)
        assertFalse(AppPrefs(context).aiUseAtom)
        oldKeysGone()
        assertFalse(AppPrefs(context).aiUseAtom) // read again from the new key
    }

    @Test fun aNewInstallIsOnAndWritesNothingUntilTheSwitchIsUsed() {
        old(null, null, null)
        val prefs = AppPrefs(context)
        assertTrue(prefs.aiUseAtom)
        assertFalse(file.contains(AppPrefs.KEY_AI_USE))
        prefs.aiUseAtom = false
        assertEquals(false, AppPrefs(context).aiUseAtom)
    }
}
