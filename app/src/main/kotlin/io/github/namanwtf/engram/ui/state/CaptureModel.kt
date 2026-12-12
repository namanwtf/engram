package io.github.namanwtf.engram.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.Capturer
import io.github.namanwtf.engram.capture.readLimited
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.ui.common.decodePicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the capture sheet is showing. */
enum class CaptureMode { CHOOSE, NOTE, VOICE, PICTURE }

/**
 * The capture sheet (D102): a note, a voice note or a picture from the gallery, each with an optional note typed alongside and kept in
 * the same item. Everything goes through the sealed inbox, the door every capture uses, and "Saved" is said as soon as it is sealed.
 * Dropped at lock (the picture's bytes with it).
 */
class CaptureModel(private val c: AppController, private val scope: CoroutineScope) {
    var mode by mutableStateOf(CaptureMode.CHOOSE)
    /** The note, or the words typed alongside a recording or a picture. */
    var text by mutableStateOf("")
    var saving by mutableStateOf(false)
        private set
    /** The picture picked, as a preview; its bytes are kept until it is saved or the sheet is closed. */
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pictureFailed by mutableStateOf(false)
        private set
    private var pictureBytes: ByteArray? = null
    private var pictureMime: String = "image/jpeg"

    /** The microphone (it lives in the controller, so a recording survives a rotation and is saved even if Engram locks). */
    val voice get() = c.voiceNotes

    init {
        scope.launch { c.pickedPicture.collect { uri -> if (uri != null) { c.pickedPicture.value = null; load(uri) } } }
    }

    fun choose(m: CaptureMode) { mode = m }

    /** The words next to a recording go with it when it is saved. */
    fun setVoiceNote(t: String) { text = t; voice.note = t }

    fun reset() {
        mode = CaptureMode.CHOOSE; text = ""; voice.note = ""
        picture = null; pictureFailed = false
        pictureBytes?.fill(0); pictureBytes = null
    }

    private suspend fun load(uri: android.net.Uri) {
        mode = CaptureMode.PICTURE
        pictureFailed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val r = c.app.contentResolver
                val mime = r.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                val bytes = r.openInputStream(uri)?.use { readLimited(it, MAX_PICTURE_BYTES) } ?: return@runCatching null
                Triple(bytes, mime, decodePicture(bytes, PREVIEW_PX))
            }.getOrNull()
        }
        if (loaded?.third == null) { pictureFailed = true; return }
        pictureBytes?.fill(0)
        pictureBytes = loaded.first; pictureMime = loaded.second; picture = loaded.third
    }

    /** Saves the note, or the picture with its note. */
    fun save(onSaved: () -> Unit = {}) {
        if (saving) return
        val words = text.trim()
        val bytes = pictureBytes
        val capture = when (mode) {
            CaptureMode.NOTE -> if (words.isEmpty()) return else NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, words, createdAt = Capturer.now())
            CaptureMode.PICTURE -> if (bytes == null) return else NewCapture(
                CaptureSource.CAMERA, ItemKind.PHOTO, words, createdAt = Capturer.now(), actor = "user",
                attachments = listOf(NewAttachment("image", pictureMime, bytes)),
            )
            else -> return
        }
        saving = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { Capturer.submit(c.app, capture) }
            saving = false
            c.message(
                when (outcome) {
                    Capturer.Outcome.Saved -> R.string.msg_saved
                    Capturer.Outcome.SourceOff -> R.string.capture_picture_off
                    Capturer.Outcome.NotSetUp -> R.string.capture_not_set_up
                    is Capturer.Outcome.Failed -> R.string.msg_save_failed
                },
            )
            if (outcome == Capturer.Outcome.Saved) { reset(); onSaved() }
        }
    }

    private companion object {
        const val MAX_PICTURE_BYTES = 16 * 1024 * 1024
        const val PREVIEW_PX = 1080
    }
}
