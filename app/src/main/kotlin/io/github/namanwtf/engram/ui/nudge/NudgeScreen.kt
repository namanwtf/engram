package io.github.namanwtf.engram.ui.nudge

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.nudge.AgentErrorKind
import io.github.namanwtf.engram.core.nudge.AgentOutcome
import io.github.namanwtf.engram.core.nudge.PrepAction
import io.github.namanwtf.engram.core.nudge.Preparation
import io.github.namanwtf.engram.core.nudge.PrepStatus
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.nudge.NudgeAgent
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.SectionLabel
import io.github.namanwtf.engram.ui.common.SmallTitlePage
import io.github.namanwtf.engram.ui.theme.Spacing
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the screen shows: Atom is getting it ready, a brief it got ready, or it did not come back. */
private sealed interface NudgeUi {
    data object Working : NudgeUi
    data class Ready(val prep: Preparation) : NudgeUi
    /**
     * [approveAction]: Atom's own action to open for a one-time OK, when the stop was [AgentErrorKind.APPROVAL_REQUIRED] and Atom named one.
     * [providerPackage]: the Atom that answered, so the OK opens in the exact build (debug or release) Engram bound, not a fixed name.
     * [summary]: Atom's own words for a plain failure it chose to explain (a `prepared` status=failed with a summary) — cleaned, inert,
     * shown in place of the generic line so the person sees the one thing they can act on (D475).
     */
    data class Failed(val kind: AgentErrorKind, val approveAction: String? = null, val providerPackage: String? = null, val summary: String? = null) : NudgeUi
}

/**
 * The reminder a notification tap opens (D469). On open it asks Atom to get the reminder ready (`agent.prepare`) and reads back what it
 * made (`agent.prepared`), spec/cosmos-link-v1-memory.md sections 5.1 and 5.2, through [NudgeAgent] — one short binding, on demand, with
 * the person here to see it. While it waits it shows a plain "getting it ready"; the back arrow abandons the request (leaving the screen
 * cancels the call, and the transport drops the binding). Atom's brief is shown as plain, selectable text attributed to Atom, never run
 * as an instruction (6.8) and never on the lock screen (this screen is only ever reached unlocked). A reminder that is gone or has ended
 * closes the screen ([onGone]).
 *
 * This part serves the read path (a brief for a calendar event); the send path (`agent.act`, a single recipient) follows once there are
 * sendable sources.
 *
 * [onApprove] opens Atom's own screen for the one-time OK it asks for before it will help Engram (`approval_required`); the screen passes
 * it the package of the Atom that answered and the action Atom named, which [NudgeAgent]/the protocol has already checked is a plain action
 * name, and the shell starts that action in that package only. Passing the bound package (not a fixed name) is what makes the OK open on a
 * debug phone, where Atom is `…atom.debug`, as well as a release one. Left null in a preview or test.
 *
 * [onAllowCloud] turns on "Let Atom use online AI" when Atom has no on-device model and the person has so far allowed on-device only
 * (`cloud_refused`, -32011, D475). It routes through the same audited, owner-gated setting the Settings toggle uses (so the choice is
 * checked, logged and reversible). It is handed the screen's own `reAsk` and must run it only once the grant has actually succeeded —
 * the owner check can be an async prompt, so re-asking eagerly would re-prepare with the old on-device-only value and a cancelled check
 * must not re-ask. An explicit tap only, default off: nothing of the person's leaves without their say. Left null in a preview or test.
 */
@Composable
fun NudgeScreen(
    nudgeId: String, onBack: () -> Unit, onGone: () -> Unit,
    onApprove: ((providerPackage: String?, action: String) -> Unit)? = null,
    onAllowCloud: ((reAsk: () -> Unit) -> Unit)? = null,
    agent: NudgeAgent? = null,
) {
    val app = LocalContext.current.engram
    val worker = remember(nudgeId, agent) { agent ?: NudgeAgent(app) }
    var attempt by remember(nudgeId) { mutableIntStateOf(0) }
    var ui by remember(nudgeId) { mutableStateOf<NudgeUi>(NudgeUi.Working) }

    LaunchedEffect(nudgeId, attempt) {
        ui = NudgeUi.Working
        when (val p = worker.prepare(nudgeId)) {
            is AgentOutcome.Err -> { if (p.error.kind == AgentErrorKind.GONE) onGone() else ui = NudgeUi.Failed(p.error.kind, p.error.approveAction, p.error.providerPackage); return@LaunchedEffect }
            is AgentOutcome.Ok -> Unit
        }
        // Atom accepted it; read back until it is ready. Getting a brief ready takes real time — a cloud model is a few seconds, but a slow
        // on-device model running a background preparation can take well over two minutes (Atom holds `pending` up to its own limit) — so
        // poll patiently for up to PREPARED_BUDGET_MS, checking often at first and then backing off, and only then give up. The wait stays
        // on screen and the back arrow cancels it; one short binding per check, nothing prepared in the background.
        val startMs = SystemClock.elapsedRealtime()
        var wait = POLL_START_MS
        while (SystemClock.elapsedRealtime() - startMs < PREPARED_BUDGET_MS) {
            when (val r = worker.prepared(nudgeId)) {
                is AgentOutcome.Err -> { if (r.error.kind == AgentErrorKind.GONE) onGone() else ui = NudgeUi.Failed(r.error.kind, r.error.approveAction, r.error.providerPackage); return@LaunchedEffect }
                is AgentOutcome.Ok -> when (r.value.status) {
                    PrepStatus.READY -> { ui = NudgeUi.Ready(r.value); return@LaunchedEffect }
                    PrepStatus.FAILED, PrepStatus.EXPIRED -> { ui = NudgeUi.Failed(AgentErrorKind.FAILED, summary = r.value.summary); return@LaunchedEffect }
                    PrepStatus.PENDING -> { delay(wait); wait = (wait * 3 / 2).coerceAtMost(POLL_MAX_MS) }
                }
            }
        }
        ui = NudgeUi.Failed(AgentErrorKind.TIMEOUT) // still not ready after the budget; Try again reuses the same preparation (prepare is idempotent per reminder)
    }

    SmallTitlePage(title = stringResource(R.string.nudge_title), onBack = onBack) {
        when (val s = ui) {
            NudgeUi.Working -> Working()
            is NudgeUi.Ready -> Ready(s.prep, inCloud = app.prefs.aiAllowCloud)
            is NudgeUi.Failed -> Failed(
                s.kind, s.approveAction, s.providerPackage, s.summary, onApprove,
                // the person chose online AI: the shell turns it on the audited, owner-gated way; the re-ask ([attempt]++) is handed in as
                // the continuation and runs only once the grant actually succeeds (the owner check can be an async prompt), so the re-prepare
                // never races ahead with the old on_device_only, and a cancelled check never re-asks (D475)
                onAllowCloud = onAllowCloud?.let { request -> { request { attempt++ } } },
                onNotNow = onBack,
                onRetry = { attempt++ },
            )
        }
    }
}

/** The wait: a quiet spinner and one line, announced to TalkBack. The back arrow cancels it. */
@Composable
private fun Working() {
    Column(
        Modifier.fillMaxSize().padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically),
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.nudge_getting_ready),
            fontSize = 15.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Atom's draft — a message to send, or a brief to read, by its `action` (D477) — plain, selectable text attributed to Atom, shown but never acted on (6.8). */
@Composable
private fun Ready(prep: Preparation, inCloud: Boolean) {
    // Atom's draft is the thing to show: a message to send when `action` is "send", otherwise a brief to read (D477). Its `summary` is a
    // meta line about the draft, not for the person — it is kept for the failure case (the Failed path), where it is the one actionable line.
    val draft = prep.draft?.trim().orEmpty()
    val body = draft.ifBlank { prep.summary?.trim().orEmpty() } // a brief should carry a draft; fall back to the summary rather than show nothing
    if (body.isBlank()) { Failed(AgentErrorKind.BAD_RESPONSE, approveAction = null, providerPackage = null, summary = null, onApprove = null, onAllowCloud = null, onNotNow = null, onRetry = null); return }
    // only a real draft is a message to send; if we fell back to the summary, it is a meta line, never labelled as something to send
    val isSend = draft.isNotBlank() && prep.action == PrepAction.SEND
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val by = stringResource(if (inCloud) R.string.nudge_by_atom_cloud else R.string.nudge_by_atom)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(if (isSend) R.string.nudge_draft else R.string.nudge_brief))
            GroupCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer { Text(body, fontSize = 16.sp, lineHeight = 22.sp) }
                    Text(by, fontSize = 13.sp, color = muted)
                }
            }
        }
    }
}

/**
 * Atom did not come back — say so plainly, and offer the way forward that fits the reason. Cases: it needs a one-time OK
 * ([AgentErrorKind.APPROVAL_REQUIRED], not an error — point the person to Atom's own screen for it); it has no on-device model and the
 * person only allows on-device ([AgentErrorKind.CLOUD_REFUSED], -32011, D475 — offer to let Atom use its online AI, right here); it is not
 * set up at all (no way forward here); or it is a passing failure (offer to try again, and show Atom's own [summary] if it explained the
 * failure). "Try again" also follows the one-time OK, so the person can retry once they have allowed Engram in Atom.
 */
@Composable
private fun Failed(
    kind: AgentErrorKind,
    approveAction: String?,
    providerPackage: String?,
    summary: String?,
    onApprove: ((providerPackage: String?, action: String) -> Unit)?,
    onAllowCloud: (() -> Unit)?,
    onNotNow: (() -> Unit)?,
    onRetry: (() -> Unit)?,
) {
    val needsOk = kind == AgentErrorKind.APPROVAL_REQUIRED
    val needsCloud = kind == AgentErrorKind.CLOUD_REFUSED // no on-device model, and the person allows on-device only — offer online AI (D475)
    val noAtom = kind == AgentErrorKind.NO_PROVIDER || kind == AgentErrorKind.NOT_INSTALLED
    val slow = kind == AgentErrorKind.TIMEOUT // still working after the budget, not an error — Try again picks the same preparation back up
    // a plain failure Atom chose to explain: show its own words, cleaned and inert, in place of the generic line, attributed to Atom so it
    // does not read as Engram's own (D475, ask #1)
    val atomSaid = summary?.trim()?.takeIf { it.isNotBlank() }
    val reasonBy = stringResource(R.string.nudge_reason_by_atom)
    Column(Modifier.fillMaxSize().padding(top = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyState(
            icon = if (needsOk || needsCloud || noAtom || slow) Icons.Outlined.AutoAwesome else Icons.Outlined.ErrorOutline,
            title = stringResource(when { needsOk -> R.string.nudge_approval_title; needsCloud -> R.string.nudge_cloud_title; noAtom -> R.string.nudge_no_atom_title; slow -> R.string.nudge_slow_title; else -> R.string.nudge_failed_title }),
            body = when {
                needsOk -> stringResource(R.string.nudge_approval_body)
                needsCloud -> stringResource(R.string.nudge_cloud_body)
                noAtom -> stringResource(R.string.nudge_no_atom_body)
                slow -> stringResource(R.string.nudge_slow_body)
                else -> atomSaid?.let { "$it\n\n$reasonBy" } ?: stringResource(R.string.nudge_failed_body)
            },
        )
        if (needsOk && approveAction != null && onApprove != null) {
            TextButton(onClick = { onApprove(providerPackage, approveAction) }, modifier = Modifier.heightIn(min = Spacing.minTouch).padding(top = Spacing.s)) {
                Text(stringResource(R.string.nudge_open_atom))
            }
        }
        if (needsCloud && onAllowCloud != null) TextButton(onClick = onAllowCloud, modifier = Modifier.heightIn(min = Spacing.minTouch).padding(top = Spacing.s)) {
            Text(stringResource(R.string.nudge_allow_cloud))
        }
        if (needsCloud && onNotNow != null) TextButton(onClick = onNotNow, modifier = Modifier.heightIn(min = Spacing.minTouch).padding(top = Spacing.s)) {
            Text(stringResource(R.string.action_not_now))
        }
        if (!noAtom && !needsCloud && onRetry != null) TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = Spacing.minTouch).padding(top = Spacing.s)) {
            Text(stringResource(R.string.action_try_again))
        }
    }
}

/**
 * How long to keep reading back before giving up. A background preparation runs ahead of the person, so Atom gives a slow on-device model
 * up to ~150 s and answers `pending` until then (D478); the screen waits a little past that. A fast cloud model still returns in a few
 * seconds, so this only stretches the rare slow case rather than making every nudge feel slow.
 */
private const val PREPARED_BUDGET_MS = 160_000L
/** The first gap between checks, then it backs off up to [POLL_MAX_MS], so a quick result shows fast and a slow one does not hammer Atom. */
private const val POLL_START_MS = 1_500L
private const val POLL_MAX_MS = 5_000L
