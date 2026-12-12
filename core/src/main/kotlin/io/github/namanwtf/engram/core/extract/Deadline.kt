package io.github.namanwtf.engram.core.extract

import java.util.concurrent.atomic.AtomicInteger

/** Thrown from inside a regex run when the extraction ran out of time. Carries no stack trace: it is control flow. */
internal class DeadlineExceeded : RuntimeException("extraction deadline exceeded", null, false, false)

/**
 * A time budget for one extraction. The regexes are written to be linear, but a text can always find a shape nobody
 * thought of; so every regex runs over a [Guarded] view of the text whose `charAt` throws [DeadlineExceeded] once the
 * budget is spent. [RuleExtractor] catches that and returns whatever it had collected.
 *
 * The deadline is per thread, so concurrent extractions do not share a clock.
 */
internal object Deadline {
    /** Milliseconds one extraction may take. Tests lower it; nothing else should. */
    @Volatile
    internal var budgetMs: Long = 300

    /** How many extractions ran out of time since start; tests assert it does not move for ordinary shapes. */
    internal val tripped = AtomicInteger()

    private val limit = ThreadLocal<Long?>()

    /** Runs [block] under a fresh deadline unless one is already running on this thread (nested use keeps the outer one). */
    inline fun <T> scope(block: () -> T): T {
        val outer = begin()
        try {
            return block()
        } finally {
            if (outer) end()
        }
    }

    /** Starts the clock; false when it was already running. */
    fun begin(): Boolean {
        if (limit.get() != null) return false
        limit.set(System.nanoTime() + budgetMs * 1_000_000L)
        return true
    }

    fun end() = limit.remove()

    fun recordTrip() {
        tripped.incrementAndGet()
    }

    /** Throws when the budget is spent; cheap enough to call between rule stages. */
    fun check() {
        val l = limit.get() ?: return
        if (System.nanoTime() - l > 0) throw DeadlineExceeded()
    }

    /** [s] itself when no deadline runs on this thread, else a view of it that enforces the deadline. */
    fun guard(s: CharSequence): CharSequence {
        val l = limit.get() ?: return s
        if (System.nanoTime() - l > 0) throw DeadlineExceeded()
        return Guarded(s, l)
    }

    private class Guarded(private val s: CharSequence, private val limit: Long) : CharSequence {
        private var calls = 0
        override val length: Int get() = s.length
        override fun get(index: Int): Char {
            if ((++calls and 0x3FF) == 0 && System.nanoTime() - limit > 0) throw DeadlineExceeded()
            return s[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = s.subSequence(startIndex, endIndex)
        override fun toString(): String = s.toString()
    }
}

/** The text as a regex input: deadline enforced. Use on every string that came from the user's text. */
internal fun g(s: CharSequence): CharSequence = Deadline.guard(s)
