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
    /** Refused, and Android would ask again: a small card that says so and offers "Try again" (D434). */
    DENIED,
}

/**
 * The microphone button of the capture sheet and the quick note. A tap starts recording (after the one-time permission questions), a
 * second tap ("Stop and save") stops it, and the note is saved at once through the sealed inbox, the same door every capture uses, so it
 * works while Engram is locked. "Discard" stops it and keeps nothing. For a plain voice note the microphone is open only between the two
 * taps and there is no service: leaving the screen stops and saves it ([stopAndSave] from the screen's onStop), so a note is never lost by
 * switching apps, and nothing records in the background. A meeting (D451) is different: it passes [onRecordingActive], which runs it inside
 * a microphone foreground service so it keeps going with the screen off until the person stops it. [scope] must outlive the screen (the
 * app's scope), so a save that has started is never cancelled by the screen closing.
 */
class VoiceNotes(
    private val context: Context,
    private val scope: CoroutineScope,
    private val actor: String,
    private val say: (Outcome) -> Unit,
    source: () -> PcmSource = { MicSource() },
    private val hasPermission: () -> Boolean = { MicSource.hasPermission(context) },
    private val refusal: () -> Capturer.Outcome? = { Capturer.refusal(context, CaptureSource.VOICE) },
    /** What is kept: a voice note by default, or a [ItemKind.MEETING] (D451) when this records meetings. The mic consent is the same. */
    private val kind: ItemKind = ItemKind.VOICE,
    /** The length cap in samples: ten minutes for a voice note, [VoiceFormat.MEETING_MAX_SAMPLES] (30 minutes) for a meeting. */
    maxSamples: Int = VoiceFormat.MAX_SAMPLES,
    /**
     * Called with true the moment a recording starts and with false the moment it ends (by a stop, a discard, the length cap or a
     * microphone failure), on the thread that started or stopped it. A meeting wires this to a microphone foreground service
     * ([MeetingRecordingService]) so the recording keeps going with the screen off and Android does not mute the microphone or kill the
     * process in the background (D451 fix); a plain voice note leaves it at its no-op default and stays foreground-only. It is safe to
     * call the stop side more than once.
     */
    private val onRecordingActive: (Boolean) -> Unit = {},
) {
    /** What happened, for a short message. */
    sealed interface Outcome {
        data class Saved(val capture: Capturer.Outcome) : Outcome
        data class Problem(@StringRes val res: Int) : Outcome
    }

    val recorder = VoiceRecorder(source, maxSamples)
    val state: StateFlow<RecorderState> get() = recorder.state

    private val _prompt = MutableStateFlow<MicPrompt?>(null)
    val prompt: StateFlow<MicPrompt?> = _prompt

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving

    @Volatile private var startedAt = 0L

    /** The recording was started by pressing and holding (D291): letting go saves it. */
    @Volatile private var held = false

    /** Android's answer to the microphone request starts a recording only when a tap asked for it, never after a hold. */
    @Volatile private var startOnGrant = true

    /** A few words typed next to the recording (the capture sheet's optional note). Kept as the voice note's title, in the same item. */
    @Volatile var note: String = ""

    /** The screenshot this voice note is for (the notification after a screenshot, D320): it joins that screenshot's item. */
    @Volatile var attachTo: String? = null

    init {
        recorder.onLimit = { scope.launch { stopAndSave() } } // ten minutes: keep what was said
        // the microphone failed mid-note: say so, and keep what was said until then
        recorder.onError = { scope.launch { tell(Outcome.Problem(R.string.voice_record_error)); stopAndSave() } }
    }

    /** The microphone button was tapped: the accessible way, and the one TalkBack uses (D291). */
    fun toggle() {
        if (recorder.isRecording) { stopAndSave(); return }
        if (_saving.value) return
        refusal()?.let { tell(Outcome.Saved(it)); return } // not set up, or switched off: do not record at all
        if (!hasPermission()) { startOnGrant = true; _prompt.value = MicPrompt.EXPLAIN; return }
        startNow(byHold = false)
    }

    /**
     * The microphone (or the "+" button) was pressed and held (D291): it records from now until [holdEnd]. Without the microphone
     * permission nothing records and nothing waits for the finger: Engram says why it asks, Android asks, and the next hold records
     * (a question in the middle of a hold would end it, and a grant must not start a recording the person is no longer holding).
     * Returns whether it is recording now.
     */
    fun holdStart(): Boolean {
        if (recorder.isRecording || _saving.value) return false
        refusal()?.let { tell(Outcome.Saved(it)); return false }
        if (!hasPermission()) { startOnGrant = false; _prompt.value = MicPrompt.EXPLAIN; return false }
        startNow(byHold = true)
        return recorder.isRecording
    }

    /** The finger came off (or slid away): a recording started by [holdStart] is stopped and saved. A tapped recording goes on. */
    fun holdEnd() {
        if (held) stopAndSave()
    }

    /** Whether the recording going on was started by a hold. */
    val isHeld: Boolean get() = held && recorder.isRecording

    private fun startNow(byHold: Boolean) {
        startedAt = System.currentTimeMillis()
        held = byHold
        try { recorder.start(); onRecordingActive(true) } catch (_: Exception) { held = false; tell(Outcome.Problem(R.string.voice_mic_failed)) }
    }

    /** Android answered the microphone request. [permanent]: refused, and Android will not ask again. */
    fun permissionResult(granted: Boolean, permanent: Boolean) {
        _prompt.value = null
        if (granted) {
            if (startOnGrant) startNow(byHold = false) else tell(Outcome.Problem(R.string.voice_hold_again))
            startOnGrant = true
            return
        }
        startOnGrant = true
        // a card, not only a message (D434): "Try again" asks Android once more, or says where to allow it when Android will not
        _prompt.value = if (permanent) MicPrompt.SETTINGS else MicPrompt.DENIED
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
        held = false
        val wav = try { recorder.stop() } catch (_: OutOfMemoryError) { onRecordingActive(false); tell(Outcome.Problem(R.string.voice_no_memory)); return }
        onRecordingActive(false) // the microphone is closed: let go of the foreground service (a no-op for a plain voice note)
        if (wav == null) return // another stop or the length cap took the recording first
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
                                source = CaptureSource.VOICE, kind = kind, text = "", title = title, createdAt = created, actor = actor,
                                attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)), attachTo = attachTo,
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
        held = false
        val was = recorder.discard()
        onRecordingActive(false)
        if (was) tell(Outcome.Problem(R.string.voice_discarded))
    }

    /** Messages are shown on the main thread, whichever thread the recording ended on. */
    private fun tell(o: Outcome) { scope.launch(Dispatchers.Main) { say(o) } }

    companion object {
        /** A tap that recorded less than this (0.3 s) is taken as a slip, not a note. */
        const val MIN_SAMPLES = VoiceFormat.SAMPLE_RATE * 3 / 10
        const val MAX_NOTE = 500
    }
}
