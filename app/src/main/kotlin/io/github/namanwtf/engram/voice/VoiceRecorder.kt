package io.github.namanwtf.engram.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.voice.VoiceFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/** Where samples come from: the microphone on a phone, a scripted source in tests. 16 kHz mono 16-bit. */
interface PcmSource {
    /** Throws when the microphone cannot be opened (no permission, in use by a call). */
    fun start()
    /** Blocks until some samples are read; returns how many (0 or less: nothing this time). */
    fun read(buf: ShortArray): Int
    fun stop()
}

/** The microphone, through AudioRecord. Opened only while recording and released at once after. */
class MicSource : PcmSource {
    private var rec: AudioRecord? = null

    @SuppressLint("MissingPermission") // checked by the caller (VoiceNotes.start) right before; a refusal throws here and is reported
    override fun start() {
        val min = AudioRecord.getMinBufferSize(VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "this microphone cannot record 16 kHz mono" }
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, VoiceFormat.SAMPLE_RATE / 5 * 2))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("the microphone could not be opened") }
        r.startRecording()
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); error("the microphone is in use") }
        rec = r
    }

    override fun read(buf: ShortArray): Int = rec?.read(buf, 0, buf.size) ?: -1

    override fun stop() {
        rec?.let { runCatching { it.stop() }; it.release() }
        rec = null
    }

    companion object {
        fun hasPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}

/** What the recorder is doing, for the indicator: elapsed time and the loudness of the last tenth of a second (0..1). */
sealed interface RecorderState {
    data object Idle : RecorderState
    data class Recording(val elapsedMs: Long, val level: Float) : RecorderState
}

/**
 * Records into memory on its own thread, up to [maxSamples] (10 minutes). The samples never touch the disk: [stop] hands them back as one
 * array and the recorder keeps no copy. When the limit is reached, [onLimit] is called on the recording thread and the recording stops.
 */
class VoiceRecorder(private val source: () -> PcmSource, private val maxSamples: Int = VoiceFormat.MAX_SAMPLES) {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state

    private val chunks = ArrayList<ShortArray>()
    private var total = 0
    @Volatile private var stopping = false
    private var thread: Thread? = null
    private var mic: PcmSource? = null
    @Volatile var onLimit: (() -> Unit)? = null

    val isRecording: Boolean get() = thread != null

    /** Opens the source and starts recording. Throws when the source cannot start (nothing is recording then). */
    @Synchronized fun start() {
        check(thread == null) { "already recording" }
        val src = source()
        src.start()
        mic = src
        chunks.clear(); total = 0; stopping = false
        _state.value = RecorderState.Recording(0, 0f)
        thread = Thread({ loop(src) }, "engram-recorder").apply { isDaemon = true; start() }
    }

    private fun loop(src: PcmSource) {
        val buf = ShortArray(VoiceFormat.SAMPLE_RATE / 10)
        var hitLimit = false
        while (!stopping) {
            val n = src.read(buf)
            if (n <= 0) { if (n < 0) Thread.sleep(10); continue }
            val take = minOf(n, maxSamples - total)
            synchronized(chunks) { chunks += buf.copyOf(take); total += take }
            var peak = 0
            for (i in 0 until take) peak = maxOf(peak, abs(buf[i].toInt()))
            _state.value = RecorderState.Recording(total * 1000L / VoiceFormat.SAMPLE_RATE, peak / 32768f)
            if (total >= maxSamples) { hitLimit = true; break }
        }
        buf.fill(0)
        if (hitLimit) onLimit?.invoke()
    }

    /** Stops and returns what was recorded (possibly nothing). Safe to call when not recording (returns an empty array). */
    fun stop(): ShortArray {
        val t: Thread
        synchronized(this) {
            t = thread ?: return ShortArray(0)
            stopping = true
        }
        if (t !== Thread.currentThread()) t.join(2_000)
        synchronized(this) {
            runCatching { mic?.stop() }
            mic = null
            thread = null
            _state.value = RecorderState.Idle
            return synchronized(chunks) {
                val out = ShortArray(total)
                var pos = 0
                for (c in chunks) { System.arraycopy(c, 0, out, pos, c.size); pos += c.size; c.fill(0) }
                chunks.clear(); total = 0
                out
            }
        }
    }
}
