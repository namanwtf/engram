package io.github.namanwtf.engram.voice

import android.content.Context
import androidx.annotation.StringRes
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.Capturer
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.voice.PcmSource
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.VoiceRecorder
import io.github.namanwtf.engram.core.voice.Wav
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The questions asked before the microphone is used for the first time. */
enum class MicPrompt {
    /** Say why, in Engram's words; on "Continue" Android asks. */
    EXPLAIN,
    /** Android will not ask again: only the app's settings can allow the microphone. */
    SETTINGS,
}

/**
 * The microphone button of the capture sheet and the quick note. A tap starts recording (after the one-time permission questions), a
 * second tap ("Stop and save") stops it, and the note is saved at once through the sealed inbox, the same door every capture uses, so it
 * works while Engram is locked. "Discard" stops it and keeps nothing. Leaving the screen stops and saves ([stopAndSave] from the
 * screen's onStop), so a recording is never lost by switching apps; cancelling the sheet is not offered while recording. The microphone is open only
 * between the two taps; there is no service and nothing records in the background. [scope] must outlive the screen (the app's scope),
 * so a save that has started is never cancelled by the screen closing.
 */
class VoiceNotes(
    private val context: Context,
    private val scope: CoroutineScope,
    private val actor: String,
    private val say: (Outcome) -> Unit,
    source: () -> PcmSource = { MicSource() },
    private val hasPermission: () -> Boolean = { MicSource.hasPermission(context) },
) {
    /** What happened, for a short message. */
    sealed interface Outcome {
        data class Saved(val capture: Capturer.Outcome) : Outcome
        data class Problem(@StringRes val res: Int) : Outcome
    }

    val recorder = VoiceRecorder(source)
    val state: StateFlow<RecorderState> get() = recorder.state

    private val _prompt = MutableStateFlow<MicPrompt?>(null)
    val prompt: StateFlow<MicPrompt?> = _prompt

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving

    @Volatile private var startedAt = 0L

    /** A few words typed next to the recording (the capture sheet's optional note). Kept as the voice note's title, in the same item. */
    @Volatile var note: String = ""

    init {
        recorder.onLimit = { scope.launch { stopAndSave() } } // ten minutes: keep what was said
        // the microphone failed mid-note: say so, and keep what was said until then
        recorder.onError = { scope.launch { tell(Outcome.Problem(R.string.voice_record_error)); stopAndSave() } }
    }

    /** The microphone button was tapped. */
    fun toggle() {
        if (recorder.isRecording) { stopAndSave(); return }
        if (_saving.value) return
        Capturer.refusal(context, CaptureSource.VOICE)?.let { tell(Outcome.Saved(it)); return } // not set up, or switched off: do not record at all
        if (!hasPermission()) { _prompt.value = MicPrompt.EXPLAIN; return }
        startNow()
    }

    private fun startNow() {
        startedAt = System.currentTimeMillis()
        try { recorder.start() } catch (_: Exception) { tell(Outcome.Problem(R.string.voice_mic_failed)) }
    }

    /** Android answered the microphone request. [permanent]: refused, and Android will not ask again. */
    fun permissionResult(granted: Boolean, permanent: Boolean) {
        _prompt.value = null
        if (granted) { startNow(); return }
        tell(Outcome.Problem(R.string.voice_mic_denied))
        if (permanent) _prompt.value = MicPrompt.SETTINGS
    }

    /** Android will not show its request: say where to allow the microphone. */
    fun needsSettings() { _prompt.value = MicPrompt.SETTINGS }

    fun dismissPrompt() { _prompt.value = null }

    /**
     * Stops the microphone and keeps what was recorded. Nothing happens when not recording, or when another stop (the ten-minute limit
     * and a tap at the same moment) already took the recording. The samples exist once, as the WAV array, which is sealed straight into
     * the inbox file and zeroed; running out of memory says so instead of ending the app.
     */
    fun stopAndSave() {
        val wav = try { recorder.stop() } catch (_: OutOfMemoryError) { tell(Outcome.Problem(R.string.voice_no_memory)); return } ?: return
        if (Wav.sampleCount(wav) < MIN_SAMPLES) { wav.fill(0); tell(Outcome.Problem(R.string.voice_too_short)); return }
        _saving.value = true
        val created = startedAt
        val title = note.trim().take(MAX_NOTE)
        note = ""
        scope.launch {
            val outcome: Outcome = withContext(Dispatchers.IO) {
                try {
                    Outcome.Saved(
                        Capturer.submit(
                            context,
                            NewCapture(
                                source = CaptureSource.VOICE, kind = ItemKind.VOICE, text = "", title = title, createdAt = created, actor = actor,
                                attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)),
                            ),
                        ),
                    )
                } catch (_: OutOfMemoryError) {
                    Outcome.Problem(R.string.voice_no_memory)
                } finally { wav.fill(0) }
            }
            _saving.value = false
            tell(outcome)
        }
    }

    /** Stops the microphone and throws the recording away (the samples are zeroed); nothing is captured. */
    fun discard() {
        if (recorder.discard()) tell(Outcome.Problem(R.string.voice_discarded))
    }

    /** Messages are shown on the main thread, whichever thread the recording ended on. */
    private fun tell(o: Outcome) { scope.launch(Dispatchers.Main) { say(o) } }

    companion object {
        /** A tap that recorded less than this (0.3 s) is taken as a slip, not a note. */
        const val MIN_SAMPLES = VoiceFormat.SAMPLE_RATE * 3 / 10
        const val MAX_NOTE = 500
    }
}
