package io.github.namanwtf.engram

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import io.github.namanwtf.engram.voice.BytesDataSource
import io.github.namanwtf.engram.voice.MicSource
import io.github.namanwtf.engram.core.voice.PcmSource
import io.github.namanwtf.engram.voice.Speech
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.core.voice.TranscribeOutcome
import io.github.namanwtf.engram.core.voice.VoiceRecorder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Voice notes on a device: a recording from an injected silent source reaches the sealed inbox while locked, is filed with its audio
 * when unlocked, plays from memory, and waits for a transcript when no model is imported. The real microphone is tried too, and the
 * test of it is skipped when the emulator cannot grant or open it.
 */
@RunWith(AndroidJUnit4::class)
class VoiceInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp

    @Before fun setUp() { app.vault.destroy(); app.vault.create(); app.vault.lock() }
    @After fun tearDown() { app.vault.destroy() }

    /** Silence, a tenth of a second per read, as a stand-in for the microphone. */
    private class SilentSource : PcmSource {
        var started = false; var stopped = false
        override fun start() { started = true }
        override fun read(buf: ShortArray): Int { Thread.sleep(100); buf.fill(0); return buf.size }
        override fun stop() { stopped = true }
    }

    /** The recording as a WAV array. */
    private fun record(source: PcmSource, ms: Long): ByteArray {
        val r = VoiceRecorder({ source })
        r.start()
        Thread.sleep(ms)
        return r.stop()!!
    }

    @Test fun aSilentRecordingIsSealedWhileLockedThenFiledWithItsAudio() {
        val src = SilentSource()
        val wav = record(src, 1_200)
        assertTrue(src.started && src.stopped)
        assertTrue("recorded ${Wav.sampleCount(wav)} samples", Wav.sampleCount(wav) in 8_000..40_000)
        app.vault.enqueue(NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = System.currentTimeMillis(), actor = "test",
            attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav))))
        assertEquals(1, app.vault.pendingInbox.value)
        val env = File(ctx.filesDir, "inbox").listFiles { f -> f.name.endsWith(".env") }!!.single()
        assertFalse("the inbox file must not be a plain WAV", String(env.readBytes(), Charsets.ISO_8859_1).contains("WAVEfmt"))

        app.vault.unlock()
        app.vault.drain()
        val store = app.vault.session!!.store
        val item = store.items(10).single { it.kind == ItemKind.VOICE }
        val att = item.attachments.single()
        assertEquals("audio/wav", att.mime)
        assertArrayEquals(wav, store.readAttachment(att.id))
        assertEquals("pending", store.jobState(item.id, "transcribe"))
        // no audio file in the clear anywhere in the app's storage
        val plain = ctx.filesDir.walkTopDown().filter { it.isFile }.any { f -> f.length() > 44 && String(f.readBytes().copyOf(16), Charsets.ISO_8859_1).startsWith("RIFF") }
        assertFalse(plain)

        // without an imported model nothing is transcribed, and nothing breaks
        if (Speech.status(ctx) is SpeechStatus.NoModel) {
            assertEquals(TranscribeOutcome.NO_MODEL, app.voice.transcribe(item.id))
            assertEquals("pending", store.jobState(item.id, "transcribe"))
        }

        // it plays from memory
        val player = MediaPlayer()
        try {
            player.setDataSource(BytesDataSource(store.readAttachment(att.id)!!))
            player.prepare()
            assertTrue("duration ${player.duration}", player.duration in 400..2_500)
        } finally { player.release() }

        store.forgetter.forgetItem(item.id)
        assertTrue(File(ctx.filesDir, "blobs").listFiles().orEmpty().isEmpty())
    }

    @Test fun theRecordingStopsAtTheLimit() {
        val r = VoiceRecorder({ SilentSource() }, maxSamples = VoiceFormat.SAMPLE_RATE / 2)
        var hit = false
        r.onLimit = { hit = true }
        r.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (!hit && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue(hit)
        assertEquals(VoiceFormat.SAMPLE_RATE / 2, Wav.sampleCount(r.stop()!!))
    }

    @Test fun theRealMicrophoneRecordsWhenItCanBeOpened() {
        if (Build.VERSION.SDK_INT >= 28) inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.RECORD_AUDIO)
        else inst.uiAutomation.executeShellCommand("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}").close()
        assumeTrue("microphone permission could not be granted", MicSource.hasPermission(ctx))
        assumeTrue("no microphone", ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE))
        val mic = MicSource()
        val opened = runCatching { mic.start() }.isSuccess
        if (opened) mic.stop()
        assumeTrue("the emulator's microphone could not be opened", opened)
        val wav = record(MicSource(), 600)
        assertTrue("recorded ${Wav.sampleCount(wav)} samples", Wav.sampleCount(wav) > 1_600)
    }
}
