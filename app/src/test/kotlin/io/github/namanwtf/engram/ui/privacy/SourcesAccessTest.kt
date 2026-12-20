package io.github.namanwtf.engram.ui.privacy

import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.ui.state.ACCESS_ACTIONS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Sources and Apps and AIs pick out of the health report and the log (D422). */
class SourcesAccessTest {
    @Test fun sourcesShowsWhatStoppedButNotTheScreenshotsTextWhichHasItsOwnGroup() {
        val access = HealthProblem.AccessLost("a", "notification")
        val job = HealthProblem.JobStopped("j", "ocr", 1L, overdue = true)
        val report = HealthReport(
            at = 0, sources = emptyList(),
            problems = listOf(access, HealthProblem.TextWaiting("w", 3, 10, 0, canRead = true), job, HealthProblem.TextFailed("f", 1, canRead = true)),
        )
        assertEquals(listOf(access, job), sourceProblems(report))
        assertTrue(sourceProblems(null).isEmpty(), "not checked yet: nothing shown")
    }

    private fun row(id: Long, actor: String, action: String, dataClass: String = DataClass.READ_GENERAL, allowed: Boolean = true) =
        AuditEntry(id, 1_000 - id, actor, action, dataClass, "", 1, allowed)

    @Test fun recentReadsNeverShowThePersonsOwnRows() {
        // newest first, as the log is read: the person's own captures are logged with their SOURCE as the actor (MemoryStore)
        val log = listOf(
            row(30, "screenshot", "write", "personal"),
            row(29, "calendar", "forget", "item"),
            row(28, "notification", "capture_refused", "notification"),
            row(27, "share", "update", "personal"),
            row(26, "user", "link_revoked", "all"),
            row(25, "engram", "extra_set", "none"),
            row(24, "com.example.notes", AuditAction.SEARCH),
            row(23, "after_screenshot", "write", "personal"),
            row(22, "com.example.notes", AuditAction.READ),
            row(21, "com.example.notes", AuditAction.CAPTURE, DataClass.WRITE), // an app that added a note read nothing
            row(20, "com.example.notes", AuditAction.REFUSED, DataClass.WRITE, allowed = false), // a refused write read nothing
            row(19, "io.github.cosmos.atom", AuditAction.REFUSED, DataClass.READ_SENSITIVE, allowed = false), // an app turned away
            row(18, "io.github.cosmos.atom", AuditAction.AI_GENERATE, "on_device_only"),
        )
        assertEquals(listOf(24L, 22L, 19L, 18L), accessActivity(log).map { it.id })
        for (own in log.filter { it.actor !in setOf("com.example.notes", "io.github.cosmos.atom") }) assertFalse(isAppAccess(own), own.toString())
        assertTrue(accessActivity(log.take(6)).isEmpty(), "a log of only the person's own rows shows no reads")
    }

    @Test fun recentReadsAreNewestFirstAndCapped() {
        // captures between them do not count towards the cap
        val log = (40L downTo 1L).map { if (it % 2 == 0L) row(it, "screenshot", "write", "personal") else row(it, "io.github.cosmos.atom", AuditAction.GET) }
        val shown = accessActivity(log)
        assertEquals(ACCESS_ROWS, shown.size)
        assertEquals((39L downTo 25L step 2).toList(), shown.map { it.id })
        assertTrue(shown.all { it.action == AuditAction.GET })
    }

    @Test fun theModelReadsEveryActionRecentReadsShows() {
        // the model reads these actions apart from the log; every one a row may need to show is among them
        for (a in AuditAction.reads + AuditAction.REFUSED) assertTrue(a in ACCESS_ACTIONS, a)
        assertTrue("write" !in ACCESS_ACTIONS && "capture_refused" !in ACCESS_ACTIONS && "forget" !in ACCESS_ACTIONS)
    }
}
