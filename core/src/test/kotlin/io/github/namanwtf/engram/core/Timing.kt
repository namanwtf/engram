package io.github.namanwtf.engram.core

import java.lang.management.ManagementFactory

/**
 * Timing for the speed tests. A test thread's CPU time is what the code itself costs: it does not grow when the build machine is busy
 * with other builds, as wall time does, so a bound on it fails only when the code got slower (a walk over every row, a regex that
 * backtracks). SQLite runs on the calling thread, so its work is counted. Where the JVM cannot give a thread's CPU time, wall time is used.
 */
object Timing {
    private val bean = ManagementFactory.getThreadMXBean()
    private val cpu: Boolean = bean.isCurrentThreadCpuTimeSupported && runCatching {
        if (!bean.isThreadCpuTimeEnabled) bean.isThreadCpuTimeEnabled = true
        bean.isThreadCpuTimeEnabled
    }.getOrDefault(false)

    private fun nowNs(): Long = if (cpu) bean.currentThreadCpuTime else System.nanoTime()

    /** What [block] returns, and the milliseconds it took on this thread. */
    fun <T> ms(block: () -> T): Pair<T, Double> {
        val t0 = nowNs()
        val r = block()
        return r to (nowNs() - t0) / 1e6
    }

    /** The best of up to [n] runs of [block]; it stops early once a run is within [enoughMs]. */
    fun <T> best(n: Int = 3, enoughMs: Double = 0.0, block: () -> T): Pair<T, Double> {
        var out = ms(block)
        repeat(n - 1) {
            if (out.second <= enoughMs) return out
            val next = ms(block)
            if (next.second < out.second) out = next
        }
        return out
    }

    /** The median of [times]. */
    fun median(times: List<Double>): Double = times.sorted()[times.size / 2]

    /** "CPU" or "wall", for the printed measurements. */
    val kind: String get() = if (cpu) "CPU" else "wall"
}
