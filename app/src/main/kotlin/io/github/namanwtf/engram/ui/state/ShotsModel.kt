package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.ShotFollowUp
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.shots.ExpiryAfter
import io.github.namanwtf.engram.core.shots.ExpiryCandidate
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrRunner
import io.github.namanwtf.engram.shots.ShotPreviewWork
import io.github.namanwtf.engram.shots.Shots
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

/** Settings, Screenshots: how long full images are kept, what waits to be read, and how many old images may go. */
data class ShotsState(
    val loaded: Boolean = false,
    val setting: ExpiryAfter = ExpiryAfter.DEFAULT,
    val backlog: Backlog = Backlog.NONE,
    val candidates: Int = 0,
    /** Pictures can be read on this phone now (the OCR models are imported and fit). */
    val ocrReady: Boolean = false,
    /** "Offer a note after a screenshot" (D321): the switch, and whether the screenshots source is on. */
    val followUp: Boolean = true,
    val sourceOn: Boolean = false,
)

/** "Old screenshots you may not need": the candidates, newest first. */
data class ReviewState(val loaded: Boolean = false, val items: List<ExpiryCandidate> = emptyList())

/**
 * The screenshot pipeline on screen (D190 to D192): the setting, "Read now" for the screenshots that wait, and the review of old
 * images. Nothing here removes an image by itself: only the person's tap on the review does.
 */
class ShotsModel(private val c: AppController, private val scope: CoroutineScope) {
    /** The one importance ([Shots.importance]) for the count, the review and the removal. */
    private val importance = Shots.importance(c.app)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ShotsState> = c.version.mapLatest { load() }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ShotsState())

    @OptIn(ExperimentalCoroutinesApi::class)
    val review: StateFlow<ReviewState> = c.version.mapLatest {
        ReviewState(true, c.store { ExpiryCandidates(this, importance).list(now(), REVIEW_MAX) }.orEmpty())
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ReviewState())

    private val _reading = MutableStateFlow(false)
    /** "Read now" is reading the screenshots that wait. */
    val reading: StateFlow<Boolean> = _reading

    private val _removing = MutableStateFlow(false)
    val removing: StateFlow<Boolean> = _removing

    private suspend fun load(): ShotsState {
        val ocr = withContext(Dispatchers.IO) { runCatching { OcrRunner.availability(c.app) }.getOrNull() }
        val r = c.store {
            Triple(ImageExpiry(this).setting(), ScreenshotBacklog(this).backlog(now()), ExpiryCandidates(this, importance).count(now()))
        } ?: return ShotsState()
        val prefs = c.app.prefs
        return ShotsState(
            true, r.first, r.second, r.third, ocr is ModelPacks.OcrAvailability.Ready,
            followUp = prefs.shotFollowUp, sourceOn = prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false),
        )
    }

    /** The switch (D321). Off takes an offer still showing away. A plain setting: no memory content, nothing to unlock. */
    fun setFollowUp(on: Boolean) {
        c.app.prefs.shotFollowUp = on
        if (!on) ShotFollowUp.cancel(c.app)
        c.changed()
    }

    fun setSetting(a: ExpiryAfter) { scope.launch { c.changeAndSay(null, R.string.msg_action_failed) { ImageExpiry(this).setSetting(a) } } }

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

    private val _preparing = MutableStateFlow(false)
    /** The review is making the previews of old screenshots that have none yet. */
    val preparing: StateFlow<Boolean> = _preparing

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

    /**
     * When the review opens: makes the previews of old screenshots that would be offered but have none yet, here in the foreground and
     * bounded ([ShotPreviewWork.forReview]), then shows them. A screenshot is never offered before its preview exists.
     */
    fun preparePreviews() {
        if (_preparing.value) return
        _preparing.value = true
        scope.launch {
            try {
                val made = withContext(Dispatchers.IO) {
                    val job = coroutineContext[Job]
                    runCatching { ShotPreviewWork.forReview(c.app, importance) { job?.isActive == false } }.getOrDefault(0)
                }
                if (made > 0) c.changed()
            } finally { _preparing.value = false }
        }
    }

    /**
     * The person's one tap on the review: the full images of [remove] go (text, facts and previews stay); [keep], the ones they
     * unselected, are kept and not offered again. Only screenshots that are still candidates go, each of which has its preview.
     */
    fun confirm(remove: List<String>, keep: List<String>) {
        if (_removing.value) return
        _removing.value = true
        scope.launch {
            try {
                // two steps, each complete or not at all: the removal deletes its files only once its rows are gone for good
                val r = c.change {
                    val kept = ImageExpiry(this).keep(keep)
                    if (remove.isEmpty()) kept else ImageExpiry(this).remove(remove, importance).size
                }
                when (r) {
                    is Outcome.Ok -> c.message(if (remove.isEmpty()) R.string.shots_kept_all else R.string.shots_removed_msg, r.value.toString())
                    is Outcome.Failed -> c.message(R.string.msg_action_failed)
                    Outcome.Locked -> Unit
                }
            } finally { _removing.value = false }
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

    companion object {
        /** At most this many tiles at once on the review; the rest come at the next visit. */
        const val REVIEW_MAX = 500
    }
}
