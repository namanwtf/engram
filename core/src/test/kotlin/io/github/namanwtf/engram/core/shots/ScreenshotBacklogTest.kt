package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.health.HealthCheck
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.SystemSignals
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D191: every screenshot read within a week; the newest first, then the backlog; five days of waiting is said. */
class ScreenshotBacklogTest {
    private val now = 1_800_000_000_000L
    private fun q(id: String, sinceDaysAgo: Double, takenDaysAgo: Double = sinceDaysAgo) =
        QueuedRead(id, now - (sinceDaysAgo * DAY).toLong(), now - (takenDaysAgo * DAY).toLong())

    @Test fun freshWorkGoesFirstNewestFirstThenTheBacklogLongestWaitingFirst() {
        val jobs = listOf(
            q("old3", 3.0), q("fresh1", 1.0), q("old6", 6.0), q("fresh0", 0.1), q("old4", 4.0),
            // came in an hour ago, but was taken nine days ago (the phone stopped the watcher): fresh, ordered by when it was taken
            q("late", 0.04, takenDaysAgo = 9.0),
        )
        assertEquals(listOf("fresh0", "fresh1", "late", "old6", "old4", "old3"), ScreenshotBacklog.order(jobs, now))
    }

    @Test fun theOrderIsStableForTies() {
        val jobs = listOf(q("b", 3.0), q("a", 3.0), q("d", 0.5), q("c", 0.5))
        assertEquals(listOf("c", "d", "a", "b"), ScreenshotBacklog.order(jobs, now))
        assertEquals(emptyList(), ScreenshotBacklog.order(emptyList(), now))
    }

    @Test fun theStoreQueueFollowsTheOrderAndTheOcrRunUsesIt() {
        val s = ShotsFixture()
        val old = s.shot(6.0, text = null)
        val older = s.shot(8.0, text = null)
        val fresh = s.shot(0.5, text = null)
        val newest = s.shot(0.1, text = null)
        s.shot(3.0) // read already: not queued
        val photo = s.shot(1.0, text = null, source = CaptureSource.SHARE, kind = ItemKind.PHOTO) // a shared picture is read too
        assertEquals(listOf(newest, fresh, photo, older, old), ScreenshotBacklog(s.store).queue())
    }

    @Test fun fiveDaysOfWaitingIsLateAndOnlyScreenshotsCount() {
        val s = ShotsFixture()
        val b = ScreenshotBacklog(s.store)
        assertEquals(Backlog.NONE, b.backlog())
        s.shot(4.9, text = null)
        s.shot(1.0, text = null, source = CaptureSource.SHARE, kind = ItemKind.PHOTO)
        assertEquals(Backlog(1, 0, s.now - (4.9 * DAY).toLong()), b.backlog())
        val late = s.shot(5.0, text = null)
        val later = s.shot(6.5, text = null)
        val r = b.backlog()
        assertEquals(3, r.waiting); assertEquals(2, r.overdue); assertTrue(r.late)
        assertEquals(s.now - (6.5 * DAY).toLong(), r.oldestSince)
        assertEquals(s.now - 5 * DAY, b.waitingSince(late))
        // read: no longer waiting
        s.read(later, "done")
        assertNull(b.waitingSince(later))
        assertEquals(Backlog(2, 1, s.now - 5 * DAY), b.backlog())
        // a job that gave up is not waiting (the item says it failed)
        s.store.failJob(late, MemoryStore.JOB_OCR, "broken")
        assertEquals(Backlog(1, 0, s.now - (4.9 * DAY).toLong()), b.backlog())
    }

    @Test fun theHealthReportSaysItAfterFiveDaysWithReadNowOrTheModels() {
        val s = ShotsFixture()
        s.shot(2.0, text = null)
        assertTrue(HealthCheck(s.store).report(SystemSignals()).problems.none { it is HealthProblem.TextWaiting })
        s.shot(5.5, text = null)
        s.shot(7.5, text = null)
        val p = HealthCheck(s.store).report(SystemSignals(ocrReady = true)).problems.filterIsInstance<HealthProblem.TextWaiting>().single()
        assertEquals(2, p.count); assertEquals(3, p.total); assertEquals(s.now - (7.5 * DAY).toLong(), p.since)
        assertEquals(HealthFix.READ_NOW, p.fix)
        val noModels = HealthCheck(s.store).report(SystemSignals(ocrReady = false)).problems.filterIsInstance<HealthProblem.TextWaiting>().single()
        assertEquals(HealthFix.MODELS, noModels.fix)
    }

    @Test fun waitingTextComesAfterStoppedJobsAndBeforeQuietSources() {
        val s = ShotsFixture()
        s.shot(6.0, text = null)
        val signals = SystemSignals(
            accessMissing = setOf(CaptureSource.SCREENSHOT.wire),
            ocrReady = true,
        )
        val problems = HealthCheck(s.store).report(signals).problems
        assertTrue(problems.first() is HealthProblem.AccessLost, problems.toString())
        assertTrue(problems.any { it is HealthProblem.TextWaiting })
        assertTrue(problems.indexOfFirst { it is HealthProblem.TextWaiting } > problems.indexOfFirst { it is HealthProblem.AccessLost })
    }
}
