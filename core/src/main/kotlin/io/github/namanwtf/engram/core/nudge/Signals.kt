package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.Ids
import java.time.Instant
import java.time.ZoneOffset

/**
 * How Engram names the occurrences it reminds about (spec/cosmos-link-v1-memory.md section 2.4). Shared by `memory.upcoming` (the signals
 * it returns to a caller) and the nudge worker (the reminders it works out), so a signal and the nudge for it agree on the one id.
 */
object Signals {
    /**
     * The id of one occurrence of a source item: `sg_` + 26 characters of [sourceId], [kind] and [utcDay]. The same occurrence keeps its
     * id across calls and across a device restored from the same memory.
     */
    fun id(sourceId: String, kind: String, utcDay: Long): String = "sg_" + Ids.stable26(sourceId, kind, utcDay.toString())

    /**
     * The UTC epoch-day of an instant — taken in UTC, never the device zone, so an occurrence keeps the same id across a restore onto a
     * differently-zoned device (spec 2.4). Engram materialises each occurrence as its own item, so this is a stable extra discriminator,
     * not something the person ever sees.
     */
    fun dayOf(atMs: Long): Long = Instant.ofEpochMilli(atMs).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
}
