package io.github.namanwtf.engram.capture

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.ActivityCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.capture.CapturePillContent
import io.github.namanwtf.engram.ui.capture.MicPromptDialogs
import io.github.namanwtf.engram.ui.capture.PillScrim
import io.github.namanwtf.engram.ui.common.decodePicture
import io.github.namanwtf.engram.voice.MicSource
import io.github.namanwtf.engram.voice.VoiceNotes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The capture pill outside the app (D290): from the Quick Settings tiles and the app shortcuts (D293), over the lock screen too. It
 * opens for a [QuickMode]: a note with the keyboard up, recording at once, or the photo picker first. Whatever is kept is sealed into
 * the inbox without unlocking Engram (this screen cannot read it back). Not exported: only the tiles and [ShortcutActivity] open it,
 * through [intent], with a mode and where it came from and nothing else (D292). [forScreenshot] adds a screenshot's key and its row in
 * the media database (D320): the note or the voice note then joins the screenshot, whose picture shows on the left (not over the lock
 * screen). Since D415 removed the notification after a screenshot, nothing opens it that way; the mode stays for a later way in.
 */
class QuickCaptureActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[QuickCaptureModel::class.java] }

    private val micAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permanent = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        model.voice(this).permissionResult(granted, permanent)
    }

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        when {
            uri != null -> model.loadPicture(uri)
            model.picture == null && model.text.isBlank() -> finish() // opened for a picture and none was chosen: nothing to keep
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        if (engram.hideInScreenshots.value) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // while "Hide Engram in screenshots and recent apps" is on (D101), nothing typed here shows up in screenshots or the recents preview
        lifecycleScope.launch {
            engram.hideInScreenshots.collect { hide ->
                if (hide) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        val attachTo = read(intent)
        val first = model.voice(this, actor)
        if (attachTo != null) adopt(attachTo, intent.getLongExtra(EXTRA_SHOT, -1L))
        if (savedInstanceState == null) when (mode) {
            QuickMode.NOTE -> Unit
            QuickMode.RECORD -> first.toggle() // asks for the microphone first if it was never allowed
            QuickMode.PICTURE -> pickPicture()
        }
        setContent {
            // a fresh pill for another screenshot (D325) is a new subtree: nothing of the pill before it (its microphone, its "saving"
            // that closes the pill) is watched any more
            key(model.generation) { CaptureTheme {
                val voice = model.voice(this)
                val state by voice.state.collectAsStateWithLifecycle()
                val saving by voice.saving.collectAsStateWithLifecycle()
                val rec = state as? RecorderState.Recording
                LaunchedEffect(saving) { if (saving) finish() } // a voice note is being kept: it says "Saved" itself
                val close = { if (!voice.recorder.isRecording) finish() }
                BackHandler(onBack = close)
                // the window dims the page itself; the pill stays clear of the keyboard, the system bars and a cut-out (D260)
                PillScrim(onDismiss = close, scrim = Color.Transparent, modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                    CapturePillContent(
                        text = model.text,
                        onText = { model.text = it; voice.note = it },
                        rec = rec,
                        held = voice.isHeld,
                        canSave = model.picture != null || model.text.isNotBlank(),
                        onSave = { if (voice.recorder.isRecording) voice.stopAndSave() else save(source, actor) },
                        onMicTap = { voice.note = model.text; voice.toggle() },
                        onMicHoldStart = { voice.note = model.text; voice.holdStart() },
                        onMicHoldEnd = voice::holdEnd,
                        onDiscard = voice::discard,
                        thumb = model.picture ?: model.shot,
                        onThumb = if (model.picture != null) ::pickPicture else null,
                        thumbLabel = if (model.picture == null && model.shot != null) getString(R.string.pill_for_screenshot) else null,
                        pictureFailed = model.pictureFailed,
                        focus = mode == QuickMode.NOTE,
                        micEnabled = !saving && model.picture == null,
                    )
                }
                MicPromptDialogs(voice, onAskPermission = ::askMicrophone, onOpenSettings = ::openAppSettings)
            } }
        }
    }

    /** What the pill keeps and how it opens, from [intent]; the screenshot's key when it is for one (D320). */
    private var mode = QuickMode.NOTE
    private var source = CaptureSource.MANUAL
    private var actor = FROM_SHORTCUT

    private fun read(intent: Intent): String? {
        val attachTo = intent.getStringExtra(EXTRA_ATTACH)?.takeIf(::isShotKey)
        // for a screenshot the pill offers words or a voice, not another picture
        mode = (QuickMode.parse(intent.getStringExtra(EXTRA_MODE)) ?: QuickMode.NOTE).let { if (attachTo != null && it == QuickMode.PICTURE) QuickMode.NOTE else it }
        source = if (intent.getStringExtra(EXTRA_SOURCE) == CaptureSource.TILE.wire) CaptureSource.TILE else CaptureSource.MANUAL
        actor = when {
            attachTo != null -> FROM_SCREENSHOT
            source == CaptureSource.TILE -> CaptureSource.TILE.wire
            else -> FROM_SHORTCUT
        }
        // the keyboard comes up only for a note; recording or picking, it would cover the page for nothing
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (mode == QuickMode.NOTE) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN,
        )
        return attachTo
    }

    /** The pill is for this screenshot (D320, D322): what is kept joins it. Its picture shows from [onStart], only while unlocked. */
    private fun adopt(attachTo: String, mediaId: Long) {
        model.attachTo = attachTo
        model.voice(this, actor).attachTo = attachTo
        model.shotMediaId = mediaId
        // aimed at a screenshot while on screen (an offer tapped with the pill open): the screen's comings and goings matter from now
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) listen()
    }

    /**
     * "Add a note" or "Add voice" while a pill is already open (D322, D325). The same screenshot's offer again changes nothing (but
     * "Add voice" starts a recording). An offer for another screenshot never re-aims what the pill holds: its words or its recording
     * are kept first, for the screenshot they were meant for, or as a note or voice note of their own when the pill was for none (a
     * tile or a shortcut), then the pill starts afresh for the new screenshot. A pill holding a picture of its own stays as it is (a
     * photo is not a note for a screenshot).
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val attachTo = intent.getStringExtra(EXTRA_ATTACH)?.takeIf(::isShotKey) ?: return
        when (offerTapped(model.attachTo, attachTo, holdsPicture = model.picture != null)) {
            OfferTap.IGNORE -> return
            OfferTap.SAME -> Unit
            OfferTap.FRESH -> {
                keepWhatItHolds()
                model.startFresh()
                setIntent(intent)
                read(intent)
                adopt(attachTo, intent.getLongExtra(EXTRA_SHOT, -1L))
                showShotIfUnlocked()
            }
        }
        val voice = model.voice(this, actor)
        if (QuickMode.parse(intent.getStringExtra(EXTRA_MODE)) == QuickMode.RECORD && !voice.recorder.isRecording && !voice.saving.value) voice.toggle()
    }

    /**
     * What the pill holds, kept where it was meant to go before the pill is aimed elsewhere (D325): a recording is stopped and kept
     * (with the words typed beside it, as ✓ would), else the words are kept as a note. Each says "Saved" as it always does.
     */
    private fun keepWhatItHolds() {
        val voice = model.voice(this)
        if (voice.recorder.isRecording) voice.stopAndSave()
        else model.capture(source, actor)?.let { Capturer.toast(this, Capturer.submit(this, it)) }
    }

    /**
     * While the pill is for a screenshot: drops its picture as soon as the screen goes off, so it is never on screen over the lock
     * screen, and shows it again once the phone is unlocked, which does not resume a pill that shows over the lock screen (D322, D325).
     */
    private val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> model.hideShot()
                Intent.ACTION_USER_PRESENT -> showShotIfUnlocked()
            }
        }
    }
    private var listening = false

    /** Listens to [screen] while started and aimed at a screenshot, from [onStart] or from [adopt]; [onStop] ends it. */
    private fun listen() {
        if (listening || model.attachTo == null) return
        val filter = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) }
        androidx.core.content.ContextCompat.registerReceiver(this, screen, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        listening = true
    }

    override fun onStart() {
        super.onStart()
        listen()
        showShotIfUnlocked()
    }

    override fun onResume() {
        super.onResume()
        showShotIfUnlocked()
    }

    /** The screenshot's picture while the phone is unlocked; none over the lock screen (the words typed stay, as in any pill). */
    private fun showShotIfUnlocked() {
        if (model.attachTo == null) return
        val locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked) model.hideShot() else model.showShot()
    }

    override fun onStop() {
        if (listening) { runCatching { unregisterReceiver(screen) }; listening = false }
        model.hideShot()
        super.onStop()
        // leaving the pill (home, the screen turning off, another app) ends the recording and keeps it
        if (!isChangingConfigurations) model.voice(this).stopAndSave()
    }

    private fun save(source: CaptureSource, actor: String) {
        val capture = model.capture(source, actor) ?: return
        Capturer.toast(this, Capturer.submit(this, capture))
        model.clear()
        finish()
    }

    private fun pickPicture() {
        try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.capture_no_picker, Toast.LENGTH_LONG).show()
            if (model.picture == null && model.text.isBlank()) finish()
        }
    }

    private fun askMicrophone() {
        val voice = model.voice(this)
        val permission = Manifest.permission.RECORD_AUDIO
        val prefs = engram.prefs
        when {
            MicSource.hasPermission(this) -> voice.permissionResult(true, false)
            prefs.micAccessAsked && !ActivityCompat.shouldShowRequestPermissionRationale(this, permission) -> voice.needsSettings()
            else -> { prefs.micAccessAsked = true; micAccess.launch(permission) }
        }
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try { startActivity(intent) } catch (_: Exception) { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    companion object {
        const val EXTRA_SOURCE = "source"
        const val EXTRA_MODE = "mode"
        /** Who kept a capture opened from an app shortcut (its source is a typed note, a voice note or a picture). */
        const val FROM_SHORTCUT = "shortcut"
        /** Who kept a note opened from the notification after a screenshot (D320). */
        const val FROM_SCREENSHOT = "after_screenshot"
        const val EXTRA_ATTACH = "attach_to"
        const val EXTRA_SHOT = "shot_media_id"

        /**
         * What an open pill does with an offer for the screenshot [offered] (D325), aimed at [target] (null: a tile's or a shortcut's
         * pill). A pill holding a picture of its own ignores it (D322); the same screenshot's offer again keeps the pill as it is; any
         * other starts a fresh pill once what this one holds is kept where it was meant to go.
         */
        fun offerTapped(target: String?, offered: String, holdsPicture: Boolean): OfferTap = when {
            holdsPicture -> OfferTap.IGNORE
            target == offered -> OfferTap.SAME
            else -> OfferTap.FRESH
        }

        /** The keys [ScreenshotWatcher] gives screenshots: anything else in [EXTRA_ATTACH] is ignored. */
        fun isShotKey(key: String): Boolean = key.length in 8..64 && key.startsWith("shot:") && key.drop(5).all { it.isLetterOrDigit() }

        /**
         * The only way in (D292): a new explicit intent that carries the mode and where it came from, and nothing else, whatever the
         * intent that led here held.
         */
        fun intent(context: Context, mode: QuickMode, source: CaptureSource): Intent =
            Intent(context, QuickCaptureActivity::class.java)
                .putExtra(EXTRA_MODE, mode.wire)
                .putExtra(EXTRA_SOURCE, if (source == CaptureSource.TILE) CaptureSource.TILE.wire else CaptureSource.MANUAL.wire)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** For the notification after a screenshot (D320): the pill for that screenshot, a note or a voice note. */
        fun forScreenshot(context: Context, mode: QuickMode, shotKey: String, mediaId: Long): Intent =
            intent(context, mode, CaptureSource.MANUAL).putExtra(EXTRA_ATTACH, shotKey).putExtra(EXTRA_SHOT, mediaId)
                // a pill already open is reused (onNewIntent), never cleared away with what it holds
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

/**
 * Keeps the pill's microphone, words and picture across a rotation. Nothing here goes into the system's saved state. Saving a voice
 * note runs in the app's scope, so it finishes after the pill closes. The picture's bytes are wiped when the pill goes.
 */
class QuickCaptureModel(application: Application) : AndroidViewModel(application) {
    private var notes: VoiceNotes? = null
    /** Counts the fresh starts of this pill (D325); the screen draws each one anew. */
    var generation by mutableIntStateOf(0)
        private set
    var text by mutableStateOf("")
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pictureFailed by mutableStateOf(false)
        private set
    private var pictureBytes: ByteArray? = null
    /** The screenshot a note is for (D320): its key, and its small picture for the pill. */
    var attachTo: String? = null
    var shot by mutableStateOf<ImageBitmap?>(null)
        private set
    /** The screenshot's row in the media database, or -1; its picture is read again after it was hidden. */
    var shotMediaId = -1L
    private var pictureMime = "image/jpeg"

    fun voice(context: Context, actor: String = CaptureSource.TILE.wire): VoiceNotes = notes ?: run {
        val app = context.engram
        VoiceNotes(app, app.appScope, actor, say = { o -> say(app, o) }).also { notes = it }
    }

    fun loadPicture(uri: Uri) {
        pictureFailed = false
        val app = getApplication<Application>()
        app.engram.appScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val r = app.contentResolver
                    val mime = r.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                    val bytes = r.openInputStream(uri)?.use { readLimited(it, MAX_PICTURE_BYTES) } ?: return@runCatching null
                    Triple(bytes, mime, decodePicture(bytes, PREVIEW_PX))
                }.getOrNull()
            }
            if (loaded?.third == null) { pictureFailed = true; return@launch }
            pictureBytes?.fill(0)
            pictureBytes = loaded.first; pictureMime = loaded.second; picture = loaded.third
        }
    }

    /**
     * The pill as new, for another screenshot (D325), once what it held was kept: a new microphone (the old one finishes keeping its
     * recording on its own), no words, no picture, no screenshot.
     */
    fun startFresh() {
        notes = null
        attachTo = null
        shotMediaId = -1L
        hideShot()
        clear()
        generation++
    }

    /** Takes the screenshot's picture off the pill (the screen went off, or the phone is locked); [showShot] reads it again. */
    fun hideShot() { shotGeneration++; shot = null }

    /** Read and written on the main thread only, as [shot] is: a picture read late is set only if nothing hid it meanwhile. */
    private var shotGeneration = 0

    /** The screenshot's small picture, read from the media database (the screenshots source has photo access). Nothing when it fails. */
    fun showShot() {
        val mediaId = shotMediaId
        if (mediaId < 0 || shot != null) return
        val generation = ++shotGeneration
        val app = getApplication<Application>()
        // on the main thread (viewModelScope): the check and the set below cannot interleave with [hideShot]
        viewModelScope.launch(Dispatchers.Main.immediate) {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId)
                    if (android.os.Build.VERSION.SDK_INT >= 29) app.contentResolver.loadThumbnail(uri, android.util.Size(SHOT_PX, SHOT_PX), null).asImageBitmap()
                    else app.contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_PICTURE_BYTES) }?.let { decodePicture(it, SHOT_PX) }
                }.getOrNull()
            }
            if (generation == shotGeneration) shot = bmp // not when it was hidden meanwhile
        }
    }

    /** The picture with its words (a photo you keep), or the words alone (a note), or null when there is nothing to keep. */
    fun capture(source: CaptureSource, actor: String): NewCapture? {
        val words = text.trim()
        val bytes = pictureBytes
        return when {
            bytes != null -> NewCapture(
                CaptureSource.CAMERA, ItemKind.PHOTO, words, createdAt = Capturer.now(), actor = actor,
                attachments = listOf(NewAttachment("image", pictureMime, bytes)),
            )
            words.isNotEmpty() -> NewCapture(source, ItemKind.NOTE, words, createdAt = Capturer.now(), actor = actor, attachTo = attachTo)
            else -> null
        }
    }

    fun clear() {
        text = ""; picture = null; pictureFailed = false; shot = null
        pictureBytes?.fill(0); pictureBytes = null
    }

    private fun say(context: Context, o: VoiceNotes.Outcome) {
        when (o) {
            is VoiceNotes.Outcome.Problem -> Toast.makeText(context, o.res, Toast.LENGTH_LONG).show()
            is VoiceNotes.Outcome.Saved -> when (o.capture) {
                Capturer.Outcome.Saved -> Toast.makeText(context, R.string.voice_saved, Toast.LENGTH_SHORT).show()
                Capturer.Outcome.SourceOff -> Toast.makeText(context, R.string.voice_off, Toast.LENGTH_SHORT).show()
                else -> Capturer.toast(context, o.capture)
            }
        }
    }

    override fun onCleared() { notes?.stopAndSave(); clear() }

    private companion object {
        const val MAX_PICTURE_BYTES = 16 * 1024 * 1024
        const val PREVIEW_PX = 1080
        const val SHOT_PX = 192
    }
}

/** What an open pill does with an offer after a screenshot (D325); see [QuickCaptureActivity.offerTapped]. */
enum class OfferTap { IGNORE, SAME, FRESH }
