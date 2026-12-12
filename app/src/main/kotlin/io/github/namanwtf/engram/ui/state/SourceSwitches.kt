package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.core.model.CaptureSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A question the person has to answer before a source can be switched on. */
sealed interface SourcePrompt {
    val source: CaptureSource
    /** Say in plain words why Engram needs access, then (on "Continue") let Android ask. */
    data class Explain(override val source: CaptureSource) : SourcePrompt
    /** Android will not ask again; only the app's settings page can allow it. */
    data class Settings(override val source: CaptureSource) : SourcePrompt
}

/**
 * The one place where a capture source is switched on or off, for the Privacy screen and for setup. Switching changes three things
 * together: the consent in the encrypted database, its plain copy that the share sheet, the tile and the screenshot watcher read while
 * Engram is locked, and the thing that does the work (the screenshot watcher's job). A source that needs a system permission is not
 * switched on until Android has allowed it, so the switch never says "on" for something that cannot work.
 */
class SourceSwitches(private val c: AppController) {
    private val _prompt = MutableStateFlow<SourcePrompt?>(null)
    val prompt: StateFlow<SourcePrompt?> = _prompt

    private fun needsPermission(source: CaptureSource) = source == CaptureSource.SCREENSHOT && !ScreenshotWatcher.hasAccess(c.app)

    /** The person flipped a switch. [detail] goes into the consent record. */
    suspend fun set(source: CaptureSource, on: Boolean, detail: String) {
        if (on && needsPermission(source)) { _prompt.value = SourcePrompt.Explain(source); return }
        apply(source, on, detail)
    }

    private suspend fun apply(source: CaptureSource, on: Boolean, detail: String) {
        val isShots = source == CaptureSource.SCREENSHOT
        if (isShots && on) {
            // arms the job and notes "from now on" first; refused (for example no access after all) means the source stays off
            val armed = withContext(Dispatchers.IO) { ScreenshotWatcher.enable(c.app) }
            if (!armed) { c.message(R.string.msg_source_not_started); return }
        }
        val r = c.changeAndSay(null, R.string.msg_consent_failed) {
            consents.set(source.wire, on, detail)
            c.vault.mirrorConsents(this) // the copy the outside doors read, in the same step as the database
        }
        if (isShots && ((on && r !is Outcome.Ok) || (!on && r is Outcome.Ok))) withContext(Dispatchers.IO) { ScreenshotWatcher.disable(c.app) }
    }

    /** Android answered the permission request that [MainActivity] showed. [permanent]: it was refused and will not be asked again. */
    fun permissionResult(source: CaptureSource, granted: Boolean, permanent: Boolean) {
        _prompt.value = null
        c.scope.launch {
            if (granted) { apply(source, true, "switched on after photo access was allowed"); return@launch }
            c.message(R.string.msg_photo_denied)
            if (permanent) _prompt.value = SourcePrompt.Settings(source)
        }
    }

    /** The system will not show its request again for [source]: say where to allow it. */
    fun needsSettings(source: CaptureSource) { _prompt.value = SourcePrompt.Settings(source) }

    fun dismissPrompt() { _prompt.value = null }
}
