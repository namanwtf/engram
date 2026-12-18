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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.app.ActivityCompat
import androidx.lifecycle.AndroidViewModel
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
 * through [intent], with a mode and where it came from and nothing else (D292).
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
        val mode = QuickMode.parse(intent.getStringExtra(EXTRA_MODE)) ?: QuickMode.NOTE
        val source = if (intent.getStringExtra(EXTRA_SOURCE) == CaptureSource.TILE.wire) CaptureSource.TILE else CaptureSource.MANUAL
        val actor = if (source == CaptureSource.TILE) CaptureSource.TILE.wire else FROM_SHORTCUT
        val voice = model.voice(this, actor)
        // the keyboard comes up only for a note; recording or picking, it would cover the page for nothing
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (mode == QuickMode.NOTE) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN,
        )
        if (savedInstanceState == null) when (mode) {
            QuickMode.NOTE -> Unit
            QuickMode.RECORD -> voice.toggle() // asks for the microphone first if it was never allowed
            QuickMode.PICTURE -> pickPicture()
        }
        setContent {
            CaptureTheme {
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
                        thumb = model.picture,
                        onThumb = ::pickPicture,
                        pictureFailed = model.pictureFailed,
                        focus = mode == QuickMode.NOTE,
                        micEnabled = !saving && model.picture == null,
                    )
                }
                MicPromptDialogs(voice, onAskPermission = ::askMicrophone, onOpenSettings = ::openAppSettings)
            }
        }
    }

    override fun onStop() {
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

        /**
         * The only way in (D292): a new explicit intent that carries the mode and where it came from, and nothing else, whatever the
         * intent that led here held.
         */
        fun intent(context: Context, mode: QuickMode, source: CaptureSource): Intent =
            Intent(context, QuickCaptureActivity::class.java)
                .putExtra(EXTRA_MODE, mode.wire)
                .putExtra(EXTRA_SOURCE, if (source == CaptureSource.TILE) CaptureSource.TILE.wire else CaptureSource.MANUAL.wire)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * Keeps the pill's microphone, words and picture across a rotation. Nothing here goes into the system's saved state. Saving a voice
 * note runs in the app's scope, so it finishes after the pill closes. The picture's bytes are wiped when the pill goes.
 */
class QuickCaptureModel(application: Application) : AndroidViewModel(application) {
    private var notes: VoiceNotes? = null
    var text by mutableStateOf("")
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pictureFailed by mutableStateOf(false)
        private set
    private var pictureBytes: ByteArray? = null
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

    /** The picture with its words (a photo you keep), or the words alone (a note), or null when there is nothing to keep. */
    fun capture(source: CaptureSource, actor: String): NewCapture? {
        val words = text.trim()
        val bytes = pictureBytes
        return when {
            bytes != null -> NewCapture(
                CaptureSource.CAMERA, ItemKind.PHOTO, words, createdAt = Capturer.now(), actor = actor,
                attachments = listOf(NewAttachment("image", pictureMime, bytes)),
            )
            words.isNotEmpty() -> NewCapture(source, ItemKind.NOTE, words, createdAt = Capturer.now(), actor = actor)
            else -> null
        }
    }

    fun clear() {
        text = ""; picture = null; pictureFailed = false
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
    }
}
