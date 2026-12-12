package io.github.namanwtf.engram.core.extract

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Fixed clock for every test: Friday 2026-12-11 10:00 in India. */
internal val IST: ZoneId = ZoneId.of("Asia/Kolkata")
internal val NOW: ZonedDateTime = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, IST)

internal fun epoch(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, zone: ZoneId = IST): Long =
    ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

internal fun ctx(
    direction: Direction = Direction.OUTGOING,
    sender: String? = null,
    now: ZonedDateTime = NOW,
) = ExtractionContext(nowMs = now.toInstant().toEpochMilli(), zone = now.zone, direction = direction, sender = sender)

internal fun extract(text: String, direction: Direction = Direction.OUTGOING, sender: String? = null, now: ZonedDateTime = NOW): List<Extraction> =
    RuleExtractor.extract(text, ctx(direction, sender, now))

internal fun List<Extraction>.of(kind: ExtractionKind): List<Extraction> = filter { it.kind == kind }

internal fun List<Extraction>.dates() = of(ExtractionKind.DATE)
internal fun List<Extraction>.promises() = of(ExtractionKind.PROMISE)
internal fun List<Extraction>.questions() = of(ExtractionKind.QUESTION)
internal fun List<Extraction>.bookings() = of(ExtractionKind.BOOKING)
internal fun List<Extraction>.people() = of(ExtractionKind.PERSON)
internal fun List<Extraction>.amounts() = of(ExtractionKind.AMOUNT)
internal fun List<Extraction>.places() = of(ExtractionKind.PLACE)
internal fun List<Extraction>.orgs() = of(ExtractionKind.ORG)

/** The single DATE in [text]: asserts there is exactly one and returns it. */
internal fun singleDate(text: String, now: ZonedDateTime = NOW): Extraction {
    val d = extract(text, now = now).dates()
    if (d.size != 1) fail("expected exactly one DATE in \"$text\" but got ${d.map { "${it.value}@${it.epochMs}" }}")
    return d[0]
}

internal fun assertDate(text: String, expected: Long, precision: String? = null, now: ZonedDateTime = NOW) {
    val d = singleDate(text, now)
    assertEquals(expected, d.epochMs, "epoch for \"$text\": got ${java.time.Instant.ofEpochMilli(d.epochMs!!).atZone(now.zone)}")
    if (precision != null) assertEquals(precision, d.attrs[DateAttrs.PRECISION], "precision for \"$text\"")
}

internal fun assertNoDate(text: String) {
    val d = extract(text).dates()
    assertTrue(d.isEmpty(), "unexpected DATE in \"$text\": ${d.map { it.value }}")
}

/** The text a finding points at, taken from the original string. */
internal fun Extraction.span(text: String): String = text.substring(start, end)
