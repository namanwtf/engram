package io.github.namanwtf.engram.ocr

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.link.AtomReader
import io.github.namanwtf.engram.core.models.ModelWork
import io.github.namanwtf.engram.core.ocr.ModelProbe
import io.github.namanwtf.engram.core.ocr.OcrBatch
import io.github.namanwtf.engram.core.ocr.OcrItem
import io.github.namanwtf.engram.core.ocr.OcrLanguages
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.vault.Session
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.runBlocking

/**
 * Reads the text in an item's pictures and files it through the store's update path (`MemoryStore.setImageText`). Never during a
 * capture: on demand from the item screen, or from [OcrJobService] while the phone charges. Needs the open memory (the pictures are
 * encrypted and the text is written to the encrypted database), so it stops as soon as Engram locks.
 *
 * The store's lock is held only to read a picture and to write the result, never while the networks run, so the screens stay usable.
 * One reading at a time (the models take tens of megabytes); the engine is kept open while a batch runs and closed after. Every run
 * first takes the shared model lock ([ModelPacks.work], D81), so OCR never loads its models while speech has Whisper loaded.
 */
object OcrRunner {
    private val lock = ReentrantLock()
    private var engine: OcrEngine? = null
    private var engineKey: String? = null
    @Volatile private var batchRunning = false

    /** The scripts to read: the phone's language and the "also read Hindi" setting. */
    fun scripts(context: Context): List<OcrScript> {
        val lang = context.resources.configuration.locales[0]?.language.orEmpty()
        return OcrLanguages.scripts(lang, context.engram.prefs.ocrAlsoHindi)
    }

    fun availability(context: Context): ModelPacks.OcrAvailability = context.engram.models.ocr(scripts(context))

    /**
     * Reads every picture of [itemId] now. Blocking: call it off the main thread. A too-large picture is not counted against the job.
     * Waits while speech holds the models (a background transcription is asked to stop at its next step); Locked if the memory locks
     * or [shouldStop] says so meanwhile.
     */
    fun readItem(app: EngramApp, itemId: String, shouldStop: () -> Boolean = { false }): OcrOutcome {
        val lease = app.models.work.acquire(ModelWork.OCR, onDemand = true) { shouldStop() || app.vault.session == null } ?: return OcrOutcome.Locked
        return lease.use {
            val outcome = lock.withLock { readLocked(app, itemId, shouldStop) }
            if (!batchRunning) closeEngine()
            outcome
        }
    }

    /** How a charging run ended: its summary (null when locked), and whether it stopped to let a transcription the person asked for in. */
    data class Run(val summary: OcrBatch.Summary?, val gaveWay: Boolean)

    /**
     * Works through the queued OCR jobs until none is left, the memory locks, or [shouldStop] says so ([OcrBatch] decides what each
     * outcome does to its job). The models are loaded once for the run; when they cannot be, the run ends and every job stays queued.
     */
    fun runPending(app: EngramApp, onDemand: Boolean = false, shouldStop: () -> Boolean): Run {
        val s = app.vault.session ?: return Run(null, false)
        // speech has its models loaded: wait for it (no polling: woken when it is done, or when this job is stopped or the memory locks).
        // "Read now" for the screenshots that wait ([onDemand]) asks a background transcription to give way, like "Read text now".
        val lease = app.models.work.acquire(ModelWork.OCR, onDemand = onDemand) { shouldStop() || app.vault.session !== s }
            ?: return Run(OcrBatch.Summary(0, 0, 0, OcrOutcome.NotReady), false) // nothing read, nothing counted against any job
        batchRunning = true
        try {
            val jobs = object : OcrBatch.Jobs {
                // what came in the last two days first, newest first; then the backlog, longest waiting first (D191)
                override fun pending() = onStore(app, s) { ScreenshotBacklog(this).queue(now()) }
                override fun stillPending(itemId: String) = onStore(app, s) { isJobPending(itemId, MemoryStore.JOB_OCR) } ?: false
                override fun retry(itemId: String, why: String, maxAttempts: Int) = onStore(app, s) { retryJob(itemId, MemoryStore.JOB_OCR, why, maxAttempts) } ?: true
            }
            val stop = { shouldStop() || lease.giveWay }
            val summary = OcrBatch.run(jobs, { stop() || app.vault.session !== s }) { id -> readOne(app, id, stop) }
            return Run(summary, lease.giveWay)
        } finally {
            batchRunning = false
            closeEngine()
            lease.close()
        }
    }

    /** True while the open memory has pictures waiting to be read (false when locked). */
    fun workLeft(app: EngramApp): Boolean {
        val s = app.vault.session ?: return false
        return runCatching { onStore(app, s) { hasPendingJobs(MemoryStore.JOB_OCR) } ?: false }.getOrDefault(false)
    }

    /**
     * Opens every installed OCR model that was not opened yet (see [ModelPacks.probeNew]) under the model lock: as work the person asked
     * for right after an import ([onDemand]), else behind whatever runs.
     */
    fun probeNew(app: EngramApp, onDemand: Boolean) {
        // never shared, not even with an OCR run: a check must not open a model next to the engine a run has open
        val lease = app.models.work.acquire(ModelWork.OCR, onDemand, exclusive = true) { false } ?: return
        lease.use { app.models.probeNew() }
    }

    /**
     * An OCR model was installed, replaced or removed: OCR jobs that failed are tried again, once per set of installed OCR files. Call with the
     * store's lock held (from the vault when it opens, or right after an import while it is open).
     */
    fun requeueIfModelsChanged(app: EngramApp, store: MemoryStore) {
        // OCR files only: importing or removing a speech model is no reason to read failed pictures again
        val key = app.models.inventory.installed().filter { app.models.spec(it.id)?.feature == "ocr" }.map { it.storedName }.sorted().joinToString(",")
        if (app.prefs.ocrRequeuedFor == key) return
        store.requeueFailedJobs(MemoryStore.JOB_OCR)
        app.prefs.ocrRequeuedFor = key
    }

    private fun closeEngine() = lock.withLock { engine?.close(); engine = null; engineKey = null }

    /** Runs [block] on the store of [s] under its lock, or returns null when Engram locked meanwhile. */
    private fun <T> onStore(app: EngramApp, s: Session, block: MemoryStore.() -> T): T? = synchronized(s.store.lock) {
        if (app.vault.session !== s) null else s.store.block()
    }

    /**
     * Reads one queued picture in a background run (D452): when "Use Atom's AI" is on, Atom reads it first (on-device only, exactly as
     * "Read text now" does — [AtomReader.readItem]); a null answer means Atom did not read it (AI off, not ready, sensitive, or no
     * picture), so Engram reads it itself with the bundled model. Atom is tried outside the OCR model lock; the local read holds it.
     */
    private fun readOne(app: EngramApp, itemId: String, shouldStop: () -> Boolean): OcrOutcome {
        if (app.prefs.aiUseAtom) {
            val viaAtom = runCatching { runBlocking { AtomReader.readItem(app, itemId, shouldStop) } }.getOrNull()
            if (viaAtom != null) return viaAtom
        }
        return lock.withLock { readLocked(app, itemId, shouldStop) }
    }

    private fun readLocked(app: EngramApp, itemId: String, shouldStop: () -> Boolean): OcrOutcome {
        val s = app.vault.session ?: return OcrOutcome.Locked
        val ready = app.models.ocr(scripts(app)) as? ModelPacks.OcrAvailability.Ready ?: return OcrOutcome.NotReady
        val e = ensureEngine(app, ready.scripts) ?: return OcrOutcome.NotReady
        val access = object : OcrItem.StoreAccess {
            override fun <T> on(block: MemoryStore.() -> T): T? = onStore(app, s, block)
        }
        val outcome = OcrItem.read(access, itemId, e.modelId, { shouldStop() || app.vault.session !== s }) { bytes, stop -> e.read(bytes, stop) }
        when (outcome) {
            // found while running: recorded per file, so OCR is not offered with it again until it is replaced
            is OcrOutcome.Mismatch -> {
                outcome.script?.let { sc -> e.recognizerFiles[sc]?.let { f -> app.models.probes.put(f, (app.models.probes.get(f) ?: ModelProbe(true)).copy(classes = outcome.modelClasses ?: 0)) } }
                closeEngine()
            }
            is OcrOutcome.ModelFailed -> {
                val f = if (outcome.script == null) e.detectorFile else e.recognizerFiles[outcome.script]
                if (f != null) app.models.probes.put(f, ModelProbe(opened = false))
                closeEngine()
            }
            else -> Unit
        }
        return outcome
    }

    /** The engine for [scripts], loaded at most once per set of files; null when it cannot be loaded now (the run then ends). */
    private fun ensureEngine(app: EngramApp, scripts: List<OcrScript>): OcrEngine? {
        val key = scripts.joinToString(",") + "|" + app.models.inventory.installed().filter { app.models.spec(it.id)?.feature == "ocr" }.joinToString(",") { it.storedName }
        if (engine != null && engineKey == key) return engine
        engine?.close(); engine = null
        return when (val l = OcrEngine.load(app.models, scripts)) {
            is OcrEngine.Load.Ok -> { engine = l.engine; engineKey = key; l.engine }
            is OcrEngine.Load.Missing, is OcrEngine.Load.Mismatch, is OcrEngine.Load.Failed -> null
        }
    }
}

/**
 * Runs the queued OCR while the phone is charging. A JobScheduler job (no polling, no wake lock), armed when a picture is filed or the
 * memory opens with work waiting. It does nothing while Engram is locked: the next unlock arms it again.
 *
 * Not "idle": Android's idle state means the screen has been off for a while, and Engram locks when the screen goes off, so a job that
 * waited for idle would never find the memory open (docs/decisions.md D70).
 */
class OcrJobService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext as EngramApp
        Thread({
            val run = try { OcrRunner.runPending(app) { stopped } } catch (_: Throwable) { null } // failures are noted per job; the next unlock re-arms
            // not rescheduled after a lock: the next unlock arms the job again (Vault.armDeferredWork). Rescheduled when it stopped to
            // let a transcription the person asked for go first, so the pictures left are read later.
            jobFinished(params, run?.gaveWay == true && !stopped && OcrRunner.workLeft(app))
        }, "engram-ocr").apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    /** Charging stopped (or Android needs the resources): stop between boxes and ask to be run again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        (applicationContext as EngramApp).models.work.wake() // a run still waiting for the model lock sees it at once
        return true
    }

    companion object {
        private const val JOB_ID = 4204

        /** Arms the job if OCR can run and nothing is armed yet. Cheap; safe to call often. */
        fun schedule(context: Context): Boolean = try {
            if (OcrRunner.availability(context) !is ModelPacks.OcrAvailability.Ready) false
            else {
                val js = context.getSystemService(JobScheduler::class.java)
                if (js.getPendingJob(JOB_ID) != null) true
                else js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, OcrJobService::class.java))
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                ) == JobScheduler.RESULT_SUCCESS
            }
        } catch (_: Exception) { false }

        fun cancel(context: Context) { runCatching { context.getSystemService(JobScheduler::class.java).cancel(JOB_ID) } }
    }
}
