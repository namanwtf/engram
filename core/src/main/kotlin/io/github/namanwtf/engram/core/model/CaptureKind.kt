package io.github.namanwtf.engram.core.model

/**
 * The kinds the Captures tab counts and filters by (D330): one tile each. A capture is in at most one. Calls and stays (kept by the
 * person, D140, D141) and calendar events are in none: they stay in the full list and in search, and the events show on For you.
 * [where] is the same rule as [of], as SQL over the `items` columns `kind` and `source`.
 */
enum class CaptureKind(val where: String) {
    SCREENSHOTS("kind = 'screenshot'"),
    PICTURES("kind = 'photo'"),
    VOICE("kind IN ('voice','meeting')"),
    NOTES("kind NOT IN ($TILED_KINDS) AND source NOT IN ($SHARED_SOURCES)"),
    /** Handed over by another app: the share sheet, a notification, another Cosmos app. Pictures and voice keep their own tile. */
    SHARED("kind NOT IN ($TILED_KINDS) AND source IN ($SHARED_SOURCES)");

    companion object {
        private val shared = setOf(CaptureSource.SHARE, CaptureSource.NOTIFICATION, CaptureSource.LINK)
        private val untiled = setOf(ItemKind.CALL, ItemKind.STAY, ItemKind.EVENT)

        /** The tile a capture of [kind] from [source] counts under, or null for none. */
        fun of(kind: ItemKind, source: CaptureSource): CaptureKind? = when (kind) {
            ItemKind.SCREENSHOT -> SCREENSHOTS
            ItemKind.PHOTO -> PICTURES
            ItemKind.VOICE -> VOICE
            ItemKind.MEETING -> VOICE // a meeting is a voice recording; it counts under the Voice tile (D451)
            in untiled -> null
            else -> if (source in shared) SHARED else NOTES
        }

        fun of(kind: String, source: String): CaptureKind? = of(ItemKind.parse(kind), CaptureSource.parse(source))

        /** The count of each tile from the rows of `SELECT kind, source, COUNT(*) ... GROUP BY kind, source`; a tile with none is absent. */
        fun tally(groups: List<Triple<String, String, Long>>): Map<CaptureKind, Long> =
            groups.mapNotNull { (k, s, n) -> of(k, s)?.let { it to n } }.groupingBy { it.first }.fold(0L) { sum, (_, n) -> sum + n }
    }
}

// the kinds with a tile of their own or none, and the sources that make a capture "shared" (literals: enum constructors need constants)
private const val TILED_KINDS = "'screenshot','photo','voice','meeting','call','stay','event'"
private const val SHARED_SOURCES = "'share','notification','link'"
