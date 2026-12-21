package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.retention.RetentionReport
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings, Screenshots: what waits to be read, and whether screenshots are kept now. */
data class ShotsState(
    val loaded: Boolean = false,
    val backlog: Backlog = Backlog.NONE,
    /** Pictures can be read on this phone now (the OCR models are imported and fit). */
    val ocrReady: Boolean = false,
    /** The screenshots source is on: every new screenshot is kept (D416). */
    val sourceOn: Boolean = false,
    /** What the retention of originals would free now, from a trial run (D427; nothing is deleted); null until it is counted. */
    val originals: RetentionReport? = null,
)

/**
 * The screenshot pipeline on screen (D191, D416): "Read now" for the screenshots that wait, and what the retention of originals would
 * free (D427, a trial run). Nothing here removes an image, and nothing offers to.
 */
class ShotsModel(private val c: AppController, private val scope: CoroutineScope) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ShotsState> = c.version.mapLatest { load() }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ShotsState())

    private val _reading = MutableStateFlow(false)
    /** "Read now" is reading the screenshots that wait. */
    val reading: StateFlow<Boolean> = _reading

    private suspend fun load(): ShotsState {
        val ocr = withContext(Dispatchers.IO) { runCatching { OcrRunner.availability(c.app) }.getOrNull() }
        val backlog = c.store { ScreenshotBacklog(this).backlog(now()) } ?: return ShotsState()
        // counted while Sources is open (this flow runs only while it is shown), never in the background; reads only
        val originals = c.store { retention.dryRun(now()) }
        return ShotsState(
            true, backlog, ocr is ModelPacks.OcrAvailability.Ready, sourceOn = c.app.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false),
            originals = originals,
        )
    }

    /**
     * "Read now": reads every picture that waits, now, while Engram is open (the newest first, then the backlog). Stops when Engram
     * locks (this scope ends with the session) or the screen is left and the session closes.
     */
    fun readNow() {
        if (_reading.value) return
        _reading.value = true
        scope.launch {
            try {
                val run = modelCall { stop -> runCatching { OcrRunner.runPending(c.app, onDemand = true, shouldStop = stop) }.getOrNull() }
                val summary = run?.summary
                when {
                    run == null -> c.message(R.string.ocr_msg_failed)
                    summary == null -> Unit // Engram locked
                    summary.stoppedBy == OcrOutcome.NotReady -> c.message(R.string.ocr_msg_not_ready)
                    summary.stoppedBy == OcrOutcome.Locked -> Unit
                    else -> c.message(R.string.shots_read_done, summary.read.toString())
                }
            } finally {
                _reading.value = false
                c.changed()
            }
        }
    }

    /** "Read again": the screenshots whose reading failed are queued once more, then read now. */
    fun readAgain() {
        if (_reading.value) return
        scope.launch {
            when (c.change { ScreenshotBacklog(this).readAgain() }) {
                is Outcome.Ok -> readNow()
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** "Leave it": the person gives up on the screenshots that could not be read; they stop counting (D191). */
    fun leaveFailed() {
        scope.launch {
            when (c.change { ScreenshotBacklog(this).leaveFailed() }) {
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                else -> Unit
            }
        }
    }

    /** See [ItemModel.modelCall]: a blocking model call on the IO pool, with a stop check that follows this coroutine. */
    private suspend fun <T> modelCall(block: (stop: () -> Boolean) -> T): T = coroutineScope {
        val waker = launch { try { awaitCancellation() } finally { c.app.models.work.wake() } }
        try {
            withContext(Dispatchers.IO) {
                val job = coroutineContext[Job]
                block { job?.isActive == false }
            }
        } finally { waker.cancel() }
    }
}
