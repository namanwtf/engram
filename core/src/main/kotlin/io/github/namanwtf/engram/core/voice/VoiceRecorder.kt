package io.github.namanwtf.engram.core.voice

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

/** What the recorder is doing, for the indicator: elapsed time and the loudness of the last tenth of a second (0..1). */
sealed interface RecorderState {
    data object Idle : RecorderState
    data class Recording(val elapsedMs: Long, val level: Float) : RecorderState
}

/**
 * Records into memory on its own thread, up to [maxSamples] (10 minutes). The samples never touch the disk: [stop] hands them back as one
 * WAV array (built chunk by chunk, each chunk zeroed as it is copied) and the recorder keeps no copy; [discard] zeroes them.
 * When the limit is reached, [onLimit] is called on the recording thread and the recording stops; when the source or the memory fails,
 * [onError] is called instead, and what was recorded until then is still there for [stop].
 *
 * Exactly one of [stop] and [discard] gets a recording: the first call claims it, and any later or concurrent call (a tap on stop at the
 * moment the limit is reached) returns null, so it can never be taken for a recording that was too short.
 */
class VoiceRecorder(private val source: () -> PcmSource, private val maxSamples: Int = VoiceFormat.MAX_SAMPLES) {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state

    private val chunks = ArrayList<ShortArray>()
    private var total = 0
    @Volatile private var stopping = false
    @Volatile private var thread: Thread? = null
    private var mic: PcmSource? = null
    @Volatile var onLimit: (() -> Unit)? = null
    /** The microphone (or memory) failed while recording: the loop has ended, and what was recorded until then is kept for [stop]. */
    @Volatile var onError: ((Throwable) -> Unit)? = null

    val isRecording: Boolean get() = thread != null

    /** Opens the source and starts recording. Throws when the source cannot start (nothing is recording then). */
    @Synchronized fun start() {
        check(thread == null) { "already recording" }
        val src = source()
        src.start()
        mic = src
        synchronized(chunks) { chunks.forEach { it.fill(0) }; chunks.clear(); total = 0 }
        stopping = false
        _state.value = RecorderState.Recording(0, 0f)
        thread = Thread({ loop(src) }, "engram-recorder").apply { isDaemon = true; start() }
    }

    private fun loop(src: PcmSource) {
        val buf = ShortArray(VoiceFormat.SAMPLE_RATE / 10)
        var hitLimit = false
        var failure: Throwable? = null
        try {
            while (!stopping) {
                val n = src.read(buf)
                if (n <= 0) { if (n < 0) Thread.sleep(10); continue }
                var peak = 0
                var now = 0
                synchronized(chunks) {
                    if (!stopping) {
                        val take = minOf(n, maxSamples - total)
                        chunks += buf.copyOf(take); total += take
                        for (i in 0 until take) peak = maxOf(peak, abs(buf[i].toInt()))
                    }
                    now = total
                }
                if (!stopping) _state.value = RecorderState.Recording(now * 1000L / VoiceFormat.SAMPLE_RATE, peak / 32768f)
                if (now >= maxSamples) { hitLimit = true; break }
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) { // a microphone that fails, or no memory for the next chunk: keep what was recorded and say so
            failure = t
        } finally { buf.fill(0) }
        if (stopping) return
        if (failure != null) onError?.invoke(failure) else if (hitLimit) onLimit?.invoke()
    }

    /** Stops and returns what was recorded as a WAV file in memory, or null when nothing was recording (another call took it first). */
    fun stop(): ByteArray? = finish(keep = true)

    /** Stops and throws the samples away, zeroed. Returns false when nothing was recording. */
    fun discard(): Boolean = finish(keep = false) != null

    @Synchronized private fun finish(keep: Boolean): ByteArray? {
        val t = thread ?: return null
        thread = null // claimed: a second stop or discard finds nothing
        stopping = true
        if (t !== Thread.currentThread()) t.join(2_000)
        runCatching { mic?.stop() }
        mic = null
        _state.value = RecorderState.Idle
        return synchronized(chunks) {
            try {
                if (keep) Wav.encode(chunks, total) else NOTHING
            } finally {
                chunks.forEach { it.fill(0) }
                chunks.clear(); total = 0
            }
        }
    }

    private companion object { val NOTHING = ByteArray(0) }
}
