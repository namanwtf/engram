package io.github.namanwtf.engram.core.models

/** The kinds of work that load a large model into this process. */
enum class ModelWork { SPEECH, OCR }

/**
 * One kind of heavy model work at a time in the process (decisions D81). Speech (Whisper, job 4203) and OCR (job 4204) share the
 * charging constraint, so Android may start both at once; each loads tens to hundreds of megabytes of native memory, and on a 2 GB phone
 * both together risk a native out-of-memory kill. Work of the **same** kind shares a hold: its own runner already does one thing at a
 * time (the transcription runner's monitor, the OCR runner's lock).
 *
 * Waiting is a plain monitor wait, woken when a hold ends or when [wake] is called: no timer, no polling, no wake lock. A caller whose
 * stop condition changes from outside (Android stopped its job, the memory locked, the screen went away) calls [wake] so its wait sees
 * it at once. Work the person asked for ([acquire] with `onDemand`) goes before waiting background work, and a background holder of the
 * other kind is asked to give way at its next step ([Lease.giveWay]); its job then ends without failing anything and is run again by
 * JobScheduler. On-demand holders are never asked to give way.
 *
 * An **exclusive** hold (the first opening of newly imported files, to check them) is never shared, not even with work of its own
 * kind: a check must not load a model next to the one a run already has loaded. It waits until nobody holds the models, and while
 * it waits no new background hold is given, so jobs cannot starve it (a tap still goes first, as above).
 *
 * Pure JVM, so the ordering is tested without a phone (`ModelWorkLockTest`).
 */
class ModelWorkLock {
    private val monitor = Object()
    private var holding: ModelWork? = null
    private var holders = 0
    /** Waiting on-demand callers, by kind. */
    private val waitingOnDemand = HashMap<ModelWork, Int>()
    private var exclusiveHeld = false
    private var exclusiveWaiting = 0

    inner class Lease internal constructor(val kind: ModelWork, val onDemand: Boolean, val exclusive: Boolean = false) : AutoCloseable {
        private var closed = false

        /** True when the person is waiting for work of the other kind: a background run stops at its next step and lets it in. */
        val giveWay: Boolean get() = !onDemand && synchronized(monitor) { waitingOnDemand.any { (k, n) -> k != kind && n > 0 } }

        override fun close() = synchronized(monitor) {
            if (closed) return
            closed = true
            holders--
            if (exclusive) exclusiveHeld = false
            if (holders == 0) holding = null
            monitor.notifyAll()
        }
    }

    /**
     * Waits until no work of another kind holds the models, then holds them for [kind]. Returns null, having held nothing, when
     * [shouldStop] is true (checked on entry and on every wake-up). Background callers ([onDemand] false) also wait while the person is
     * waiting for work of another kind. An [exclusive] hold is shared with nobody, whatever their kind.
     */
    fun acquire(kind: ModelWork, onDemand: Boolean, exclusive: Boolean = false, shouldStop: () -> Boolean): Lease? = synchronized(monitor) {
        if (onDemand) waitingOnDemand.merge(kind, 1, Int::plus)
        if (exclusive) exclusiveWaiting++
        try {
            while (!shouldStop()) {
                if (admits(kind, onDemand, exclusive)) {
                    holding = kind
                    holders++
                    if (exclusive) exclusiveHeld = true
                    return Lease(kind, onDemand, exclusive)
                }
                monitor.wait()
            }
            null
        } finally {
            if (exclusive) exclusiveWaiting--
            if (onDemand) waitingOnDemand.merge(kind, -1, Int::plus)
            if (onDemand || exclusive) monitor.notifyAll() // a waiter may now be admitted, or a holder no longer needs to give way
        }
    }

    /** The hold for [kind] if it is free now, else null at once (nothing waits, nothing is remembered). */
    fun tryAcquire(kind: ModelWork): Lease? = synchronized(monitor) {
        if (!admits(kind, onDemand = false, exclusive = false)) null else { holding = kind; holders++; Lease(kind, false) }
    }

    /** Wakes every waiter so it checks its stop condition again (call after changing what a `shouldStop` reads). */
    fun wake() = synchronized(monitor) { monitor.notifyAll() }

    /** Which kind holds the models now, for tests and diagnostics. */
    val holder: ModelWork? get() = synchronized(monitor) { holding }

    private fun admits(kind: ModelWork, onDemand: Boolean, exclusive: Boolean): Boolean {
        if (exclusiveHeld) return false
        if (exclusive) return holders == 0 && (onDemand || waitingOnDemand.none { (k, n) -> k != kind && n > 0 })
        // a check waits for the models to be free: no new background hold is given meanwhile (a tap still goes first)
        if (!onDemand && exclusiveWaiting > 0) return false
        val h = holding
        if (h != null && h != kind) return false
        // background work does not start (or join) while the person waits for the other kind
        if (!onDemand && waitingOnDemand.any { (k, n) -> k != kind && n > 0 }) return false
        return true
    }
}
