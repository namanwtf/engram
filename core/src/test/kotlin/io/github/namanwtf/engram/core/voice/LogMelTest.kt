package io.github.namanwtf.engram.core.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FftTest {
    private fun naive(x: DoubleArray, y: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val n = x.size
        val re = DoubleArray(n); val im = DoubleArray(n)
        for (k in 0 until n) for (t in 0 until n) {
            val a = -2 * PI * k * t / n
            re[k] += x[t] * cos(a) - y[t] * sin(a)
            im[k] += x[t] * sin(a) + y[t] * cos(a)
        }
        return re to im
    }

    @Test fun matchesTheDirectSumForWhispersLengthAndOthers() {
        val rnd = Random(7)
        for (n in listOf(1, 2, 3, 7, 12, 30, 64, 400)) {
            val x = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
            val y = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
            val (er, ei) = naive(x, y)
            val re = DoubleArray(n); val im = DoubleArray(n)
            Fft(n).forward(x, y, re, im)
            for (k in 0 until n) {
                assertEquals(er[k], re[k], 1e-9, "n=$n re[$k]")
                assertEquals(ei[k], im[k], 1e-9, "n=$n im[$k]")
            }
        }
    }

    @Test fun reusingOneInstanceGivesTheSameAnswer() {
        val f = Fft(400)
        val x = DoubleArray(400) { sin(it * 0.3) }
        val a = DoubleArray(400); val b = DoubleArray(400); val c = DoubleArray(400); val d = DoubleArray(400)
        f.forward(x, null, a, b); f.forward(x, null, c, d)
        assertTrue(a.contentEquals(c) && b.contentEquals(d))
    }
}

class LogMelTest {
    private val mel = LogMel()

    @Test fun shapeIs80By3000ForAnyLength() {
        assertEquals(80 * 3000, mel.compute(FloatArray(0)).size)
        assertEquals(80 * 3000, mel.compute(FloatArray(16_000 * 45)).size) // trimmed
        assertEquals(80 * 3000, mel.compute(FloatArray(16_000 * 45), offset = 16_000 * 30).size) // the second window, padded
        assertEquals(3000, LogMel.N_FRAMES)
        assertEquals(201, mel.filters[0].size)
    }

    /** librosa's Slaney scale: linear to 1 kHz (200/3 Hz per mel), logarithmic above; 8 kHz is about 45.245 mel. */
    @Test fun slaneyMelScale() {
        assertEquals(15.0, LogMel.hzToMel(1000.0), 1e-12)
        assertEquals(1.5, LogMel.hzToMel(100.0), 1e-12)
        assertEquals(45.2456, LogMel.hzToMel(8000.0), 1e-3)
        for (hz in listOf(0.0, 440.0, 999.0, 1000.0, 3210.0, 8000.0)) assertEquals(hz, LogMel.melToHz(LogMel.hzToMel(hz)), 1e-9)
    }

    /**
     * The first rows of Whisper's own `mel_filters.npz` (librosa.filters.mel(sr=16000, n_fft=400, n_mels=80)): filter 0 is zero at
     * DC and 0.02486... at 40 Hz. Computed here from the definition as well, so a change of formula shows up.
     */
    @Test fun filterbankMatchesLibrosa() {
        val f = mel.filters
        assertEquals(0f, f[0][0])
        assertEquals(0.024862593f, f[0][1], 2e-6f)
        // by hand: edges 0, 37.24 and 74.48 Hz; bin 1 is 40 Hz, on the falling side; Slaney norm 2 / (74.48 - 0)
        val e = LogMel.melEdgesHz()
        val byHand = ((e[2] - 40.0) / (e[2] - e[1])) * (2.0 / (e[2] - e[0]))
        assertEquals(byHand.toFloat(), f[0][1], 1e-6f)
        for (row in f) { assertTrue(row.all { it >= 0f }); assertTrue(row.any { it > 0f }) }
        // each triangle peaks at the FFT bin nearest its centre frequency
        for (m in 0 until 80) {
            val peak = f[m].indices.maxBy { f[m][it] }
            val centre = e[m + 1]
            assertTrue(abs(peak * 40.0 - centre) <= 40.0, "filter $m peaks at ${peak * 40} Hz, centre $centre")
        }
    }

    @Test fun aSineLightsUpTheMelBinOfItsFrequency() {
        for (hz in listOf(300.0, 1000.0, 2500.0)) {
            val s = FloatArray(16_000 * 2) { (0.5 * sin(2 * PI * hz * it / 16_000)).toFloat() }
            val p = mel.melPower(s)
            val frame = 50 // inside the tone
            val dominant = (0 until 80).maxBy { p[it * 3000 + frame] }
            // the expected bin, from the filter edges: the triangle whose centre is nearest the tone
            val e = LogMel.melEdgesHz()
            val nearest = (0 until 80).minBy { abs(e[it + 1] - hz) }
            assertTrue(abs(dominant - nearest) <= 1, "$hz Hz: bin $dominant, expected about $nearest")
            // after the tone ends (2 s, frame 200) there is nothing
            assertEquals(0f, p[dominant * 3000 + 400])
        }
    }

    @Test fun silenceIsClampedToMinusOnePointFive() {
        val v = mel.compute(FloatArray(16_000))
        val expected = (log10(1e-10f) + 4f) / 4f
        assertEquals(-1.5f, expected, 1e-6f)
        assertTrue(v.all { abs(it - expected) < 1e-6f })
    }

    @Test fun dynamicRangeIsAtMost80Db() {
        val s = FloatArray(16_000 * 3) { if (it < 16_000) (0.8 * sin(2 * PI * 440 * it / 16_000)).toFloat() else 0f }
        val v = mel.compute(s)
        val max = v.max(); val min = v.min()
        assertEquals(2f, max - min, 1e-4f) // (top - 8 + 4) / 4 .. (top + 4) / 4
    }

    @Test fun normaliseIsLog10ClampAndScale() {
        val v = LogMel.normalize(floatArrayOf(1e-12f, 1f, 1e-5f, 100f))
        // log10: -12 -> floor 1e-10 -> -10, 0, -5, 2; top 2, floor -6: -6, 0, -5, 2; (x + 4) / 4
        assertEquals(-0.5f, v[0], 1e-6f)
        assertEquals(1f, v[1], 1e-6f)
        assertEquals(-0.25f, v[2], 1e-6f)
        assertEquals(1.5f, v[3], 1e-6f)
    }

    @Test fun reflectPaddingDoesNotRepeatTheEdge() {
        assertEquals(listOf(2, 1, 0, 1, 2, 3, 4, 3, 2), (-2..6).map { LogMel.reflect(it, 5) })
    }
}
