package io.github.namanwtf.engram.ui.privacy

import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.store.AuditAction
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test fun recentReadsAreOtherAppsAndAisOnlyNewestFirstAndCapped() {
        fun row(id: Long, actor: String) = AuditEntry(id, 100 - id, actor, AuditAction.SEARCH, DataClass.READ_GENERAL, "", 1, true)
        val log = listOf(row(1, "io.github.cosmos.atom"), row(2, "user"), row(3, "engram"), row(4, "com.example.notes")) +
            (5L..20L).map { row(it, "io.github.cosmos.atom") }
        val shown = accessActivity(log)
        assertEquals(ACCESS_ROWS, shown.size)
        assertEquals(listOf(1L, 4L, 5L), shown.take(3).map { it.id }, "the person's own changes and Engram's are not reads")
        assertTrue(accessActivity(log.take(3)).map { it.actor } == listOf("io.github.cosmos.atom"))
    }
}
