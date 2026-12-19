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
import io.github.namanwtf.engram.core.voice.SpeechFit
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.WhisperConfig
import io.github.namanwtf.engram.core.voice.Wav
import io.github.namanwtf.engram.voice.BytesDataSource
import io.github.namanwtf.engram.voice.MicSource
import io.github.namanwtf.engram.core.voice.PcmSource
import io.github.namanwtf.engram.voice.Speech
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.voice.VoiceTranscription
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
 * test of it is skipped when the emulator cannot grant or open it. The real Whisper files are run at the end ([RealModels]: only by the
 * Models workflow).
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
        if (Speech.status(app) is SpeechStatus.NoModel) {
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

    // ---- the real Whisper files (run only by the Models workflow, RealModels) ------------------------------------------------------

    @RealModels @Test fun realTinyTranscribesTheFixtureSounds() = transcribeFixturesWith(SpeechModels.tiny)

    @RealModels @Test fun realBaseTranscribesTheFixtureSounds() = transcribeFixturesWith(SpeechModels.base)

    /**
     * Imports [cfg]'s real files through Engram's import, checks that they belong together (D83), then captures each fixture sound as a
     * voice note and transcribes it through the app's own path ("Transcribe now"). The sounds are synthetic, not speech, so the text is
     * logged, not checked: this shows that the files open, fit and run to the end on the emulator, and how long and how much memory it
     * takes, not how well Whisper hears Hindi.
     */
    private fun transcribeFixturesWith(cfg: WhisperConfig) {
        val ids = (SpeechModels.REQUIRED_ROLES + SpeechModels.ROLE_GENERATION_CONFIG).map { SpeechModels.fileId(cfg.modelId, it) }
        RealModelFiles.assumeSupplied(ids)
        val ram = app.models.device().totalRamMb
        assumeTrue("${cfg.modelId} needs ${cfg.minRamMb} MB of RAM; this emulator has $ram MB", ram >= cfg.minRamMb)
        RealModelFiles.log("${cfg.modelId} before import: ${RealModelFiles.memory()}")
        ids.forEach { RealModelFiles.install(app.models, it) }
        assertTrue(app.models.speechState(cfg) is SpeechModelState.Ready)
        val t0 = System.nanoTime()
        VoiceTranscription.probeNew(app, onDemand = true)
        RealModelFiles.log("${cfg.modelId} opened and checked in ${(System.nanoTime() - t0) / 1_000_000} ms: ${app.models.speechFit(cfg)}; ${RealModelFiles.memory()}")
        assertEquals(SpeechFit.Fits, app.models.speechFit(cfg))
        assertEquals(cfg.modelId, (Speech.status(app) as SpeechStatus.Ready).config.modelId)

        val sounds = RealModelFiles.fixtures.getJSONArray("sounds")
        val names = (0 until sounds.length()).map { sounds.getJSONObject(it).getString("name") }
        val now = System.currentTimeMillis()
        names.forEachIndexed { i, name ->
            app.vault.enqueue(NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = now + i, actor = "test",
                attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, RealModelFiles.fixture(name)))))
        }
        app.vault.unlock()
        app.vault.drain()
        val store = app.vault.session!!.store
        val notes = store.items(10).filter { it.kind == ItemKind.VOICE }.sortedBy { it.createdAt }
        assertEquals(names.size, notes.size)
        notes.zip(names).forEach { (item, name) ->
            val t = System.nanoTime()
            val outcome = app.voice.transcribe(item.id)
            val ms = (System.nanoTime() - t) / 1_000_000
            val info = store.transcriptOf(item.id)
            RealModelFiles.log("${cfg.modelId} $name: $outcome in $ms ms, language ${info?.language}, confidence ${info?.confidence}, " +
                "text \"${store.getItem(item.id)?.text}\"; ${RealModelFiles.memory()}")
            assertEquals(name, TranscribeOutcome.DONE, outcome)
            assertEquals(cfg.modelId, info?.modelId)
        }
    }
}
