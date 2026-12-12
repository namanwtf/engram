package io.github.namanwtf.engram.core.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A complex FFT for any length (mixed radix, recursive Cooley-Tukey; prime factors fall back to a direct sum). Whisper's window is
 * 400 samples (2^4 x 5^2), which a power-of-two FFT cannot do. One instance is reused for every frame and is not thread-safe.
 */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n) { -sin(2 * PI * it / n) } // forward transform: e^{-2 pi i k / n}
    private val factors: IntArray = factor(n)
    // one scratch buffer per depth of the recursion (the length at depth d is n divided by the first d factors)
    private val tmpRe: Array<DoubleArray>
    private val tmpIm: Array<DoubleArray>

    init {
        require(n >= 1) { "length must be positive" }
        var len = n
        val lens = IntArray(factors.size)
        for (d in factors.indices) { lens[d] = len; len /= factors[d] }
        tmpRe = Array(factors.size) { DoubleArray(lens[it]) }
        tmpIm = Array(factors.size) { DoubleArray(lens[it]) }
    }

    /** X[k] = sum_t x[t] e^{-2 pi i k t / n}, written to [outRe] / [outIm] (which must not be the input arrays). */
    fun forward(inRe: DoubleArray, inIm: DoubleArray?, outRe: DoubleArray, outIm: DoubleArray) {
        require(inRe.size >= n && outRe.size >= n && outIm.size >= n && (inIm == null || inIm.size >= n))
        rec(0, n, inRe, inIm, 0, 1, outRe, outIm, 0)
    }

    private fun rec(depth: Int, len: Int, inRe: DoubleArray, inIm: DoubleArray?, inOff: Int, stride: Int, outRe: DoubleArray, outIm: DoubleArray, outOff: Int) {
        if (len == 1) { outRe[outOff] = inRe[inOff]; outIm[outOff] = inIm?.get(inOff) ?: 0.0; return }
        val p = factors[depth]
        val m = len / p
        // p interleaved sub-sequences of length m, transformed into consecutive blocks of the output
        for (r in 0 until p) rec(depth + 1, m, inRe, inIm, inOff + r * stride, stride * p, outRe, outIm, outOff + r * m)
        val tr = tmpRe[depth]; val ti = tmpIm[depth]
        val step = n / len // W_len^j = W_n^(j * step)
        for (k in 0 until m) {
            for (q in 0 until p) {
                val idx = k + q * m
                var sr = 0.0; var si = 0.0
                for (r in 0 until p) {
                    val yr = outRe[outOff + r * m + k]; val yi = outIm[outOff + r * m + k]
                    val w = ((r.toLong() * idx * step) % n).toInt()
                    val c = cosT[w]; val s = sinT[w]
                    sr += yr * c - yi * s
                    si += yr * s + yi * c
                }
                tr[idx] = sr; ti[idx] = si
            }
        }
        System.arraycopy(tr, 0, outRe, outOff, len)
        System.arraycopy(ti, 0, outIm, outOff, len)
    }

    private companion object {
        fun factor(n: Int): IntArray {
            val out = ArrayList<Int>()
            var x = n; var f = 2
            while (x > 1) {
                if (f.toLong() * f > x) { out += x; break }
                if (x % f == 0) { out += f; x /= f } else f += if (f == 2) 1 else 2
            }
            return out.toIntArray()
        }
    }
}
