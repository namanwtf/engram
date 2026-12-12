package io.github.namanwtf.engram.core.voice

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceRecorderTest {
    /** Gives [perRead] samples of value 7 per read, a few milliseconds apart, and remembers the buffers it filled. */
    private class Source(private val perRead: Int = 1_600) : PcmSource {
        @Volatile var started = false
        @Volatile var stopped = false
        @Volatile var reads = 0
        override fun start() { started = true }
        override fun read(buf: ShortArray): Int { Thread.sleep(2); for (i in 0 until perRead) buf[i] = 7; reads++; return perRead }
        override fun stop() { stopped = true }
    }

    private fun waitFor(cond: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!cond() && System.currentTimeMillis() < end) Thread.sleep(5); assertTrue(cond()) }

    @Test fun stopReturnsAWavOfWhatWasRecordedAndReleasesTheMicrophone() {
        val src = Source()
        val r = VoiceRecorder({ src })
        r.start()
        waitFor { src.reads >= 3 }
        val wav = assertNotNull(r.stop())
        assertTrue(src.stopped); assertFalse(r.isRecording); assertEquals(RecorderState.Idle, r.state.value)
        val pcm = Wav.decode(wav)
        assertTrue(pcm.samples.size >= 3 * 1_600 && pcm.samples.size % 1_600 == 0)
        assertTrue(pcm.samples.all { it == 7 / 32768f })
    }

    @Test fun discardKeepsNothing() {
        val src = Source()
        val r = VoiceRecorder({ src })
        r.start()
        waitFor { src.reads >= 2 }
        assertTrue(r.discard())
        assertTrue(src.stopped); assertFalse(r.isRecording)
        assertNull(r.stop(), "nothing left to save after a discard")
        assertFalse(r.discard())
    }

    /** The microphone fails mid-recording: the error is reported and what was recorded before it is kept. */
    @Test fun aFailingMicrophoneKeepsWhatWasRecorded() {
        val src = object : PcmSource {
            var reads = 0
            override fun start() {}
            override fun read(buf: ShortArray): Int { if (++reads > 3) throw IllegalStateException("mic gone"); buf.fill(5, 0, 1_600); return 1_600 }
            override fun stop() {}
        }
        val r = VoiceRecorder({ src })
        val failed = CountDownLatch(1)
        var error: Throwable? = null
        var limited = false
        r.onError = { error = it; failed.countDown() }
        r.onLimit = { limited = true }
        r.start()
        assertTrue(failed.await(5, TimeUnit.SECONDS))
        assertTrue(error is IllegalStateException); assertFalse(limited)
        val wav = assertNotNull(r.stop())
        assertEquals(3 * 1_600, Wav.sampleCount(wav))
    }

    /** The limit and a tap at the same moment: exactly one of them gets the recording, the other gets null (not a "too short" note). */
    @Test fun onlyOneStopGetsTheRecording() {
        repeat(20) {
            val r = VoiceRecorder({ Source() }, maxSamples = 1_600 * 3)
            val limit = CountDownLatch(1)
            r.onLimit = { limit.countDown() }
            r.start()
            assertTrue(limit.await(5, TimeUnit.SECONDS))
            val results = arrayOfNulls<ByteArray>(2)
            val ts = (0..1).map { i -> Thread { results[i] = r.stop() } }
            ts.forEach { it.start() }; ts.forEach { it.join() }
            assertEquals(1, results.count { it != null })
            assertEquals(1_600 * 3, Wav.sampleCount(results.first { it != null }!!))
        }
    }

    @Test fun stopsAtTheLimitAndCanRecordAgain() {
        val r = VoiceRecorder({ Source() }, maxSamples = 2_000)
        val hit = CountDownLatch(1)
        r.onLimit = { hit.countDown() }
        r.start()
        assertTrue(hit.await(5, TimeUnit.SECONDS))
        assertEquals(2_000, Wav.sampleCount(r.stop()!!))
        r.start()
        assertTrue(r.isRecording)
        assertNotNull(r.stop())
    }

    @Test fun aSourceThatCannotStartLeavesNothingRecording() {
        val r = VoiceRecorder({ object : PcmSource { override fun start() = error("in use"); override fun read(buf: ShortArray) = 0; override fun stop() = Unit } })
        assertTrue(runCatching { r.start() }.isFailure)
        assertFalse(r.isRecording)
        assertNull(r.stop())
    }
}
