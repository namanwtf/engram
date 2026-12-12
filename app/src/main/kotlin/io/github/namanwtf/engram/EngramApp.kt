package io.github.namanwtf.engram

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import io.github.namanwtf.engram.voice.TranscribeJobService
import io.github.namanwtf.engram.voice.VoiceTranscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EngramApp : Application() {
    lateinit var vault: Vault
        private set
    lateinit var prefs: AppPrefs
        private set
    lateinit var voice: VoiceTranscription
        private set

    /** For work that must finish even when the screen that started it goes away (saving a voice note). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Imported model files (public, not part of the encrypted memory). */
    val models: ModelPacks by lazy { ModelPacks(this) }

    @Volatile private var leftAt = 0L
    /** The lock delay that applied when the main screen was left (see [allowSystemScreen]). */
    @Volatile private var leftDelay = 0L
    /** Until this time a system screen that Engram itself opened (file picker, screen-lock check) does not count as leaving. */
    @Volatile private var systemScreenUntil = 0L

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
        prefs = AppPrefs(this)
        voice = VoiceTranscription(this, vault)
        io.github.namanwtf.engram.capture.ScreenshotWatcher.schedule(this)
        // voice notes and pictures are turned into text while charging, and only while the memory is open: arm a job when something waits, drop both at lock
        appScope.launch {
            combine(vault.state, vault.pendingInbox) { s, n -> s to n }.collect { (state, _) ->
                if (state == VaultState.UNLOCKED) armTranscription()
                else {
                    // both model jobs are armed only while the memory is open (arming at unlock goes through the inbox drain)
                    runCatching { TranscribeJobService.cancel(this@EngramApp) }
                    io.github.namanwtf.engram.ocr.OcrJobService.cancel(this@EngramApp)
                }
            }
        }
        // leftovers of a model import that a crash cut off (nothing else is importing this early in the process)
        Thread({ runCatching { models.inventory.cleanUp() }; runCatching { models.probeNew() } }, "engram-models").apply { priority = Thread.MIN_PRIORITY }.start()
        // lock when the screen turns off (a dynamic receiver of this process only: it costs nothing while the process is not running)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (prefs.lockOnScreenOff) vault.lock() }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun armTranscription() {
        val s = vault.session ?: return
        val waiting = runCatching { synchronized(s.store.lock) { if (vault.session === s) s.store.pendingJobs("transcribe").isNotEmpty() else false } }.getOrDefault(false)
        if (waiting) runCatching { TranscribeJobService.schedule(this) }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val lockNow = Runnable { vault.lock() }

    /**
     * Engram is about to open a system screen on top of itself (the file picker for an export or a restore, the screen-lock check
     * before an export). For at most [SYSTEM_SCREEN_GRACE_MS] that is not "leaving": the lock waits that long at least, even with
     * "lock at once" chosen. Locking on screen-off still applies. See docs/decisions.md D45.
     */
    fun allowSystemScreen() { systemScreenUntil = System.currentTimeMillis() + SYSTEM_SCREEN_GRACE_MS }

    /** The system screen answered: from now on leaving Engram counts as leaving again. */
    fun systemScreenClosed() { systemScreenUntil = 0 }

    private fun currentDelay(): Long {
        val now = System.currentTimeMillis()
        val delay = prefs.lockDelayMs
        return if (now < systemScreenUntil) maxOf(delay, systemScreenUntil - now) else delay
    }

    /** The main screen left the foreground: lock now, or after the user's delay (a plain timer, no wake lock). */
    fun onLeft() {
        leftAt = System.currentTimeMillis()
        handler.removeCallbacks(lockNow)
        if (vault.state.value != VaultState.UNLOCKED) return
        val delay = currentDelay()
        leftDelay = delay
        if (delay <= 0L) vault.lock() else handler.postDelayed(lockNow, delay)
    }

    /** The main screen came back: if the delay has run out while the process was frozen, lock; otherwise stay open. */
    fun onReturned() {
        handler.removeCallbacks(lockNow)
        val gone = leftAt
        leftAt = 0
        systemScreenUntil = 0
        if (gone != 0L && vault.state.value == VaultState.UNLOCKED && System.currentTimeMillis() - gone >= leftDelay) vault.lock()
    }

    /** Memory is being reclaimed and the UI is hidden: with an immediate lock configured, do not keep keys around. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN && currentDelay() <= 0L) vault.lock()
    }

    private companion object {
        const val SYSTEM_SCREEN_GRACE_MS = 120_000L
    }
}

val Context.engram: EngramApp get() = applicationContext as EngramApp
