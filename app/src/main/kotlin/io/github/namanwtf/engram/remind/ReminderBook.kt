package io.github.namanwtf.engram.remind

/**
 * The reminders the person asked for (D104): an item id and a time, nothing else. Kept outside the encrypted vault because the alarm
 * has to fire while Engram is locked; the notification it posts names nothing from the memory. Plain key/value storage, so it is
 * tested on the JVM.
 */
class ReminderBook(private val store: Store) {
    /** The storage: SharedPreferences on the phone, a map in tests. */
    interface Store {
        fun all(): Map<String, Long>
        fun put(key: String, value: Long)
        fun remove(keys: Collection<String>)
    }

    fun set(itemId: String, at: Long) { require(itemId.isNotBlank()); store.put(PREFIX + itemId, at) }

    fun at(itemId: String): Long? = store.all()[PREFIX + itemId]

    fun all(): Map<String, Long> = store.all().filterKeys { it.startsWith(PREFIX) }.mapKeys { it.key.removePrefix(PREFIX) }

    /** Removes the reminder of each item; returns the ids that had one. */
    fun remove(itemIds: Collection<String>): List<String> {
        val had = all().keys.filter { it in itemIds }
        store.remove(had.map { PREFIX + it })
        return had
    }

    /** Keeps only the reminders of items that still exist (after a forget); returns the ids that were dropped. */
    fun retainOnly(existing: Set<String>): List<String> {
        val gone = all().keys.filter { it !in existing }
        store.remove(gone.map { PREFIX + it })
        return gone
    }

    fun clear() { store.remove(all().keys.map { PREFIX + it }) }

    companion object {
        private const val PREFIX = "r:"
        private const val HOUR = 3_600_000L

        /**
         * The three choices of "Remind me", from [now] in the person's zone: later today (in three hours, or 8 pm when that is sooner and
         * still ahead; tomorrow at 9 when it is already late), tomorrow at 9 am, and next week (seven days on, at 9 am).
         */
        fun choices(now: Long, zone: java.time.ZoneId): Choices {
            val t = java.time.Instant.ofEpochMilli(now).atZone(zone)
            val evening = t.toLocalDate().atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
            val inThree = now + 3 * HOUR
            val tomorrow = t.toLocalDate().plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            val later = when {
                evening > now + HOUR -> minOf(evening, inThree)
                inThree < t.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() -> inThree
                else -> null // too late today: "later today" is not offered
            }
            val nextWeek = t.toLocalDate().plusDays(7).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            return Choices(later, tomorrow, nextWeek)
        }
    }

    data class Choices(val laterToday: Long?, val tomorrow: Long, val nextWeek: Long)
}
