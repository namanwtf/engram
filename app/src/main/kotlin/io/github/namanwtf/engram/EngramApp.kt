package io.github.namanwtf.engram

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState

class EngramApp : Application() {
    lateinit var vault: Vault
        private set
    lateinit var prefs: AppPrefs
        private set

    @Volatile private var leftAt = 0L

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
        prefs = AppPrefs(this)
        io.github.namanwtf.engram.capture.ScreenshotWatcher.schedule(this)
        io.github.namanwtf.engram.capture.CalendarSource.schedule(this)
        // lock when the screen turns off (a dynamic receiver of this process only: it costs nothing while the process is not running)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (prefs.lockOnScreenOff) vault.lock() }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val lockNow = Runnable { vault.lock() }

    /** The main screen left the foreground: lock now, or after the user's delay (a plain timer, no wake lock). */
    fun onLeft() {
        leftAt = System.currentTimeMillis()
        handler.removeCallbacks(lockNow)
        if (vault.state.value != VaultState.UNLOCKED) return
        val delay = prefs.lockDelayMs
        if (delay <= 0L) vault.lock() else handler.postDelayed(lockNow, delay)
    }

    /** The main screen came back: if the delay has run out while the process was frozen, lock; otherwise stay open. */
    fun onReturned() {
        handler.removeCallbacks(lockNow)
        val gone = leftAt
        leftAt = 0
        if (gone != 0L && vault.state.value == VaultState.UNLOCKED && System.currentTimeMillis() - gone >= prefs.lockDelayMs) vault.lock()
    }

    /** Memory is being reclaimed and the UI is hidden: with an immediate lock configured, do not keep keys around. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN && prefs.lockDelayMs <= 0L) vault.lock()
    }
}

val Context.engram: EngramApp get() = applicationContext as EngramApp
