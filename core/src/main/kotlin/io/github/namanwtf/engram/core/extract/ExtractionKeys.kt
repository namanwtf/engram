package io.github.namanwtf.engram.core.extract

/**
 * Additional [Extraction.attrs] keys written by [RuleExtractor]. They are kept apart from the keys in `Extraction.kt`
 * so that file stays stable.
 */
object DateAttrs {
    /** On DATE extractions: `day` (date only, epoch is local midnight), `daypart` (epoch uses a default hour) or `time`. */
    const val PRECISION = "precision"
    /** On DATE extractions: `true` when the word could mean two days (Hindi "kal" is both tomorrow and yesterday). */
    const val AMBIGUOUS = "ambiguous"
    /** On PROMISE extractions: precision of [PromiseAttrs.DUE]. */
    const val DUE_PRECISION = "duePrecision"
    /** On BOOKING extractions: precision of [BookingAttrs.START]. */
    const val START_PRECISION = "startPrecision"
}

object BookingExtraAttrs {
    /** Flight or train number ("6E-512", "12951"). [BookingAttrs.REF] holds the PNR / booking reference when there is one. */
    const val NUMBER = "number"
    /** `cancelled` or `delayed` when the text says the booking is off or has moved; such a booking has a low confidence. */
    const val STATUS = "status"
}

object Precision {
    const val DAY = "day"
    const val DAYPART = "daypart"
    const val TIME = "time"
}

/** Keys of [Extraction.attrs] on the `booking` facts a calendar states about an event (extractor `source:calendar`). */
object EventAttrs {
    /** Epoch ms of the end. */
    const val END = "end"
    /** The place, as the calendar has it. */
    const val LOCATION = "location"
    /** Names (or addresses) of the other people invited, separated by "; ". */
    const val ATTENDEES = "attendees"
    const val ALL_DAY = "allDay"
    /** The calendar's id on this phone. */
    const val CALENDAR = "calendar"
}
