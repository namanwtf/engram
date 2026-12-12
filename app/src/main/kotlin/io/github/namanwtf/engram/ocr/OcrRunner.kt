package io.github.namanwtf.engram.ocr

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.ocr.OcrLanguages
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.vault.Session
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Reads the text in an item's pictures and files it through the store's update path (`MemoryStore.setImageText`). Never during a
 * capture: on demand from the item screen, or from [OcrJobService] while the phone charges. Needs the open memory (the pictures are
 * encrypted and the text is written to the encrypted database), so it stops as soon as Engram locks.
 *
 * The store's lock is held only to read a picture and to write the result, never while the networks run, so the screens stay usable.
 * One reading at a time (the models take tens of megabytes); the engine is kept open while a batch runs and closed after.
 */
object OcrRunner {
    sealed interface Outcome {
        data class Read(val characters: Int, val confidence: Float) : Outcome
        data object NothingFound : Outcome
        data object NoPicture : Outcome
        data object NotReady : Outcome
        data object Locked : Outcome
        data class Failed(val why: String) : Outcome
    }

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

    /** Reads every picture of [itemId] now. Blocking: call it off the main thread. */
    fun readItem(app: EngramApp, itemId: String, shouldStop: () -> Boolean = { false }): Outcome {
        val outcome = lock.withLock { readLocked(app, itemId, shouldStop) }
        if (!batchRunning) closeEngine()
        return outcome
    }

    /** Works through the queued OCR jobs until none is left, the memory locks, or [shouldStop] says so. Returns how many were read. */
    fun runPending(app: EngramApp, shouldStop: () -> Boolean): Int {
        batchRunning = true
        var done = 0
        try {
            val s = app.vault.session ?: return 0
            val pending = onStore(app, s) { pendingJobs(MemoryStore.JOB_OCR).map { it.first } } ?: return 0
            for (id in pending) {
                if (shouldStop() || app.vault.session !== s) break
                val o = lock.withLock { readLocked(app, id, shouldStop) }
                when (o) {
                    is Outcome.Read, Outcome.NothingFound, Outcome.NoPicture -> done++
                    Outcome.Locked, Outcome.NotReady -> break
                    is Outcome.Failed -> onStore(app, s) { failJob(id, MemoryStore.JOB_OCR, o.why) }
                }
            }
        } finally {
            batchRunning = false
            closeEngine()
        }
        return done
    }

    private fun closeEngine() = lock.withLock { engine?.close(); engine = null; engineKey = null }

    /** Runs [block] on the store of [s] under its lock, or returns null when Engram locked meanwhile. */
    private fun <T> onStore(app: EngramApp, s: Session, block: MemoryStore.() -> T): T? = synchronized(s.store.lock) {
        if (app.vault.session !== s) null else s.store.block()
    }

    private fun readLocked(app: EngramApp, itemId: String, shouldStop: () -> Boolean): Outcome {
        val s = app.vault.session ?: return Outcome.Locked
        val scripts = scripts(app)
        if (app.models.ocr(scripts) !is ModelPacks.OcrAvailability.Ready) return Outcome.NotReady
        val item = onStore(app, s) { getItem(itemId) } ?: return if (app.vault.session !== s) Outcome.Locked else Outcome.NoPicture
        val pictures = item.attachments.filter { it.kind == "image" }
        if (pictures.isEmpty()) {
            onStore(app, s) { setImageText(itemId, null, "", 0f, "none") } // nothing to read: the job is done
            return Outcome.NoPicture
        }
        val e = try { ensureEngine(app, scripts) } catch (t: Throwable) { return Outcome.Failed(t.javaClass.simpleName) } ?: return Outcome.NotReady
        val stop = { shouldStop() || app.vault.session !== s }
        val results = ArrayList<Triple<String, String, Float>>()
        for (a in pictures) {
            if (stop()) return Outcome.Locked
            val bytes = onStore(app, s) { readAttachment(a.id) } ?: return if (app.vault.session !== s) Outcome.Locked else Outcome.Failed("unreadable")
            val r = try { e.read(bytes, stop) } catch (t: OutOfMemoryError) { return Outcome.Failed("OutOfMemoryError") } catch (t: Exception) { return Outcome.Failed(t.javaClass.simpleName) }
            bytes.fill(0)
            if (r == null) { results += Triple(a.id, "", 0f); continue } // not a picture Android can decode
            if (r.stopped) return Outcome.Locked
            results += Triple(a.id, r.text, r.confidence)
        }
        onStore(app, s) { results.forEach { (att, text, conf) -> setImageText(itemId, att, text, conf, e.modelId) } } ?: return Outcome.Locked
        val chars = results.sumOf { it.second.length }
        if (chars == 0) return Outcome.NothingFound
        val conf = results.filter { it.second.isNotEmpty() }.let { rs -> rs.sumOf { (it.third * it.second.length).toDouble() } / rs.sumOf { it.second.length } }
        return Outcome.Read(chars, conf.toFloat())
    }

    private fun ensureEngine(app: EngramApp, scripts: List<OcrScript>): OcrEngine? {
        val key = scripts.joinToString(",") + "|" + app.models.inventory.installed().joinToString(",") { it.storedName }
        if (engine != null && engineKey == key) return engine
        engine?.close(); engine = null
        return when (val l = OcrEngine.load(app.models, scripts)) {
            is OcrEngine.Load.Ok -> { engine = l.engine; engineKey = key; l.engine }
            is OcrEngine.Load.Missing -> null
            is OcrEngine.Load.Failed -> throw IllegalStateException(l.why)
        }
    }
}

/**
 * Runs the queued OCR while the phone is charging. A JobScheduler job (no polling, no wake lock), armed when a picture is filed or the
 * memory opens with work waiting. It does nothing while Engram is locked: the next unlock arms it again.
 *
 * Not "idle": Android's idle state means the screen has been off for a while, and Engram locks when the screen goes off, so a job that
 * waited for idle would never find the memory open (docs/decisions.md D25).
 */
class OcrJobService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext as EngramApp
        Thread({
            try { OcrRunner.runPending(app) { stopped } } catch (_: Throwable) { /* failures are noted per job; the next unlock re-arms */ }
            jobFinished(params, false)
        }, "engram-ocr").apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    /** Charging stopped (or Android needs the resources): stop between boxes and ask to be run again later. */
    override fun onStopJob(params: JobParameters): Boolean { stopped = true; return true }

    companion object {
        private const val JOB_ID = 4202

        /** Arms the job if OCR can run and nothing is armed yet. Cheap; safe to call often. */
        fun schedule(context: Context): Boolean = try {
            if (OcrRunner.availability(context) !is ModelPacks.OcrAvailability.Ready) false
            else {
                val js = context.getSystemService(JobScheduler::class.java)
                if (js.getPendingJob(JOB_ID) != null) true
                else js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, OcrJobService::class.java))
                        .setRequiresCharging(true)
                        .build(),
                ) == JobScheduler.RESULT_SUCCESS
            }
        } catch (_: Exception) { false }

        fun cancel(context: Context) { runCatching { context.getSystemService(JobScheduler::class.java).cancel(JOB_ID) } }
    }
}
