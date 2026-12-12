package io.github.namanwtf.engram.core.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/**
 * Whisper's input: the log-mel spectrogram of one 30-second window, exactly as `whisper.audio.log_mel_spectrogram` computes it.
 *
 * - the window is padded with zeros or cut to 480,000 samples (30 s at 16 kHz);
 * - STFT: periodic Hann window of 400, hop 160, centred frames with reflect padding of 200 on each side, the last frame dropped
 *   (3,000 frames), power = |X|^2;
 * - 80 mel filters as librosa builds them by default (Slaney mel scale, Slaney area normalisation, 0 to 8 kHz);
 * - log10 of max(power, 1e-10), floored at (maximum - 8), then (x + 4) / 4.
 *
 * The output is row-major `[mel][frame]` (80 x 3000 floats), the layout of the model input `input_features` [1, 80, 3000].
 */
class LogMel(val nMels: Int = N_MELS) {
    /** [nMels] x [N_FREQS] filter weights. */
    val filters: Array<FloatArray> = melFilters(SAMPLE_RATE, N_FFT, nMels)
    private val firstBin = IntArray(nMels) { m -> filters[m].indexOfFirst { it != 0f }.coerceAtLeast(0) }
    private val lastBin = IntArray(nMels) { m -> filters[m].indexOfLast { it != 0f } }
    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2 * PI * it / N_FFT) } // torch.hann_window(400), periodic
    private val fft = Fft(N_FFT)

    /** Mel power (before the log) of the 30-second window that starts at [offset]: [nMels] x [N_FRAMES]. Only [length] samples are taken; the rest is silence. */
    fun melPower(samples: FloatArray, offset: Int = 0, length: Int = N_SAMPLES): FloatArray {
        val len = minOf(samples.size - offset, length).coerceIn(0, N_SAMPLES)
        val audio = FloatArray(N_SAMPLES) // pad_or_trim
        System.arraycopy(samples, offset.coerceAtMost(samples.size), audio, 0, len)
        val out = FloatArray(nMels * N_FRAMES)
        val re = DoubleArray(N_FFT); val outRe = DoubleArray(N_FFT); val outIm = DoubleArray(N_FFT)
        val power = DoubleArray(N_FREQS)
        val pad = N_FFT / 2
        for (t in 0 until N_FRAMES) {
            val start = t * HOP - pad
            for (i in 0 until N_FFT) re[i] = audio[reflect(start + i, N_SAMPLES)] * window[i]
            fft.forward(re, null, outRe, outIm)
            for (k in 0 until N_FREQS) power[k] = outRe[k] * outRe[k] + outIm[k] * outIm[k]
            for (m in 0 until nMels) {
                var s = 0.0
                val f = filters[m]
                for (k in firstBin[m]..lastBin[m]) s += f[k] * power[k]
                out[m * N_FRAMES + t] = s.toFloat()
            }
        }
        return out
    }

    /** The model input for the window that starts at [offset] (at most [length] samples of it, padded with silence to 30 seconds). */
    fun compute(samples: FloatArray, offset: Int = 0, length: Int = N_SAMPLES): FloatArray = normalize(melPower(samples, offset, length))

    companion object {
        const val SAMPLE_RATE = 16_000
        const val N_FFT = 400
        const val HOP = 160
        const val N_MELS = 80
        const val CHUNK_SECONDS = 30
        const val N_SAMPLES = SAMPLE_RATE * CHUNK_SECONDS
        const val N_FRAMES = N_SAMPLES / HOP
        const val N_FREQS = N_FFT / 2 + 1

        /** In place: log10 with a floor of 1e-10, then at most 8 below the maximum (80 dB), then (x + 4) / 4. */
        fun normalize(power: FloatArray): FloatArray {
            var top = Float.NEGATIVE_INFINITY
            for (i in power.indices) { val v = log10(max(power[i], 1e-10f)); power[i] = v; if (v > top) top = v }
            val floor = top - 8f
            for (i in power.indices) power[i] = (max(power[i], floor) + 4f) / 4f
            return power
        }

        /** numpy/torch "reflect": the edge sample is not repeated. */
        internal fun reflect(i: Int, n: Int): Int {
            var x = i
            if (n == 1) return 0
            while (x < 0 || x >= n) { if (x < 0) x = -x; if (x >= n) x = 2 * (n - 1) - x }
            return x
        }

        // ---- librosa.filters.mel(sr, n_fft, n_mels), htk = False, norm = "slaney" ------------------------------------------

        private const val F_SP = 200.0 / 3
        private const val MIN_LOG_HZ = 1000.0
        private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
        private val LOG_STEP = ln(6.4) / 27.0

        fun hzToMel(hz: Double): Double = if (hz >= MIN_LOG_HZ) MIN_LOG_MEL + ln(hz / MIN_LOG_HZ) / LOG_STEP else hz / F_SP

        fun melToHz(mel: Double): Double = if (mel >= MIN_LOG_MEL) MIN_LOG_HZ * exp(LOG_STEP * (mel - MIN_LOG_MEL)) else F_SP * mel

        /** The n_mels + 2 edge frequencies of the triangles: filter m rises from edge m to its centre, edge m + 1, and falls to edge m + 2. */
        fun melEdgesHz(sr: Int = SAMPLE_RATE, nMels: Int = N_MELS): DoubleArray {
            val lo = hzToMel(0.0); val hi = hzToMel(sr / 2.0)
            return DoubleArray(nMels + 2) { melToHz(lo + (hi - lo) * it / (nMels + 1)) }
        }

        fun melFilters(sr: Int, nFft: Int, nMels: Int): Array<FloatArray> {
            val nFreqs = nFft / 2 + 1
            val fftFreqs = DoubleArray(nFreqs) { it * sr.toDouble() / nFft }
            val edges = melEdgesHz(sr, nMels)
            return Array(nMels) { m ->
                val enorm = 2.0 / (edges[m + 2] - edges[m])
                FloatArray(nFreqs) { k ->
                    val lower = (fftFreqs[k] - edges[m]) / (edges[m + 1] - edges[m])
                    val upper = (edges[m + 2] - fftFreqs[k]) / (edges[m + 2] - edges[m + 1])
                    (max(0.0, minOf(lower, upper)) * enorm).toFloat()
                }
            }
        }
    }
}
