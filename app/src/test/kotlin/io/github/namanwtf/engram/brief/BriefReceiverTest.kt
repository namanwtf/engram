package io.github.namanwtf.engram.brief

import io.github.namanwtf.engram.core.brief.BriefKind
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        // the extras' switch (D300) is read by the alarm side too: preferences only
        for (file in alarmSide.map { File(dir, it) } + File(dir, "../extras/Extras.kt")) {
            val name = file.name
            val code = file.readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/**") || it.trimStart().startsWith("//") }.joinToString("\n")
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

    @Test fun aBriefPostedInTheSmallHoursIsSilent() {
        assertTrue(BriefNotifier.quiet(LocalTime.of(0, 5)))
        assertTrue(BriefNotifier.quiet(LocalTime.of(5, 59)))
        assertFalse(BriefNotifier.quiet(LocalTime.of(6, 0)))
        assertFalse(BriefNotifier.quiet(LocalTime.of(21, 30)))
    }

    @Test fun nothingIsArmedOrFiredWithoutAMemoryOrWhenPostingIsRefused() {
        // the receiver looks for the memory before it touches the digest; arm() before it arms anything
        val receiver = File(dir, "BriefReceiver.kt").readText()
        // and both look at the extra "Morning brief and night review" (D300) before anything else
        assertTrue(receiver.indexOf("if (!BriefAlarms.memoryExists(context) || !Extras.briefsOn(context)) { BriefAlarms.cancel(context); return BriefFire.Outcome.NotDue }") in 0 until receiver.indexOf("BriefDigests.of(context)"))
        val alarms = File(dir, "BriefAlarms.kt").readText()
        assertTrue(alarms.indexOf("if (!memoryExists(context) || !Extras.briefsOn(context) || !BriefNotifier.allowed(context)) { cancel(context); return }") in 0 until alarms.indexOf("setWindow("))
        // the receiver lets Android wait for its work and always says it is done
        assertTrue(receiver.contains("goAsync()") && receiver.contains("finally {") && receiver.contains("pending.finish()"))
    }
}
