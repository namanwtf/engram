package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefReceiver
import io.github.namanwtf.engram.brief.Briefs
import io.github.namanwtf.engram.extras.Extras
import io.github.namanwtf.engram.extras.ExtrasMigration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The two extras (D300, D301): whether each is on. */
data class ExtrasState(val briefs: Boolean = false, val matters: Boolean = false)

/**
 * Settings, Extras. Turning one on or off takes effect at once and is a row of the activity log (which extra, on or off; nothing else).
 * Off stops it, and keeps what it knows: the briefs' alarms are cancelled and a brief on screen goes; What matters stops counting.
 */
class ExtrasModel(private val c: AppController, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ExtrasState> = _state

    private fun read() = ExtrasState(Extras.briefsOn(c.app), Extras.mattersOn(c.app))

    // read again whenever the memory changes: a restore from an export can turn What matters back on behind this model
    init { scope.launch { c.version.collect { _state.value = read() } } }

    fun setBriefs(on: Boolean) {
        c.prefs.extraBriefs = on
        _state.value = read()
        scope.launch {
            withContext(Dispatchers.IO) {
                if (on) { Briefs.invalidate(c.app); BriefReceiver.armLater(c.app); c.vault.refreshBriefAsync() }
                else { BriefAlarms.cancel(c.app); Briefs.cancelShown(c.app); Briefs.invalidate(c.app) }
            }
            c.change { audit.log("user", ExtrasMigration.AUDIT_ACTION, "none", ExtrasMigration.detail("briefs", on)) }
        }
    }

    fun setMatters(on: Boolean) {
        c.prefs.extraMatters = on
        _state.value = read()
        // the store is told at once; the next opening reads the same from the preferences
        scope.launch { c.change { matters.enabled = on; audit.log("user", ExtrasMigration.AUDIT_ACTION, "none", ExtrasMigration.detail("matters", on)) } }
    }
}
