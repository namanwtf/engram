package io.github.namanwtf.engram.core.brief

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DigestPolicyTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val date = LocalDate.of(2026, 12, 14)
    private val at = ZonedDateTime.of(2026, 12, 14, 7, 30, 0, 0, zone).toInstant().toEpochMilli()
    private val p = BriefPhrases.English

    private fun morning(vararg lines: BriefLine) = Brief(BriefKind.MORNING, date, at, lines.toList())

    @Test fun linesAreCappedInCountAndLengthAndLoopsAtThree() {
        val loops = (1..6).map { line(LineKind.LOOP, "send the quarterly numbers to the whole finance team before the review $it", who = "Asha Sharma", loopKind = BriefLoopKind.REPLY_OWED) }
        val promises = (1..2).map { line(LineKind.PROMISE_DUE, "call the landlord about the deposit and the broken window $it", who = "Ravi") }
        val part = DigestPolicy.part(morning(*(promises + loops).toTypedArray()), BriefMode.LINES, p, zone, at)
        assertEquals(DigestPolicy.MAX_LINES, part.lines.size)
        assertTrue(part.lines.all { it.length <= BriefWords.MAX_CHARS }, part.lines.joinToString("\n"))
        assertEquals(3, part.lines.count { it.startsWith("Reply to") })
        assertTrue(part.lines[0].startsWith("Due today: call the landlord") && part.lines[0].endsWith("…, for Ravi"), part.lines[0])
        assertEquals(6, part.counts[DigestCounts.LOOPS])
        assertEquals(2, part.counts[DigestCounts.PROMISES_DUE])
    }

    @Test fun nothingFromCallsOrPlacesReachesTheDigestNotEvenACount() {
        val missed = line(LineKind.LOOP, "", who = "Ravi Kumar", localOnly = true, loopKind = BriefLoopKind.MISSED_CALL, count = 2)
        val reply = line(LineKind.LOOP, "are we on for Friday?", who = "Asha", loopKind = BriefLoopKind.REPLY_OWED)
        val stayReminder = line(LineKind.REMINDER, "Home", localOnly = true)
        val part = DigestPolicy.part(morning(missed, reply, stayReminder), BriefMode.LINES, p, zone, at)
        val all = part.lines.joinToString("\n") + part.counts
        assertFalse(all.contains("Ravi") || all.contains("Call back") || all.contains("Home"), all)
        assertEquals(1, part.counts[DigestCounts.LOOPS])
        assertEquals(0, part.counts[DigestCounts.REMINDERS])

        // the night's day sentence: only the part from neither calls nor places
        val day = BriefLine(LineKind.DAY, "day", "At Home and Work. Met Ravi. 3 calls, 1 missed. 2 promises.", Why(WhyKind.DAY), shareable = "2 promises.")
        val night = DigestPolicy.part(Brief(BriefKind.NIGHT, date, at, listOf(day)), BriefMode.LINES, p, zone, at)
        assertEquals("2 promises.", night.day)
        assertTrue(night.lines.none { "Home" in it || "Ravi" in it || "calls" in it })
        val onlyPlaces = day.copy(shareable = null)
        assertNull(DigestPolicy.part(Brief(BriefKind.NIGHT, date, at, listOf(onlyPlaces)), BriefMode.LINES, p, zone, at).day)
    }

    @Test fun sensitiveThingsAreCountedNeverQuoted() {
        val secret = line(LineKind.PROMISE_DUE, "pay the hospital bill", sensitive = true)
        val plain = line(LineKind.PROMISE_DUE, "return the book")
        val part = DigestPolicy.part(morning(secret, plain), BriefMode.LINES, p, zone, at)
        assertEquals(listOf("Due today: return the book"), part.lines)
        assertEquals(2, part.counts[DigestCounts.PROMISES_DUE])
    }

    @Test fun countsOnlyKeepsNoWordsAtAll() {
        val part = DigestPolicy.part(
            morning(line(LineKind.PROMISE_DUE, "return the book", who = "Meera"), line(LineKind.LOOP, "lunch?", who = "Asha", loopKind = BriefLoopKind.REPLY_OWED)),
            BriefMode.COUNTS, p, zone, at,
        )
        assertTrue(part.lines.isEmpty())
        assertNull(part.day)
        val encoded = BriefDigest(mode = BriefMode.COUNTS.wire, morning = part).encode().toString(Charsets.UTF_8)
        assertFalse("book" in encoded || "Meera" in encoded || "Asha" in encoded || "lunch" in encoded, encoded)
        val n = BriefNotice.compose(BriefKind.MORNING, date, part, BriefMode.COUNTS, listOf(BriefEvent("Dentist", at + 3_600_000, at + 7_200_000, false)), null, p, zone, at)
        assertEquals(listOf("First event at 08:30", "1 promise due", "1 open loop"), n.lines)
        assertFalse(n.lines.any { "Dentist" in it })
    }

    @Test fun aLongFragmentIsCutAtAWholeCharacter() {
        val hindi = "मैं शाम को फोन करूँगा और रिपोर्ट भेजूँगा, फिर कल सुबह मिलकर सब कुछ तय करेंगे"
        val s = BriefWords.line(line(LineKind.PROMISE_DUE, hindi), p, at, zone)
        assertTrue(s.length <= BriefWords.MAX_CHARS)
        assertTrue(s.endsWith(BriefWords.ELLIPSIS))
        // what is kept is the start of the text, cut where a character ends (never inside a letter and its vowel sign)
        val kept = s.removePrefix("Due today: ").removeSuffix(BriefWords.ELLIPSIS).trimEnd()
        assertTrue(hindi.startsWith(kept) && kept.isNotEmpty(), s)
        val bi = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT).apply { setText(hindi) }
        assertTrue(bi.isBoundary(kept.length), s)
        val emoji = "Lunch 🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕🍕"
        val e = BriefWords.line(line(LineKind.PROMISE_DUE, emoji), p, at, zone)
        assertFalse(Character.isHighSurrogate(e.dropLast(1).trimEnd().last()), e)
    }

    @Test fun theDigestSurvivesTheSealedFileAndAWrongKeyReadsNothing() {
        val dir = kotlin.io.path.createTempDirectory("digest").toFile()
        try {
            val sealer = JvmSealer()
            val f = SealedDigestFile(java.io.File(dir, "brief/digest.sealed"), sealer)
            assertNull(f.read())
            val d = BriefDigest(calendars = listOf(DigestCalendar("3", "me@example.com\u001fcom.google\u001fWork")), morning = DigestPart(date.toString(), at, mapOf("loops" to 2), listOf("Reply to Asha: lunch?")))
            f.write(d)
            assertEquals(d, f.read())
            val raw = java.io.File(dir, "brief/digest.sealed").readBytes().toString(Charsets.ISO_8859_1)
            assertFalse("Asha" in raw || "lunch" in raw)
            // another key (a new install, a deleted key) opens nothing, and the unreadable file goes
            assertNull(SealedDigestFile(java.io.File(dir, "brief/digest.sealed"), JvmSealer()).read())
            assertFalse(java.io.File(dir, "brief/digest.sealed").exists())
            f.write(d)
            f.destroy()
            assertFalse(java.io.File(dir, "brief/digest.sealed").exists())
            assertNull(sealer.key)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aPromiseThatNamesItsPersonDoesNotNameThemTwice() {
        val p = BriefPhrases.English
        fun l(text: String, who: String) = BriefWords.line(line(LineKind.PROMISE_DUE, text, who = who), p, 0, java.time.ZoneOffset.UTC)
        assertEquals("Due today: send the deck to Asha", l("send the deck to Asha", "Asha Sharma"))
        assertEquals("Due today: send the deck, for Asha", l("send the deck", "Asha"))
        assertEquals("Due today: call Ashadeep, for Asha", l("call Ashadeep", "Asha")) // a longer name is not the same one
        assertEquals("Due today: आशा को डेक भेजना", l("आशा को डेक भेजना", "आशा"))
    }
}
