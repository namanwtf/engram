package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.brief.BriefLive
import io.github.namanwtf.engram.brief.BriefPrefs
import io.github.namanwtf.engram.brief.Briefs
import io.github.namanwtf.engram.brief.ResourceBriefPhrases
import io.github.namanwtf.engram.core.brief.Brief
import io.github.namanwtf.engram.core.brief.BriefAssembler
import io.github.namanwtf.engram.core.brief.BriefContext
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefLine
import io.github.namanwtf.engram.core.brief.BriefSchedule
import io.github.namanwtf.engram.core.brief.BriefSettings
import io.github.namanwtf.engram.core.brief.BriefWords
import io.github.namanwtf.engram.core.brief.Fix
import io.github.namanwtf.engram.core.brief.LineRef
import io.github.namanwtf.engram.core.brief.PromiseFixes
import io.github.namanwtf.engram.core.brief.QuietSource
import io.github.namanwtf.engram.core.health.HealthCheck
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.setup.HealthSignals
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.labelRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** One line of the Brief screen: what it says, why it is there, and what it lets the person do. */
data class BriefRow(val line: BriefLine, val text: String, val why: String)

sealed interface BriefLoad {
    data object Loading : BriefLoad
    data object Failed : BriefLoad
    data class Ready(val brief: Brief, val rows: List<BriefRow>) : BriefLoad
}

/**
 * The Brief screen (D164): the morning brief or the night review composed live from the open memory, calls included (it is Engram's
 * own screen), each line with its reason, a way to its source and its corrections, which go through the calls the rest of the app uses.
 * Also the briefs' settings (D160), kept in plain preferences.
 */
class BriefModel(private val c: AppController, private val scope: CoroutineScope) {
    private val _settings = MutableStateFlow(BriefPrefs(c.app).settings)
    val settings: StateFlow<BriefSettings> = _settings

    /** The brief of now: the morning one until 16:00, the night one after, the night before until 03:00. */
    fun current(): Pair<BriefKind, LocalDate> = BriefSchedule.current(Format.clock.millis(), Format.clock.zone)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun brief(kind: BriefKind, date: LocalDate): Flow<BriefLoad> = c.version.mapLatest {
        val app = c.app
        val now = Format.clock.millis()
        val zone = Format.clock.zone
        // Android's answers first, outside the store's lock: reminders, the health signals, the backup's preferences
        val android = withContext(Dispatchers.IO) {
            Triple(
                runCatching { Reminders.book(app).all() }.getOrDefault(emptyMap()),
                if (kind == BriefKind.MORNING) runCatching { HealthSignals.read(app, c.vault.pendingInbox.value).signals }.getOrNull() else null,
                if (kind == BriefKind.MORNING) BriefLive(app).backup(now) else null,
            )
        }
        val (reminders, signals, backup) = android
        val report = signals?.let { s -> (c.attempt { HealthCheck(this).report(s, now) } as? Outcome.Ok)?.value }
        val quiet: List<QuietSource> = withContext(Dispatchers.IO) {
            val labels = report?.problems.orEmpty().filterIsInstance<HealthProblem.Quiet>().mapNotNull { it.app }.associateWith { HealthSignals.appLabel(app, it) }
            BriefAssembler.quietOf(report) { source, pkg -> pkg?.let { labels[it] ?: it } ?: app.getString(CaptureSource.parse(source).labelRes()) }
        }
        val r = c.attempt {
            val ctx = BriefContext(now, zone, date, includeLocal = true, reminders = reminders, quiet = quiet, backup = backup)
            BriefAssembler(this, Briefs.feeds(app, this)).assemble(kind, ctx)
        }
        when (r) {
            is Outcome.Ok -> {
                val p = ResourceBriefPhrases(app.resources)
                BriefLoad.Ready(r.value, r.value.lines.map { BriefRow(it, BriefWords.line(it, p, now, zone, max = Int.MAX_VALUE), BriefWords.why(it.why, p, now, zone)) })
            }
            is Outcome.Failed -> BriefLoad.Failed
            Outcome.Locked -> BriefLoad.Loading
        }
    }

    /** A correction in place (D164), through the store calls the rest of the app uses; Undo where Home offers it. */
    fun fix(line: BriefLine, fix: Fix) {
        scope.launch {
            when (fix) {
                Fix.NOT_IMPORTANT -> {
                    val cand = line.candidate ?: return@launch
                    when (val o = c.change { matters.record(cand, Signal.LESS) }) {
                        is Outcome.Ok -> {
                            val id = o.value ?: return@launch c.message(R.string.msg_action_failed)
                            c.emit(UiEvent.Undoable(R.string.msg_brief_less) { scope.launch { c.change { matters.undoEvent(id) } } })
                        }
                        is Outcome.Failed -> c.message(R.string.msg_action_failed)
                        Outcome.Locked -> Unit
                    }
                }
                Fix.DONE -> when (val ref = line.ref) {
                    // a reminder for today is "done": it is cancelled, as on the item's own screen
                    is LineRef.Item -> {
                        withContext(Dispatchers.IO) { Reminders.cancel(c.app, listOf(ref.itemId)) }
                        c.changed(); c.message(R.string.msg_brief_done)
                    }
                    is LineRef.Promise -> c.changeAndSay(R.string.msg_brief_done, R.string.msg_action_failed) { PromiseFixes.done(this, ref.commitmentId) }
                    is LineRef.Loop -> loopFix(R.string.msg_brief_done) { loops.done(ref.loopId) }
                    else -> Unit
                }
                Fix.NOT_A_LOOP -> when (val ref = line.ref) {
                    is LineRef.Promise -> c.changeAndSay(R.string.msg_brief_not_loop, R.string.msg_action_failed) { PromiseFixes.notAPromise(this, ref.commitmentId) }
                    is LineRef.Loop -> loopFix(R.string.msg_brief_not_loop) { loops.notALoop(ref.loopId) }
                    else -> Unit
                }
                Fix.SNOOZE -> when (val ref = line.ref) {
                    // back tomorrow morning (the open loops page's "Tomorrow" of part 7 is gone, D340)
                    is LineRef.Loop -> {
                        val zone = Format.clock.zone
                        val tomorrow = java.time.Instant.ofEpochMilli(Format.clock.millis()).atZone(zone).toLocalDate().plusDays(1)
                        loopFix(R.string.msg_brief_snoozed) { loops.snooze(ref.loopId, snoozeUntil(tomorrow, zone)) }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** A loop's correction through part 7's `OpenLoops`; false (the loop was closed meanwhile) says it failed. */
    private suspend fun loopFix(ok: Int, block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Boolean) {
        when (val r = c.change(block)) {
            is Outcome.Ok -> c.message(if (r.value) ok else R.string.msg_action_failed)
            is Outcome.Failed -> c.message(R.string.msg_action_failed)
            Outcome.Locked -> Unit
        }
    }

    fun retry() = c.changed()

    /** New settings: saved, the alarms armed, the digest made again from the open memory. */
    fun save(s: BriefSettings) {
        _settings.value = s
        scope.launch { withContext(Dispatchers.IO) { Briefs.save(c.app, s) { c.vault.refreshBriefAsync() } } }
    }

    companion object {
        /** A snooze ends on the morning of the day picked (06:00, as "tomorrow morning" of a pause, D146). */
        fun snoozeUntil(day: java.time.LocalDate, zone: java.time.ZoneId): Long = day.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()
    }
}
