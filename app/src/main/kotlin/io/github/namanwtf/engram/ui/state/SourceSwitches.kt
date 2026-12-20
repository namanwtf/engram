package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.AccessState
import io.github.namanwtf.engram.capture.CalendarSource
import io.github.namanwtf.engram.capture.CallLogSource
import io.github.namanwtf.engram.capture.FixBuffer
import io.github.namanwtf.engram.capture.PlacesSource
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.PastScreenshots
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The question on screen while a source waits for its access: which source, and where its [PermissionFlow] stands. */
data class SourcePrompt(val source: CaptureSource, val step: FlowStep, val stage: Int = SourceAccess.STAGE_FIRST)

/**
 * The one place where a capture source is switched on or off, for Settings, Sources. Switching changes three things
 * together: the consent in the encrypted database, its plain copy that the share sheet, the tile, the screenshot watcher and the
 * notification listener read while Engram is locked, and the thing that does the work (the screenshot job, the listener component, a
 * calendar read). A source that needs a system access goes through one [PermissionFlow] (explain, Android's request, then refused,
 * refused for good or blocked by restricted settings) and is not switched on until Android has allowed it, so the switch never says
 * "on" for something that cannot work.
 */
class SourceSwitches(private val c: AppController) {
    private val _prompt = MutableStateFlow<SourcePrompt?>(null)
    val prompt: StateFlow<SourcePrompt?> = _prompt

    /** The flow in progress (one at a time: each is a dialog), kept here so it outlives a rotation or a fold. */
    private var current: Pair<CaptureSource, PermissionFlow>? = null

    /** The step of a two-step access the flow is at (places: [SourceAccess.STAGE_BACKGROUND] after location while in use). */
    private var stage = SourceAccess.STAGE_FIRST

    /** For the Activity: which step's permissions to ask for. */
    fun stageOf(source: CaptureSource): Int = if (current?.first == source) stage else SourceAccess.STAGE_FIRST

    /** The person flipped a switch. [detail] goes into the consent record. */
    suspend fun set(source: CaptureSource, on: Boolean, detail: String) {
        val kind = SourceAccess.kind(source)
        if (on && kind != null && !SourceAccess.granted(c.app, source)) {
            val flow = PermissionFlow(kind)
            current = source to flow
            stage = SourceAccess.missingStage(c.app, source)
            flow.start(granted = false)
            publish()
            return
        }
        apply(source, on, detail)
    }

    /**
     * Right after "Start" made a new memory (D416): Android's photo request comes next, with no explain step of Engram's (the first
     * screen said that screenshots are kept from then on). Allowed, the screenshots source is switched on like any other grant; refused,
     * it stays off and can be switched on in Settings, Sources. Access allowed already: kept by default (D415).
     */
    fun askPhotosAtStart(): FlowAction {
        val source = CaptureSource.SCREENSHOT
        if (current != null) return FlowAction.NONE
        if (SourceAccess.granted(c.app, source)) { keepScreenshotsByDefault(); return FlowAction.NONE }
        val flow = PermissionFlow(AccessKind.RUNTIME)
        current = source to flow
        stage = SourceAccess.STAGE_FIRST
        flow.start(granted = false)
        return leaving(source, withFlow(source) { it.accept(askedBefore = false, canAskAgain = true) })
    }

    /** "Fix" in Settings, Sources: the source is on (or wanted) but Android does not allow it now. */
    fun fix(source: CaptureSource) {
        val kind = SourceAccess.kind(source) ?: return
        val flow = PermissionFlow(kind)
        current = source to flow
        stage = SourceAccess.missingStage(c.app, source)
        if (SourceAccess.state(c.app, source) == AccessState.NEEDS_RESTRICTED_SETTINGS) flow.startBlocked() else flow.start(SourceAccess.granted(c.app, source))
        publish()
    }

    // ---- steps of the flow, called by the dialogs and the Activity ------------------------------------------------------------

    /** The person read why and continued. The Activity knows whether Android would still show its dialog. */
    fun accept(source: CaptureSource, askedBefore: Boolean, canAskAgain: Boolean): FlowAction =
        leaving(source, withFlow(source) { it.accept(askedBefore, canAskAgain, SourceAccess.restrictedPossible(c.app, source)) })

    fun retry(source: CaptureSource): FlowAction = leaving(source, withFlow(source) { it.retry() })

    /** Also from "refused for good" (Android will not ask again): the person goes to App info, and the flow waits for them. */
    fun openAppDetails(source: CaptureSource): FlowAction = leaving(source, withFlow(source) { it.openAppDetails() })

    /** Every step that hands over to Android (its dialog, the access page, App info) notes the flow as waiting, whatever path led there. */
    private fun leaving(source: CaptureSource, action: FlowAction?): FlowAction {
        if (action != null && action != FlowAction.NONE) c.prefs.pendingFlow = source.wire
        return action ?: FlowAction.NONE
    }

    /** Android's runtime dialog answered. */
    fun permissionResult(source: CaptureSource, granted: Boolean, canAskAgain: Boolean) {
        withFlow(source) { it.onRuntimeResult(granted, canAskAgain, SourceAccess.restrictedPossible(c.app, source)) }
    }

    /** The Activity went to the background (a settings page is in front). */
    fun onHostLeft() { current?.second?.onLeft() }

    /** The Activity is in front again: a flow that sent the person to a settings page looks at the access now. */
    fun onHostResumed() {
        val (source, flow) = current ?: run { resumePending(); keepScreenshotsByDefault(); return }
        val before = flow.step
        flow.onResumed(SourceAccess.stageGranted(c.app, source, stage), SourceAccess.restrictedPossible(c.app, source))
        if (flow.step != before) publish()
        refreshLocal(throttled = true)
    }

    fun dismissPrompt() {
        val source = current?.first
        current = null
        _prompt.value = null
        if (source != null) abandon(source)
    }

    /**
     * The flow for [source] ended without a grant. The listener component was enabled so the access page could list it; with the
     * source still off it goes back to disabled (the plain copy is read, so this works while locked too).
     */
    private fun abandon(source: CaptureSource) {
        if (c.prefs.pendingFlow == source.wire) c.prefs.pendingFlow = null
        if (source == CaptureSource.NOTIFICATION && !c.prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)) {
            c.scope.launch(Dispatchers.IO) { runCatching { NotificationAccess.setListening(c.app, false) } }
        }
    }

    /**
     * A flow that sent the person to Android's settings and is no longer in memory (Engram's process was stopped meanwhile): the
     * access is looked at again. Allowed, the source is switched on (at the next unlock if Engram is locked); not allowed, the flow
     * counts as abandoned.
     */
    private fun resumePending() {
        val wire = c.prefs.pendingFlow ?: return
        val source = CaptureSource.entries.firstOrNull { it.wire == wire } ?: run { c.prefs.pendingFlow = null; return }
        if (current?.first == source) return
        if (!SourceAccess.granted(c.app, source)) { abandon(source); return }
        if (c.vault.session != null) c.scope.launch { apply(source, true, "switched on after Android allowed access") }
    }

    private inline fun <T> withFlow(source: CaptureSource, block: (PermissionFlow) -> T): T? {
        val (s, flow) = current ?: return null
        if (s != source) return null
        return block(flow).also { publish() }
    }

    /** Shows the step as a dialog, or acts on it: granted switches the source on, a plain refusal of Android's dialog is said in a message. */
    private fun publish() {
        val (source, flow) = current ?: run { _prompt.value = null; return }
        when (val step = flow.step) {
            null -> { current = null; _prompt.value = null }
            FlowStep.GRANTED -> {
                SourceAccess.markRestricted(source, false)
                // places: location while in use is allowed; "all the time" is the second step, explained before Android is asked
                if (stage == SourceAccess.STAGE_FIRST && SourceAccess.hasBackgroundStage(source) && !SourceAccess.granted(c.app, source)) {
                    stage = SourceAccess.STAGE_BACKGROUND
                    val next = PermissionFlow(flow.kind)
                    current = source to next
                    next.start(granted = false)
                    _prompt.value = SourcePrompt(source, FlowStep.EXPLAIN, stage)
                    return
                }
                current = null; _prompt.value = null
                c.scope.launch { apply(source, true, "switched on after Android allowed access") }
            }
            FlowStep.REQUESTING -> {
                _prompt.value = null // Android's own dialog or page is up
                c.prefs.pendingFlow = source.wire // so a grant survives Engram's process being stopped meanwhile
            }
            FlowStep.DENIED -> if (flow.kind == AccessKind.RUNTIME) {
                current = null; _prompt.value = null
                abandon(source)
                c.message(deniedMessage(source))
            } else _prompt.value = SourcePrompt(source, step)
            FlowStep.NEEDS_RESTRICTED_SETTINGS -> {
                SourceAccess.markRestricted(source, true)
                _prompt.value = SourcePrompt(source, step, stage)
            }
            else -> _prompt.value = SourcePrompt(source, step, stage)
        }
    }

    private fun deniedMessage(source: CaptureSource) = when (source) {
        CaptureSource.CALENDAR -> R.string.msg_calendar_denied
        CaptureSource.CALL_LOG -> R.string.msg_calls_denied
        CaptureSource.PLACES -> if (stage == SourceAccess.STAGE_BACKGROUND) R.string.msg_places_background_denied else R.string.msg_places_denied
        else -> R.string.msg_photo_denied
    }

    // ---- switching ------------------------------------------------------------------------------------------------------------

    private suspend fun apply(source: CaptureSource, on: Boolean, detail: String) {
        when (source) {
            CaptureSource.SCREENSHOT -> if (on) {
                // arms the job and notes "from now on" first; refused (for example no access after all) means the source stays off
                val armed = withContext(Dispatchers.IO) { ScreenshotWatcher.enable(c.app) }
                if (!armed) { c.message(R.string.msg_source_not_started); return }
            }
            // the stay that is open ends now and its fixes go, before the switch is off (a capture would be refused after)
            CaptureSource.PLACES -> if (!on) withContext(Dispatchers.IO) { runCatching { PlacesSource.processNow(c.app, flush = true) }; runCatching { FixBuffer.clear(c.app) } }
            else -> Unit
        }
        val r = c.changeAndSay(null, R.string.msg_consent_failed) {
            consents.set(source.wire, on, detail)
            c.vault.mirrorConsents(this) // the copy the outside doors read, in the same step as the database (plain preferences only)
        }
        // allowed while Engram locked itself (the person was in Android's settings for a while): the pending flow stays and is
        // finished at the next unlock
        if (r is Outcome.Ok || !on) { if (c.prefs.pendingFlow == source.wire) c.prefs.pendingFlow = null }
        // the listener component and the screenshot job follow the copy, outside the store's lock
        withContext(Dispatchers.IO) { c.vault.applySources(rebindNotifications = on && source == CaptureSource.NOTIFICATION && r is Outcome.Ok) }
        val stop = (on && r !is Outcome.Ok) || (!on && r is Outcome.Ok)
        when (source) {
            CaptureSource.SCREENSHOT -> if (stop) withContext(Dispatchers.IO) { ScreenshotWatcher.disable(c.app) } else if (on) offerPastScreenshots()
            CaptureSource.CALENDAR -> if (on && r is Outcome.Ok) syncCalendar()
            CaptureSource.CALL_LOG -> if (on && r is Outcome.Ok) readCalls()
            CaptureSource.PLACES -> if (on && r is Outcome.Ok) withContext(Dispatchers.IO) { runCatching { PlacesSource.takeLastKnown(c.app) } }
            else -> Unit
        }
    }

    /** The memory opened: finish a switch that was allowed while it was locked, and read the calendar (a source that is off reads nothing). */
    fun onUnlocked() {
        resumePending()
        keepScreenshotsByDefault()
        // an offer that was on screen when Engram's process was stopped is made again; what was being brought in goes on
        if (c.prefs.pastShotsOffer && c.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) && _pastOffer.value == null) c.scope.launch { offerPastScreenshots() }
        bringInPast()
        syncCalendar()
        refreshLocal(throttled = false)
    }

    // ---- screenshots, kept by default (D415) -----------------------------------------------------------------------------------

    /**
     * Screenshots are kept by default (D415): once Android allows photo access, the screenshots source is switched on, with no question
     * of its own, from that moment on (older screenshots are not read in). Never against a choice: a source the person switched off,
     * or one a restored backup kept off, has its consent recorded and stays as it is. Looked at when the memory opens and when Engram
     * comes back to the front (access may have been allowed in Android's settings meanwhile). Needs the open memory.
     */
    fun keepScreenshotsByDefault() {
        val source = CaptureSource.SCREENSHOT
        if (c.vault.session == null || current?.first == source || c.prefs.sourceOn(source.wire, false)) return
        if (!SourceAccess.granted(c.app, source)) return
        if (!switchingOnByDefault.compareAndSet(false, true)) return // the memory opening and the return to the front can come together
        c.scope.launch {
            try {
                val recorded = c.store { consents.isSet(source.wire) } ?: return@launch
                if (ScreenshotsByDefault.switchOn(c.prefs.sourceOn(source.wire, false), SourceAccess.granted(c.app, source), recorded)) {
                    apply(source, true, ScreenshotsByDefault.DETAIL)
                }
            } finally { switchingOnByDefault.set(false) }
        }
    }

    private val switchingOnByDefault = java.util.concurrent.atomic.AtomicBoolean(false)

    // ---- past screenshots, offered once (D416) ---------------------------------------------------------------------------------

    private val _pastOffer = MutableStateFlow<Int?>(null)

    /** How many past screenshots the open offer is about, or null when there is none on screen. */
    val pastOffer: StateFlow<Int?> = _pastOffer

    /**
     * Screenshots were just switched on: for a memory that "Start" made, and only once, offer the screenshots already on the phone.
     * None there (or no photo access after all): the offer is spent without a question.
     */
    private suspend fun offerPastScreenshots() {
        if (!c.prefs.pastShotsOffer) return
        val n = withContext(Dispatchers.IO) { PastScreenshots.count(c.app) }
        if (n > 0) _pastOffer.value = n else c.prefs.pastShotsOffer = false
    }

    /** The answer to the offer, either way: it is not made again. Yes brings them in now, newest first. */
    fun answerPastOffer(bringIn: Boolean) {
        val n = _pastOffer.value ?: return
        _pastOffer.value = null
        c.prefs.pastShotsOffer = false
        if (!bringIn) return
        PastScreenshots.start(c.app, n)
        bringInPast()
    }

    private val bringingIn = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Brings in what is left of the past screenshots (also at unlock, after Engram's process was stopped midway), then says how many. */
    private fun bringInPast() {
        if (!PastScreenshots.running(c.app) || !bringingIn.compareAndSet(false, true)) return
        c.scope.launch {
            try {
                val kept = withContext(Dispatchers.IO) { runCatching { PastScreenshots.run(c.app) }.getOrDefault(0) }
                if (kept > 0) { c.changed(); c.messagePlural(R.plurals.msg_past_shots_kept, kept) }
            } finally { bringingIn.set(false) }
        }
    }

    // ---- calls and places (D140, D141) ---------------------------------------------------------------------------------------

    @Volatile private var lastLocalRead = 0L

    /**
     * Reads the new calls and turns the waiting location fixes into stays: at unlock, and when the person comes back to Engram (at most
     * once a minute). Nothing runs while locked, and nothing runs on its own in the background.
     */
    fun refreshLocal(throttled: Boolean) {
        if (c.vault.session == null) return
        val now = System.currentTimeMillis()
        if (throttled && now - lastLocalRead < 60_000L) return
        lastLocalRead = now
        readCalls()
        if (c.prefs.sourceOn(CaptureSource.PLACES.wire, false)) {
            // the requests follow the pause here too: GPS comes back at unlock or on coming back to Engram once a timed pause ended
            runCatching { PlacesSource.arm(c.app) }
            runCatching { PlacesSource.takeLastKnown(c.app) }
            PlacesSource.processAsync(c.app) { n -> if (n != null && n > 0) c.changed() }
        }
    }

    /** Reads the call log now (a source that is off reads nothing), then lets the screens reload. */
    fun readCalls() {
        if (!c.prefs.sourceOn(CaptureSource.CALL_LOG.wire, false)) return
        CallLogSource.readAsync(c.app) { n -> if (n != null && n > 0) c.changed() }
    }

    /** Reads the calendar into the memory now (the open memory is needed), then lets the screens reload. */
    fun syncCalendar() {
        c.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { CalendarSource.syncNow(c.app) }.getOrNull() }
            if (r != null) c.changed()
        }
    }
}

/** When the screenshots source switches itself on (D415), as a plain rule (tested on the JVM). */
internal object ScreenshotsByDefault {
    /** What the consent record says of a source switched on this way. */
    const val DETAIL = "kept by default once photo access was allowed (D415)"

    /** Off now, Android allows photo access, and no choice about it was ever recorded (switched off, or kept off by a restore). */
    fun switchOn(sourceOn: Boolean, accessGranted: Boolean, consentRecorded: Boolean): Boolean = !sourceOn && accessGranted && !consentRecorded
}
