package io.github.namanwtf.engram.nudge

import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.ai.AiPrivacy
import io.github.namanwtf.engram.core.nudge.AgentError
import io.github.namanwtf.engram.core.nudge.AgentErrorKind
import io.github.namanwtf.engram.core.nudge.AgentOutcome
import io.github.namanwtf.engram.core.nudge.EventSignal
import io.github.namanwtf.engram.core.nudge.NudgeState
import io.github.namanwtf.engram.core.nudge.NudgeTemplates
import io.github.namanwtf.engram.core.nudge.Prepared
import io.github.namanwtf.engram.core.nudge.Preparation
import io.github.namanwtf.engram.link.AgentClient
import kotlinx.serialization.json.JsonObject

/**
 * Asks Atom to prepare a reminder, and reads back what it made (spec/cosmos-link-v1-memory.md sections 5.1, 5.2). Engram prepares **on
 * tap** — when the person opens a posted reminder after unlock — not ahead of time: one short binding, on demand, with the person there to
 * see it, and nothing bound for a reminder they never look at. Engram is a locked memory until it is unlocked anyway, so there is no
 * background pass to prepare into.
 *
 * The data the call carries is rebuilt from the live memory each time, never stored on the nudge row (6.9): the reminder's own signal
 * ([EventSignal], the same the Link serves) and the fixed per-kind title and instruction ([NudgeTemplates], no captured text). `privacy`
 * is `allow_cloud` only when the person turned on "Let Atom use online AI", else `on_device_only` (5.1).
 *
 * The transport ([AgentClient]) finds and verifies Atom, binds for the one call, and abandons it if the person backs out; this class adds
 * no trust of its own. The store work (load the nudge and its event, write Atom's `preparedId`) is done under the store lock, the binder
 * call strictly outside it. A reminder that is gone, already ended, or whose event no longer exists yields [AgentErrorKind.GONE] — there
 * is nothing to prepare. This class does not post, send (`agent.act`), or decide fatigue; the caller does, after the person acts.
 */
class NudgeAgent(private val app: EngramApp, private val client: AgentClient = AgentClient(app)) {

    private class Loaded(val kind: String, val title: String, val instruction: String, val signal: JsonObject)

    /** Under the store lock: the nudge (still open), its live event signal, and the fixed wording — or null if there is nothing to prepare. */
    private fun load(nudgeId: String): Loaded? {
        val session = app.vault.session ?: return null
        return synchronized(session.store.lock) {
            if (app.vault.session !== session) return null // locked (or re-opened) while we waited for the lock
            val store = session.store
            val n = store.nudges.get(nudgeId) ?: return null
            if (n.state != NudgeState.POSTED && n.state != NudgeState.PENDING) return null // over: nothing to prepare
            val events = store.eventsBetween(n.at, n.at + 1, SCAN)
            val extras = store.eventExtras(events.map { it.id })
            val signal = events.map { EventSignal.of(it, extras[it.id]) }
                .firstOrNull { it.id == n.signalId }?.json() ?: return null // its event is forgotten or changed
            val title = NudgeTemplates.titleFor(n.kind) ?: return null // never a kind Engram keeps off the Link (place)
            val instruction = NudgeTemplates.instructionFor(n.kind) ?: return null
            Loaded(n.kind, title, instruction, signal)
        }
    }

    /**
     * Asks Atom to prepare the reminder (`agent.prepare`), and on success writes down its `preparedId`. The person is shown a plain
     * "getting it ready" state while this runs and may cancel, which abandons the request before anything is sent.
     */
    suspend fun prepare(nudgeId: String): AgentOutcome<Prepared> {
        val l = load(nudgeId) ?: return AgentOutcome.Err(AgentError(AgentErrorKind.GONE))
        val privacy = if (app.prefs.aiAllowCloud) AiPrivacy.ALLOW_CLOUD else AiPrivacy.ON_DEVICE_ONLY
        val out = client.prepare(nudgeId, l.kind, l.title, l.instruction, l.signal, privacy = privacy)
        if (out is AgentOutcome.Ok) markPrepared(nudgeId, out.value.preparedId)
        return out
    }

    /**
     * Reads back what Atom made for an already-prepared reminder (`agent.prepared`). [AgentErrorKind.GONE] if the reminder was never
     * prepared or has since ended. Atom's `summary`/`draft` come back as untrusted text for the caller to show plainly, never acted on.
     */
    suspend fun prepared(nudgeId: String): AgentOutcome<Preparation> {
        val preparedId = preparedId(nudgeId) ?: return AgentOutcome.Err(AgentError(AgentErrorKind.GONE))
        return client.prepared(preparedId)
    }

    private fun markPrepared(nudgeId: String, preparedId: String) {
        val session = app.vault.session ?: return
        synchronized(session.store.lock) {
            if (app.vault.session !== session) return
            session.store.nudges.markPrepared(nudgeId, preparedId)
        }
    }

    /** Atom's `preparedId` for a reminder that is still open, or null when it is gone, has ended, or was never prepared (so [prepared] is GONE then). */
    private fun preparedId(nudgeId: String): String? {
        val session = app.vault.session ?: return null
        return synchronized(session.store.lock) {
            if (app.vault.session !== session) return@synchronized null
            val n = session.store.nudges.get(nudgeId) ?: return@synchronized null
            if (n.state != NudgeState.POSTED && n.state != NudgeState.PENDING) null else n.preparedId
        }
    }

    private companion object {
        /** Events that share one start millisecond; the matching one is picked by signal id. Well above any real same-instant count. */
        const val SCAN = 64
    }
}
