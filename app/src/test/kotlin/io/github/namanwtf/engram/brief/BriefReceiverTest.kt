package io.github.namanwtf.engram.brief

import io.github.namanwtf.engram.core.brief.BriefKind
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The alarm's side never opens the memory (D163): the files it runs (the receiver, the live facts, the poster, the digest's file, the
 * preferences, the words and the alarms) name no vault, session, store or database. The core test of [io.github.namanwtf.engram.core.brief.BriefFire]
 * checks that its inputs are interfaces only.
 */
class BriefReceiverTest {
    private val dir = listOf(File("src/main/kotlin/io/github/namanwtf/engram/brief"), File("app/src/main/kotlin/io/github/namanwtf/engram/brief")).first { it.isDirectory }
    private val alarmSide = listOf("BriefReceiver.kt", "BriefLive.kt", "BriefNotifier.kt", "BriefDigests.kt", "BriefPrefs.kt", "ResourceBriefPhrases.kt", "BriefAlarms.kt")

    @Test fun theAlarmSideNeverReachesTheMemory() {
        val forbidden = listOf(
            Regex("""\bVault\b"""), Regex("""\.vault\b(?!\.KeystoreWrapper)"""), Regex("""\bsession\b""", RegexOption.IGNORE_CASE),
            Regex("""\bMemoryStore\b"""), Regex("""\bSqlCipher"""), Regex("""\bSqlDb\b"""), Regex("""\.engram\.(?:vault\.(?!KeystoreWrapper\b)|store\b)"""), Regex("""context\.engram\b"""),
            Regex("""\bBriefs\."""), Regex("""core\.store\."""),
        )
        for (name in alarmSide) {
            val code = File(dir, name).readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/**") || it.trimStart().startsWith("//") }.joinToString("\n")
            for (r in forbidden) assertTrue(r.find(code) == null, "$name must not use ${r.pattern}: ${r.find(code)?.value}")
        }
        // the only thing the receiver builds is BriefFire, from interfaces
        val receiver = File(dir, "BriefReceiver.kt").readText()
        assertTrue("BriefFire(BriefDigests.of(context), BriefLive(context), prefs, BriefNotifier(context), ResourceBriefPhrases(context.resources))" in receiver)
    }

    @Test fun aPostedBriefLeavesOnlyItsKindDateAndCountForTheActivityLog() {
        val n = BriefPrefs.AuditNote(BriefKind.NIGHT, LocalDate.of(2026, 12, 14), 1_797_000_000_000L, 4)
        assertEquals("night,2026-12-14,1797000000000,4", n.encode())
        assertEquals(n, BriefPrefs.AuditNote.decode(n.encode()))
        assertNull(BriefPrefs.AuditNote.decode("evening,2026-12-14,1,1"))
        assertNull(BriefPrefs.AuditNote.decode("garbage"))
    }

    @Test fun eachBriefHasItsOwnRequestCodeInTheProgramsBlock() {
        assertEquals(4225, BriefAlarms.REQUEST_MORNING)
        assertEquals(4226, BriefAlarms.REQUEST_NIGHT)
        assertTrue(BriefNotifier.notificationId(BriefKind.MORNING) != BriefNotifier.notificationId(BriefKind.NIGHT))
    }
}
