package io.github.namanwtf.engram.core.model

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.db.queryOne
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The Captures tab's tiles (D330): the rule in Kotlin and its SQL say the same for every kind from every source. */
class CaptureKindTest {
    @Test fun theSqlAndTheRuleAgreeForEveryKindAndSource() {
        val db = JdbcSqlDb.migrated(null)
        db.execute("CREATE TABLE t(kind TEXT NOT NULL, source TEXT NOT NULL)")
        for (k in ItemKind.entries) for (s in CaptureSource.entries) {
            db.execute("DELETE FROM t")
            db.execute("INSERT INTO t(kind, source) VALUES(?, ?)", listOf(k.wire, s.wire))
            val bySql = CaptureKind.entries.filter { c -> db.queryOne("SELECT COUNT(*) FROM t WHERE ${c.where}") { it.getLong(0) } == 1L }
            assertEquals(listOfNotNull(CaptureKind.of(k, s)), bySql, "$k from $s")
        }
    }

    @Test fun eachKindLandsWhereThePersonExpects() {
        assertEquals(CaptureKind.SCREENSHOTS, CaptureKind.of(ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT))
        assertEquals(CaptureKind.PICTURES, CaptureKind.of(ItemKind.PHOTO, CaptureSource.SHARE)) // a shared picture is a picture
        assertEquals(CaptureKind.VOICE, CaptureKind.of(ItemKind.VOICE, CaptureSource.VOICE))
        assertEquals(CaptureKind.VOICE, CaptureKind.of(ItemKind.MEETING, CaptureSource.VOICE)) // a meeting counts as voice (D451)
        assertEquals(CaptureKind.NOTES, CaptureKind.of(ItemKind.NOTE, CaptureSource.MANUAL))
        assertEquals(CaptureKind.NOTES, CaptureKind.of(ItemKind.WEB, CaptureSource.CLIPBOARD))
        assertEquals(CaptureKind.SHARED, CaptureKind.of(ItemKind.WEB, CaptureSource.SHARE))
        assertEquals(CaptureKind.SHARED, CaptureKind.of(ItemKind.MESSAGE, CaptureSource.NOTIFICATION))
        assertEquals(CaptureKind.SHARED, CaptureKind.of(ItemKind.NOTE, CaptureSource.LINK))
        assertNull(CaptureKind.of(ItemKind.CALL, CaptureSource.CALL_LOG))
        assertNull(CaptureKind.of(ItemKind.STAY, CaptureSource.PLACES))
        assertNull(CaptureKind.of(ItemKind.EVENT, CaptureSource.CALENDAR))
    }

    @Test fun theGroupsAddUpIntoTheirTilesAndCallsCountInNone() {
        val groups = listOf(
            Triple("screenshot", "screenshot", 100L), Triple("screenshot", "share", 8L), Triple("photo", "camera", 12L),
            Triple("note", "manual", 30L), Triple("web", "clipboard", 10L), Triple("web", "share", 20L), Triple("message", "notification", 11L),
            Triple("call", "call_log", 214L), Triple("stay", "places", 38L), Triple("event", "calendar", 5L),
        )
        assertEquals(
            mapOf(CaptureKind.SCREENSHOTS to 108L, CaptureKind.PICTURES to 12L, CaptureKind.NOTES to 40L, CaptureKind.SHARED to 31L),
            CaptureKind.tally(groups),
        )
    }
}
