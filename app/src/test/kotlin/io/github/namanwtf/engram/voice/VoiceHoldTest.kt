package io.github.namanwtf.engram.voice

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.Capturer
import io.github.namanwtf.engram.core.voice.PcmSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Press and hold to record (D291): a hold records while held and letting go stops it; a tap still records until tapped again (the
 * accessible way); without the microphone permission a hold records nothing, Engram explains first, and a grant does not start a
 * recording nobody is holding any more.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VoiceHoldTest {
    /** A microphone that hears nothing: what it records is too short to keep, so nothing is ever saved here. */
    private class Silence : PcmSource {
        override fun start() = Unit
        override fun read(buf: ShortArray): Int { Thread.sleep(5); return 0 }
        override fun stop() = Unit
    }

    private val said = mutableListOf<VoiceNotes.Outcome>()
    private var allowed = true
    private var refused: Capturer.Outcome? = null

    private val active = mutableListOf<Boolean>()

    private fun notes() = VoiceNotes(
        ApplicationProvider.getApplicationContext(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), "user",
        say = { said += it }, source = { Silence() }, hasPermission = { allowed }, refusal = { refused },
        onRecordingActive = { active += it },
    )

    private fun messages(): List<Int> { shadowOf(Looper.getMainLooper()).idle(); return said.filterIsInstance<VoiceNotes.Outcome.Problem>().map { it.res } }

    @Test fun aHoldRecordsWhileHeldAndLettingGoStops() {
        val v = notes()
        assertTrue(v.holdStart())
        assertTrue(v.recorder.isRecording)
        assertTrue(v.isHeld)
        v.holdEnd()
        assertFalse(v.recorder.isRecording)
        assertFalse(v.isHeld)
        assertEquals(listOf(R.string.voice_too_short), messages(), "silence is too short to keep: nothing saved")
    }

    @Test fun aTappedRecordingGoesOnWhenAFingerComesOff() {
        val v = notes()
        v.toggle()
        assertTrue(v.recorder.isRecording)
        assertFalse(v.isHeld)
        v.holdEnd()
        assertTrue(v.recorder.isRecording, "only a hold ends with the finger")
        assertFalse(v.holdStart(), "a hold while recording starts nothing")
        v.toggle()
        assertFalse(v.recorder.isRecording)
    }

    @Test fun withoutTheMicrophoneAHoldExplainsFirstAndAGrantDoesNotStartIt() {
        allowed = false
        val v = notes()
        assertFalse(v.holdStart())
        assertFalse(v.recorder.isRecording)
        assertEquals(MicPrompt.EXPLAIN, v.prompt.value)
        v.holdEnd() // the finger comes off while Engram explains
        allowed = true
        v.permissionResult(granted = true, permanent = false)
        assertNull(v.prompt.value)
        assertFalse(v.recorder.isRecording, "nobody is holding any more")
        assertEquals(listOf(R.string.voice_hold_again), messages())
        assertTrue(v.holdStart(), "the next hold records")
        v.discard()
    }

    @Test fun withoutTheMicrophoneATapStartsOnceAllowed() {
        allowed = false
        val v = notes()
        v.toggle()
        assertEquals(MicPrompt.EXPLAIN, v.prompt.value)
        allowed = true
        v.permissionResult(granted = true, permanent = false)
        assertTrue(v.recorder.isRecording, "a tap asked for it")
        assertFalse(v.isHeld)
        v.discard()
    }

    @Test fun recordingActiveTurnsOnAtStartAndOffAtStopAndDiscard() {
        val v = notes()
        v.toggle()
        assertTrue(v.recorder.isRecording)
        assertEquals(listOf(true), active, "on the moment recording starts")
        v.toggle() // stop and save (silence is dropped as too short, but the recording still ended)
        assertFalse(v.recorder.isRecording)
        assertEquals(listOf(true, false), active, "off the moment it stops")
        v.toggle()
        v.discard()
        assertFalse(v.recorder.isRecording)
        assertEquals(listOf(true, false, true, false), active, "a discard turns it off too")
    }

    @Test fun recordingActiveStaysOffWhenTheMicrophoneCannotStart() {
        val v = VoiceNotes(
            ApplicationProvider.getApplicationContext(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), "user",
            say = { said += it }, source = { object : PcmSource {
                override fun start() = error("no microphone")
                override fun read(buf: ShortArray) = -1
                override fun stop() = Unit
            } }, hasPermission = { true }, refusal = { null }, onRecordingActive = { active += it },
        )
        v.toggle()
        assertFalse(v.recorder.isRecording)
        assertEquals(emptyList(), active, "a failed start never claimed the foreground service")
        assertEquals(listOf(R.string.voice_mic_failed), messages())
    }

    @Test fun aSourceSwitchedOffRecordsNothing() {
        refused = Capturer.Outcome.SourceOff
        val v = notes()
        assertFalse(v.holdStart())
        assertFalse(v.recorder.isRecording)
        assertNull(v.prompt.value)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf<VoiceNotes.Outcome>(VoiceNotes.Outcome.Saved(Capturer.Outcome.SourceOff)), said)
    }

    @Test fun aRefusalIsACardWithTryAgainAndARefusalForGoodSaysWhereToAllowIt() {
        allowed = false
        val v = notes()
        v.toggle()
        assertEquals(MicPrompt.EXPLAIN, v.prompt.value)
        v.permissionResult(granted = false, permanent = false)
        assertEquals(MicPrompt.DENIED, v.prompt.value, "a card that offers Try again (D434)")
        assertEquals(emptyList(), messages(), "the card says it: no message as well")
        v.permissionResult(granted = false, permanent = true)
        assertEquals(MicPrompt.SETTINGS, v.prompt.value)
        allowed = true
        v.permissionResult(granted = true, permanent = false)
        assertNull(v.prompt.value)
        assertTrue(v.recorder.isRecording, "allowed after Try again: the tap records")
        v.discard()
    }
}
