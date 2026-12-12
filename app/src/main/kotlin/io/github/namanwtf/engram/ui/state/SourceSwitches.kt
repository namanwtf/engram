package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.AccessState
import io.github.namanwtf.engram.capture.CalendarSource
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The question on screen while a source waits for its access: which source, and where its [PermissionFlow] stands. */
data class SourcePrompt(val source: CaptureSource, val step: FlowStep)

/**
 * The one place where a capture source is switched on or off, for the Privacy screen and for setup. Switching changes three things
 * together: the consent in the encrypted database, its plain copy that the share sheet, the tile, the screenshot watcher and the
 * notification listener read while Engram is locked, and the thing that does the work (the screenshot job, the listener component, the
 * calendar job). A source that needs a system access goes through one [PermissionFlow] (explain, Android's request, then refused,
 * refused for good or blocked by restricted settings) and is not switched on until Android has allowed it, so the switch never says
 * "on" for something that cannot work.
 */
class SourceSwitches(private val c: AppController) {
    private val _prompt = MutableStateFlow<SourcePrompt?>(null)
    val prompt: StateFlow<SourcePrompt?> = _prompt

    /** The flow in progress (one at a time: each is a dialog), kept here so it outlives a rotation or a fold. */
    private var current: Pair<CaptureSource, PermissionFlow>? = null

    /** The person flipped a switch. [detail] goes into the consent record. */
    suspend fun set(source: CaptureSource, on: Boolean, detail: String) {
        val kind = SourceAccess.kind(source)
        if (on && kind != null && !SourceAccess.granted(c.app, source)) {
            val flow = PermissionFlow(kind)
            current = source to flow
            flow.start(granted = false)
            publish()
            return
        }
        apply(source, on, detail)
    }

    /** "Fix" on the Privacy screen: the source is on (or wanted) but Android does not allow it now. */
    fun fix(source: CaptureSource) {
        val kind = SourceAccess.kind(source) ?: return
        val flow = PermissionFlow(kind)
        current = source to flow
        if (SourceAccess.state(c.app, source) == AccessState.NEEDS_RESTRICTED_SETTINGS) flow.startBlocked() else flow.start(SourceAccess.granted(c.app, source))
        publish()
    }

    // ---- steps of the flow, called by the dialogs and the Activity ------------------------------------------------------------

    /** The person read why and continued. The Activity knows whether Android would still show its dialog. */
    fun accept(source: CaptureSource, askedBefore: Boolean, canAskAgain: Boolean): FlowAction =
        withFlow(source) { it.accept(askedBefore, canAskAgain) } ?: FlowAction.NONE

    fun retry(source: CaptureSource): FlowAction = withFlow(source) { it.retry() } ?: FlowAction.NONE

    fun openAppDetails(source: CaptureSource): FlowAction = withFlow(source) { it.openAppDetails() } ?: FlowAction.NONE

    /** Android's runtime dialog answered. */
    fun permissionResult(source: CaptureSource, granted: Boolean, canAskAgain: Boolean) {
        withFlow(source) { it.onRuntimeResult(granted, canAskAgain) }
    }

    /** The Activity went to the background (a settings page is in front). */
    fun onHostLeft() { current?.second?.onLeft() }

    /** The Activity is in front again: a flow that sent the person to a settings page looks at the access now. */
    fun onHostResumed() {
        val (source, flow) = current ?: return
        val before = flow.step
        flow.onResumed(SourceAccess.granted(c.app, source), SourceAccess.restrictedPossible(c.app, source))
        if (flow.step != before) publish()
    }

    fun dismissPrompt() {
        val source = current?.first
        current = null
        _prompt.value = null
        // the listener component was enabled so the access page could list it; with the source still off it goes back to disabled
        if (source == CaptureSource.NOTIFICATION) c.scope.launch(Dispatchers.IO) {
            val on = c.store { consents.isEnabled(CaptureSource.NOTIFICATION.wire) } ?: false
            if (!on) runCatching { NotificationAccess.setListening(c.app, false) }
        }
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
                current = null; _prompt.value = null
                c.prefs.setRestrictedSeen(source.wire, false)
                c.scope.launch { apply(source, true, "switched on after Android allowed access") }
            }
            FlowStep.REQUESTING -> _prompt.value = null // Android's own dialog or page is up
            FlowStep.DENIED -> if (flow.kind == AccessKind.RUNTIME) {
                current = null; _prompt.value = null
                c.message(deniedMessage(source))
            } else _prompt.value = SourcePrompt(source, step)
            FlowStep.NEEDS_RESTRICTED_SETTINGS -> {
                c.prefs.setRestrictedSeen(source.wire, true)
                _prompt.value = SourcePrompt(source, step)
            }
            else -> _prompt.value = SourcePrompt(source, step)
        }
    }

    private fun deniedMessage(source: CaptureSource) = when (source) {
        CaptureSource.CALENDAR -> R.string.msg_calendar_denied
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
            CaptureSource.NOTIFICATION -> if (on) withContext(Dispatchers.IO) { runCatching { NotificationAccess.setListening(c.app, true) } }
            else -> Unit
        }
        val r = c.changeAndSay(null, R.string.msg_consent_failed) {
            consents.set(source.wire, on, detail)
            c.vault.mirrorConsents(this) // the copy the outside doors read, in the same step as the database; also (dis)arms the listener and jobs
        }
        // allowed while Engram locked itself (the person was in Android's settings for a while): switch it on at the next unlock
        if (on && r is Outcome.Locked) pendingOn = source to detail
        val stop = (on && r !is Outcome.Ok) || (!on && r is Outcome.Ok)
        when (source) {
            CaptureSource.SCREENSHOT -> if (stop) withContext(Dispatchers.IO) { ScreenshotWatcher.disable(c.app) }
            CaptureSource.NOTIFICATION -> if (stop) withContext(Dispatchers.IO) { runCatching { NotificationAccess.setListening(c.app, false) } }
            CaptureSource.CALENDAR -> if (stop) CalendarSource.cancel(c.app) else if (on) syncCalendar()
            else -> Unit
        }
    }

    private var pendingOn: Pair<CaptureSource, String>? = null

    /** The memory opened: finish a switch that was allowed while it was locked, and read the calendar (a source that is off reads nothing). */
    fun onUnlocked() {
        val p = pendingOn
        pendingOn = null
        if (p != null) c.scope.launch { if (SourceAccess.granted(c.app, p.first)) apply(p.first, true, p.second) }
        syncCalendar()
    }

    /** Reads the calendar into the memory now (the open memory is needed), then lets the screens reload. */
    fun syncCalendar() {
        c.scope.launch {
            withContext(Dispatchers.IO) { runCatching { CalendarSource.syncNow(c.app) } }
            c.changed()
        }
    }
}
