package io.github.namanwtf.engram

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
        // lock when the screen turns off (a dynamic receiver of this process only: it costs nothing while the process is not running)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (prefs.lockOnScreenOff) vault.lock() }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** The main screen left the foreground. */
    fun onLeft() { leftAt = System.currentTimeMillis(); if (prefs.lockDelayMs == 0L) vault.lock() }

    /** The main screen came back: lock if it was away longer than the user's delay. */
    fun onReturned() {
        val gone = leftAt
        leftAt = 0
        if (gone != 0L && vault.state.value == VaultState.UNLOCKED && System.currentTimeMillis() - gone >= prefs.lockDelayMs) vault.lock()
    }
}

val Context.engram: EngramApp get() = applicationContext as EngramApp
