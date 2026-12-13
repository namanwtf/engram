package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.people.LoopFilter
import io.github.namanwtf.engram.core.people.LoopGroup
import io.github.namanwtf.engram.core.people.LoopSide
import io.github.namanwtf.engram.core.people.OpenLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The open loops screen (D180): both tabs, grouped by person, in order. */
data class LoopsState(
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val iOwe: List<LoopGroup> = emptyList(),
    val owedToMe: List<LoopGroup> = emptyList(),
) {
    val iOweCount: Int get() = iOwe.sumOf { it.loops.size }
    val owedCount: Int get() = owedToMe.sumOf { it.loops.size }
}

/** What can be done with a loop, wherever it is shown (the open loops screen, a person page). Nothing here sends anything. */
interface LoopActions {
    fun done(loop: OpenLoop)
    fun notALoop(loop: OpenLoop)
    fun snooze(loop: OpenLoop, day: LocalDate)
    fun stillOpen(loop: OpenLoop)
    /** An owed reply: the app it came from, by its own launch screen (an explicit intent, resolved first). */
    fun openApp(loop: OpenLoop)
}

class LoopsModel(private val c: AppController, private val scope: CoroutineScope) : LoopActions {

    /**
     * Read again when the memory changes, but not at every change: a burst of captures while Home is open (a busy chat) waits until it
     * settles for [SETTLE_MS], and a newer change cancels the read in progress. The first read is at once.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<LoopsState> = c.version.withIndex().mapLatest { (n, _) ->
        if (n > 0) delay(SETTLE_MS)
        // Engram's own screen: the missed calls too (D181)
        when (val r = c.attempt { loops.list(filter = LoopFilter(includeLocal = true)) }) {
            is Outcome.Ok -> {
                val groups = r.value
                LoopsState(
                    loaded = true,
                    iOwe = groups.copy(loops = groups.loops.filter { it.side == LoopSide.I_OWE }).byPerson(),
                    owedToMe = groups.copy(loops = groups.loops.filter { it.side == LoopSide.OWED_TO_ME }).byPerson(),
                )
            }
            is Outcome.Failed -> LoopsState(failed = true)
            Outcome.Locked -> LoopsState()
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), LoopsState())

    fun retry() = c.changed()

    override fun done(loop: OpenLoop) = act(R.string.msg_loop_done) { loops.done(loop.id) }

    override fun notALoop(loop: OpenLoop) = act(R.string.msg_loop_not) { loops.notALoop(loop.id) }

    override fun stillOpen(loop: OpenLoop) = act(R.string.msg_loop_kept) { loops.stillOpen(loop.id) }

    override fun snooze(loop: OpenLoop, day: LocalDate) {
        val until = snoozeUntil(day, ZoneId.systemDefault())
        scope.launch {
            val r = c.change { loops.snooze(loop.id, until) }
            when {
                r is Outcome.Ok && r.value -> c.message(R.string.msg_loop_snoozed, io.github.namanwtf.engram.ui.common.Format.dateTime(until))
                r is Outcome.Failed || (r is Outcome.Ok && !r.value) -> c.message(R.string.msg_action_failed)
                else -> Unit
            }
        }
    }

    override fun openApp(loop: OpenLoop) {
        val pkg = loop.app?.takeIf { it.isNotBlank() } ?: return
        c.emit(UiEvent.OpenApp(pkg))
    }

    private fun act(ok: Int, block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Boolean) {
        scope.launch {
            when (val r = c.change(block)) {
                is Outcome.Ok -> c.message(if (r.value) ok else R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    companion object {
        const val SETTLE_MS = 400L

        /** A snooze ends on the morning of the day picked (06:00, as "tomorrow morning" of a pause, D146). */
        fun snoozeUntil(day: LocalDate, zone: ZoneId): Long = day.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()

        /** The quick choices: tomorrow, in three days, a week from today. */
        fun quickDays(now: Long, zone: ZoneId): List<LocalDate> {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return listOf(today.plusDays(1), today.plusDays(3), today.plusDays(7))
        }
    }
}
