package io.github.namanwtf.engram

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import io.github.namanwtf.engram.voice.MeetingRecordingService
import io.github.namanwtf.engram.voice.TranscribeJobService
import io.github.namanwtf.engram.voice.VoiceNotes
import io.github.namanwtf.engram.voice.VoiceTranscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EngramApp : Application() {
    lateinit var vault: Vault
        private set

    /** Whether the open memory was opened through a check of the owner (D436): the gates of lasting access read it. */
    val checkedSession = io.github.namanwtf.engram.ui.lock.CheckedSession { if (::vault.isInitialized) vault.session else null }
    lateinit var prefs: AppPrefs
        private set
    lateinit var voice: VoiceTranscription
        private set

    /** For work that must finish even when the screen that started it goes away (saving a voice note). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Where a meeting recorder's short messages ("Meeting saved", "too short") go: the live [AppController] registers this when a screen
     * is up, and it is null while Engram is backgrounded or locked (the meeting is still saved through the sealed inbox either way).
     */
    @Volatile var onMeetingOutcome: ((VoiceNotes.Outcome) -> Unit)? = null

    /**
     * The meeting recorder (D451). App-scoped and a single instance, so a meeting survives a rotation, a lock and leaving the screen, and
     * keeps recording with the screen off inside [MeetingRecordingService] (a microphone foreground service). A plain voice note is
     * different — it lives on the [AppController] and records only while its sheet is on screen. Records up to 30 minutes and saves
     * through the same sealed inbox as every other capture.
     */
    val meetings: VoiceNotes by lazy {
        VoiceNotes(
            this, appScope, actor = "user",
            say = { o -> onMeetingOutcome?.invoke(o) },
            kind = ItemKind.MEETING, maxSamples = VoiceFormat.MEETING_MAX_SAMPLES,
            onRecordingActive = { active ->
                if (active) MeetingRecordingService.start(this) else MeetingRecordingService.stop(this)
            },
        )
    }

    /** Automatic backup into the folder the person picked (D130): a snapshot of the locked vault on the charger, once a day. */
    val backups: io.github.namanwtf.engram.backup.Backups by lazy { io.github.namanwtf.engram.backup.Backups(this, vault) }

    /** Imported model files (public, not part of the encrypted memory). */
    val models: ModelPacks by lazy { ModelPacks(this) }

    /**
     * The one-time capability tokens Engram mints for Atom to read one of its files (D448). The same instance the Cosmos Link service's
     * handler redeems against and the picture reader mints into; dropped at every lock, since a token is only ever minted while unlocked.
     */
    val linkTokens = io.github.namanwtf.engram.core.link.CapabilityTokens()

    /**
     * A reminder whose notification was tapped and that the open app should open (D469). Set from the tap intent (even while locked, since
     * this is the Application); the shell consumes it once it is up after unlock and clears it. Only an id — no memory text — so it is safe
     * to hold here. The memory stays private: while the vault is locked this does nothing but wait.
     */
    val pendingNudge = MutableStateFlow<String?>(null)

    /** When the lock falls (main thread only). */
    private val timing = LockTiming()

    private val _hideInScreenshots = MutableStateFlow(AppPrefs.HIDE_DEFAULT) // read from the preferences in onCreate
    /** Settings > Privacy, "Hide Engram in screenshots and recent apps" (D101). Followed live by the main screen and the quick note. */
    val hideInScreenshots: StateFlow<Boolean> = _hideInScreenshots

    fun setHideInScreenshots(on: Boolean) { prefs.hideInScreenshots = on; _hideInScreenshots.value = on }

    /** The settings went back to their defaults (the memory was deleted): the switch shows the default again, and nothing is written. */
    fun resetHideInScreenshots() { _hideInScreenshots.value = AppPrefs.HIDE_DEFAULT }

    /**
     * What D416 removed goes from an older install too: the channel of the "Screenshot kept" notification (so it no longer shows in
     * Android's notification settings) and the two settings nothing reads now. Cheap and safe to repeat at every start.
     */
    private fun forgetRemovedOffers() {
        runCatching { getSystemService(android.app.NotificationManager::class.java)?.deleteNotificationChannel(REMOVED_SHOT_CHANNEL) }
        runCatching { prefs.dropRemoved() }
    }

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
        prefs = AppPrefs(this)
        _hideInScreenshots.value = prefs.hideInScreenshots
        forgetRemovedOffers()
        // what the briefs and reminders of an older version left outside the memory (D420): once, off the main thread
        Thread({ runCatching { LegacyCleanup.run(this, prefs) } }, "engram-cleanup").apply { priority = Thread.MIN_PRIORITY }.start()
        voice = VoiceTranscription(this, vault)
        io.github.namanwtf.engram.capture.ScreenshotWatcher.schedule(this)
        // voice notes and pictures are turned into text while charging, and only while the memory is open: arm a job when something waits, drop both at lock
        appScope.launch {
            combine(vault.state, vault.pendingInbox) { s, n -> s to n }.collect { (state, _) ->
                if (state == VaultState.UNLOCKED) {
                    armTranscription()
                    // the database is now at this build's schema: a snapshot made while locked says so in its header
                    runCatching { backups.prefs.dbSchema = io.github.namanwtf.engram.core.db.Schema.VERSION }
                } else {
                    // automatic backup (D133): "Back up now" needs the open memory and goes; the daily job is armed (here, at app
                    // start and at every lock), because the daily backup is a snapshot made while locked
                    io.github.namanwtf.engram.backup.BackupJobService.cancelNow(this@EngramApp)
                    runCatching { backups.armDaily() }
                    // both model jobs are armed only while the memory is open (arming at unlock goes through the inbox drain)
                    runCatching { TranscribeJobService.cancel(this@EngramApp) }
                    io.github.namanwtf.engram.ocr.OcrJobService.cancel(this@EngramApp)
                    io.github.namanwtf.engram.shots.ShotsJobService.cancel(this@EngramApp)
                    models.work.wake() // a run waiting for the model lock sees the lock at once and ends
                    linkTokens.clear() // a file-reading token minted for Atom does not outlive the lock (D448)
                }
            }
        }
        // Work out and show the reminders whenever the memory unlocks (D462; spec sections 5 and 6: at the next unlock, never polling).
        // Each pass is launched on its own so it never holds up the unlock path, and it is a no-op until the notification permission is
        // granted. Engram locks when the screen turns off, so an alarm would mostly wake to a locked memory it cannot read; unlock is the
        // real trigger, as it is for the charging jobs above.
        appScope.launch {
            vault.state.collect { state ->
                if (state == VaultState.UNLOCKED) launch { runCatching { io.github.namanwtf.engram.nudge.NudgeRunner.runOnce(this@EngramApp) } }
            }
        }
        // the English text reader ships in the APK (D449): put its files in place on first run, so pictures read with nothing to import.
        // Then the leftovers of a model import that a crash cut off (nothing else is importing this early in the process), then a first
        // look at models never opened (each under the shared model lock, behind any run already going)
        Thread({
            runCatching { seedBundledModels() }
            runCatching { models.inventory.cleanUp() }
            runCatching { io.github.namanwtf.engram.ocr.OcrRunner.probeNew(this, onDemand = false) }
            runCatching { VoiceTranscription.probeNew(this, onDemand = false) }
        }, "engram-models").apply { priority = Thread.MIN_PRIORITY }.start()
        // lock when the screen turns off (a dynamic receiver of this process only: it costs nothing while the process is not running)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (prefs.lockOnScreenOff) vault.lock() }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * Installs the bundled models on first run: the English text reader (D449 — detector, Latin recogniser, dictionary) and the
     * whisper-tiny voice model (D450 — encoder, decoder, tokenizer, generation config), read from the app's own assets and checked
     * against the pins compiled in, so pictures read and voice notes transcribe on this phone with nothing to download. A build made
     * without the model files (a local build, where the files are not fetched) carries no such assets, and this does nothing. Off the
     * main thread (it hashes tens of megabytes); when it installs the reader the charging OCR job is armed so waiting pictures get read,
     * and when it installs the voice model any waiting transcription is armed.
     */
    private fun seedBundledModels() {
        seedGroup(
            "ocr",
            listOf(
                ModelPacks.OCR_DETECTOR,
                ModelPacks.recognizerId(io.github.namanwtf.engram.core.ocr.OcrScript.LATIN),
                ModelPacks.dictionaryId(io.github.namanwtf.engram.core.ocr.OcrScript.LATIN),
            ),
        ).ifNotEmpty { runCatching { io.github.namanwtf.engram.ocr.OcrJobService.schedule(this) } }
        seedGroup("speech", io.github.namanwtf.engram.core.voice.SpeechModels.TINY_FILES)
            .ifNotEmpty { runCatching { armTranscription() } }
    }

    private fun seedGroup(subdir: String, ids: List<String>): List<String> =
        io.github.namanwtf.engram.core.models.BundledSeed.seed(models.inventory, models.catalog, ids) { id ->
            val spec = models.spec(id) ?: return@seed null
            runCatching { assets.open("models/$subdir/$id.${spec.format}") }.getOrNull()
        }

    private inline fun List<String>.ifNotEmpty(block: () -> Unit) { if (isNotEmpty()) block() }

    private fun armTranscription() {
        val s = vault.session ?: return
        val waiting = runCatching { synchronized(s.store.lock) { if (vault.session === s) s.store.pendingJobs("transcribe").isNotEmpty() else false } }.getOrDefault(false)
        if (waiting) runCatching { TranscribeJobService.schedule(this) }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val lockNow = Runnable { vault.lock() }

    /**
     * Engram is about to open a system screen on top of itself (the file picker for an export or a restore, the screen-lock
     * confirmation where the biometric prompt cannot be used). For at most two minutes (or [forMs]: five for the maker and battery
     * settings pages) that is not "leaving". See [LockTiming].
     */
    fun allowSystemScreen(forMs: Long = LockTiming.SYSTEM_SCREEN_GRACE_MS) { timing.allowSystemScreen(System.currentTimeMillis(), forMs) }

    /** The system screen answered (or could not be opened): from now on leaving Engram counts as leaving again. */
    fun systemScreenClosed() { act(timing.systemScreenClosed(System.currentTimeMillis(), prefs.lockDelayMs, unlocked())) }

    private val _foreground = MutableStateFlow(false)
    /**
     * True while Engram's main screen is in the foreground (started, and not left for another app). Atom's digests are asked for only
     * then (D390): the queue lets Atom go the moment this turns false.
     */
    val foreground: StateFlow<Boolean> = _foreground

    /** The main screen left the foreground: lock now, or after the user's delay (a plain timer, no wake lock). */
    fun onLeft() {
        _foreground.value = false
        act(timing.left(System.currentTimeMillis(), prefs.lockDelayMs, unlocked()))
    }

    /** The main screen came back: if the delay has run out while the process was frozen, lock; otherwise stay open. */
    fun onReturned() {
        act(timing.returned(System.currentTimeMillis(), unlocked()))
        _foreground.value = true
    }

    /** Memory is being reclaimed and the UI is hidden: with an immediate lock configured, do not keep keys around. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN && timing.delay(System.currentTimeMillis(), prefs.lockDelayMs) <= 0L) vault.lock()
    }

    private fun unlocked() = vault.state.value == VaultState.UNLOCKED

    private fun act(a: LockTiming.Action) {
        when (a) {
            LockTiming.Action.Keep -> Unit
            LockTiming.Action.Cancel -> handler.removeCallbacks(lockNow)
            LockTiming.Action.LockNow -> { handler.removeCallbacks(lockNow); vault.lock() }
            is LockTiming.Action.LockIn -> { handler.removeCallbacks(lockNow); handler.postDelayed(lockNow, a.ms) }
        }
    }

    private companion object {
        /** The channel of the "Screenshot kept" notification that D416 removed (it was "after_screenshot"). */
        const val REMOVED_SHOT_CHANNEL = "after_screenshot"
    }
}

val Context.engram: EngramApp get() = applicationContext as EngramApp
