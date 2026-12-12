package io.github.namanwtf.engram.core.extract

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Bookings: flights, trains, buses, hotels, cabs, appointments and events.
 *
 * Each rule finds an *anchor* (a flight number, a PNR, "check-in", "your Uber ride", "appointment", "meeting" ...) and
 * becomes a candidate. Candidates of the same type that sit close together in one paragraph are merged (the PNR line and
 * the flight line of one SMS describe one booking), a route ("DEL to BOM", "Mumbai -> Delhi") is looked up around the
 * anchor, and START is the date/time nearest to it, preferring dates introduced by "departs", "on", "check-in" and
 * ignoring "booked on ..." dates.
 *
 * REF holds the booking reference (PNR) when there is one; the flight or train number goes to [BookingExtraAttrs.NUMBER]
 * (and into REF when there is no PNR). Events and appointments other than the explicit word "appointment" need a date
 * or time in the same sentence, otherwise "meeting" in "great meeting you" would be a booking.
 */
internal object BookingRules {
    private val IC = RegexOption.IGNORE_CASE
    private fun re(p: String, vararg o: RegexOption) = Regex(p, setOf(*o))

    private const val BOUND = """(?<![\p{L}\p{N}])"""
    private const val RBOUND = """(?![\p{L}\p{N}])"""

    // ---- flights ----
    private const val AIRLINE =
        """flight|flt|indigo|air\s*india|vistara|spicejet|akasa(?:\s+air)?|air\s*asia|go\s*first|goair|emirates|qatar|etihad|lufthansa|british\s+airways|singapore\s+airlines|turkish(?:\s+airlines)?|fly\s*dubai|jet\s*airways|alliance\s+air|star\s+air"""
    private val FLIGHT_A = re(
        """$BOUND(?:$AIRLINE)(?:\s+(?:airlines?|airways?))?\s*(?:no\.?|number|#)?\s*[:-]?\s*([A-Za-z0-9]{2})\s?-?\s?([0-9]{1,4})$RBOUND""", IC,
    )
    private val FLIGHT_B = re(
        """(?<![\p{L}\p{N}-])(${Gazetteer.AIRLINE_CODES.joinToString("|")})\s?-?\s?([0-9]{2,4})$RBOUND""",
    )
    private val FLIGHT_CONTEXT = re(
        """(?<![\p{L}])(?:flights?|boarding|pnr|depart\w*|dep|arriv\w*|arr|airport|terminal|gate|e-?ticket|web\s*check|check-?in|airways|airlines|sector|baggage|pax)(?![\p{L}])""", IC,
    )
    private val ROUTE_IATA = re(
        """(?<![\p{L}\p{N}])([A-Z]{3})\s*(?:to|-|–|—|→|->|➝|➔|=>|/)\s*([A-Z]{3})(?![\p{L}\p{N}])""",
    )
    private const val CITY = """\p{Lu}[\p{L}]+(?:[ ]\p{Lu}[\p{L}]+)?"""
    private val ROUTE_CITY = re("""(?:(?i:from)\s+)?($CITY)\s*(?:(?i:to)|->|→|➝|–|—|-)\s*($CITY)(?![\p{L}])""")

    // ---- PNR / reference ----
    private val REF = re(
        """(?<![\p{L}\p{N}])(?i:(pnr)|booking\s*(?:id|ref(?:erence)?|number|no\.?|code)|confirmation\s*(?:code|number|no\.?|id)|record\s+locator|reservation\s*(?:code|number|no\.?|id)|ref(?:erence)?\s*(?:no\.?|number)|ticket\s*(?:no\.?|number|id))\s*(?:no\.?|number|#)?\s*(?:(?i:is)|:|-|=)?\s*([A-Z0-9]{5,10})(?![\p{L}\p{N}])""",
    )

    // ---- trains, buses ----
    private val TRAIN = re("""$BOUND(?:train|trn)\s*(?:no\.?|number|#)?\s*[:-]?\s*([0-9]{5})$RBOUND""", IC)
    private val BUS = re(
        """$BOUND(?:redbus|abhibus|zingbus|intrcity|bus\s+(?:ticket|booking|booked|confirmed|no\.?|number)|your\s+bus|volvo\s+bus|(?:ac\s+)?sleeper\s+bus)(?![\p{L}])""", IC,
    )

    // ---- hotels, cabs ----
    private val CHECK_IN_OUT = re("""$BOUND(?:check[\s-]?in|check[\s-]?out)(?![\p{L}])""", IC)
    private val WEB_CHECKIN = re("""(?:web|online|airport|self|mobile)\s*[-]?\s*$""", IC)
    private val HOTEL_WORD = re("""$BOUND(?:hotel|resort|homestay|airbnb|oyo|treebo|fabhotels|booking\.com)(?![\p{L}])""", IC)
    private val BOOK_VERB = re("""(?<![\p{L}])(?:book(?:ed|ing)?|reserv\w*|confirm\w*|stay|kar\s+diya|बुक)""", IC)
    private val HOTEL_NAME = re("""(?:hotel|resort)\s+((?-i:\p{Lu}[\p{L}&'-]+(?:\s+\p{Lu}[\p{L}&'-]+){0,2}))""", IC)
    private val CAB = re(
        """$BOUND(?:your\s+(uber|ola|rapido|lyft|bolt|meru|indrive|namma\s+yatri|blu\s?smart)(?:\s+(?:ride|trip|cab|auto|booking|driver|taxi|bike))?|(uber|ola|rapido)\s+(?:ride|trip|cab|booking|auto)|(?:cab|taxi|ride)\s+(?:is\s+|has\s+)?(?:booked|confirmed|arriving|arrived|on\s+the\s+way)|your\s+(?:cab|taxi|ride|driver)\s+(?:is\s+|has\s+)?(?:booked|confirmed|arriving|arrived|here|on\s+the\s+way)|driver\s+(?:is\s+)?(?:arriving|on\s+the\s+way|assigned))(?![\p{L}])""",
        IC,
    )

    // ---- appointments, events ----
    private val APPOINTMENT_WORD = re("""$BOUND(?:appointments?|appt|अपॉइंटमेंट|अपॉयंटमेंट)(?![\p{L}\p{M}])""", IC)
    private val MEDICAL_WORD = re(
        """$BOUND(dentist|physio(?:therapist)?|check-?up|consultation|salon|haircut|vaccination|dermatologist|orthopaedic|orthopedic|optician|eye\s+test|डेंटिस्ट)(?![\p{L}\p{M}])""", IC,
    )
    private val DOCTOR_NAME = re("""(?<![\p{L}])Dr\.?\s+\p{Lu}""")
    private val EVENT_WORD = re(
        """$BOUND(meeting|mtg|standup|stand-up|interview|webinar|conference|seminar|workshop|concert|wedding|shaadi|lecture|party|lunch|dinner|brunch|मीटिंग|शादी|सेमिनार|इंटरव्यू)(?![\p{L}\p{M}])""", IC,
    )
    private val WITH_PERSON = re("""(?<![\p{L}])with\s+((?:(?-i:(?:Dr|Mr|Mrs|Ms|Prof)\.?\s*\p{Lu}[\p{L}]+)|(?-i:\p{Lu}[\p{L}]+(?:\s+\p{Lu}[\p{L}]+)?)))""", IC)

    private val START_NEGATIVE = re("""(?:check-?out|booked|issued|generated|sent|dated|received|booking\s+date|date\s+of\s+booking|txn|paid|debited|credited)\s*(?:on|at|:)?\s*$""", IC)
    private val START_POSITIVE = re("""(?:departs?|departure|dep|depart|check-?in|check-?out|journey|travel|date|on|at|for|from|starts?|scheduled|time|pickup|arriving|arrival|arr|boarding)\s*[:-]?\s*$""", IC)

    /** A hard stop for pathological texts (thousands of "check-in"): later anchors are ignored. */
    private const val MAX_CANDIDATES = 300

    private class Cand(
        val type: String,
        var start: Int,
        var end: Int,
        var conf: Float,
        var ref: String? = null,
        var number: String? = null,
        var label: String? = null,
        val sentence: Span? = null,
        val local: Boolean = false, // anchored to its sentence: START comes from the sentence only
    ) {
        /** The anchor words themselves; a date inside one of them is part of the anchor, not the START. */
        val anchors = mutableListOf(start until end)
    }

    fun extract(text: String, masked: String, sentences: List<Span>, dates: List<DateHit>, ctx: ExtractionContext): List<Extraction> {
        val cands = ArrayList<Cand>()
        flights(masked, cands)
        trains(masked, cands)
        buses(masked, cands)
        hotels(masked, sentences, dates, cands)
        cabs(masked, cands)
        references(masked, cands)
        appointments(masked, sentences, dates, cands)

        val merged = merge(masked, cands)
        val out = ArrayList<Extraction>()
        for (c in merged) {
            val e = build(text, masked, sentences, c, dates, ctx.zone) ?: continue
            out.add(e)
        }
        return out
    }

    // ---------- anchors ----------

    private fun flights(m: String, out: MutableList<Cand>) {
        val taken = ArrayList<IntRange>()
        for (mt in FLIGHT_A.findAll(m)) {
            val code = mt.groupValues[1].uppercase(Locale.ROOT)
            val hasDigit = code.any { it.isDigit() }
            val hasLetter = code.any { it.isLetter() }
            if (!hasLetter || (!hasDigit && code !in Gazetteer.AIRLINE_CODES)) continue
            taken.add(mt.range)
            out.add(Cand("flight", mt.range.first, mt.range.last + 1, 0.9f, number = "$code-${mt.groupValues[2]}"))
        }
        for (mt in FLIGHT_B.findAll(m)) {
            if (taken.any { it.first <= mt.range.last && mt.range.first <= it.last }) continue
            val win = window(m, mt.range.first, mt.range.last + 1, 150)
            val ctxOk = FLIGHT_CONTEXT.containsMatchIn(m.substring(win.first, win.last + 1)) ||
                ROUTE_IATA.containsMatchIn(m.substring(mt.range.last + 1, minOf(m.length, mt.range.last + 40)))
            if (!ctxOk) continue
            out.add(Cand("flight", mt.range.first, mt.range.last + 1, 0.85f, number = "${mt.groupValues[1]}-${mt.groupValues[2]}"))
        }
    }

    private fun trains(m: String, out: MutableList<Cand>) {
        for (mt in TRAIN.findAll(m)) out.add(Cand("train", mt.range.first, mt.range.last + 1, 0.9f, number = mt.groupValues[1]))
    }

    private fun buses(m: String, out: MutableList<Cand>) {
        for (mt in BUS.findAll(m)) out.add(Cand("bus", mt.range.first, mt.range.last + 1, 0.8f))
    }

    /** What a sentence says about hotels, flights and dates; computed once per sentence so repeated anchors stay linear. */
    private class SentenceFacts(val flightContext: Boolean, val hotelWord: Boolean, val bookVerb: Boolean, val hasDate: Boolean)

    private fun hotels(m: String, sentences: List<Span>, dates: List<DateHit>, out: MutableList<Cand>) {
        val facts = HashMap<Span, SentenceFacts>()
        fun factsOf(sp: Span): SentenceFacts = facts.getOrPut(sp) {
            val s = m.substring(sp.start, sp.end)
            SentenceFacts(
                flightContext = FLIGHT_CONTEXT.containsMatchIn(CHECK_IN_OUT.replace(s, " ")),
                hotelWord = HOTEL_WORD.containsMatchIn(s),
                bookVerb = BOOK_VERB.containsMatchIn(s),
                hasDate = dates.any { it.start >= sp.start && it.end <= sp.end },
            )
        }
        for (mt in CHECK_IN_OUT.findAll(m)) {
            if (out.size >= MAX_CANDIDATES) return
            val before = m.substring(maxOf(0, mt.range.first - 12), mt.range.first)
            if (WEB_CHECKIN.containsMatchIn(before)) continue
            val sp = sentenceOf(sentences, mt.range.first) ?: continue
            val f = factsOf(sp)
            if (f.flightContext && !f.hotelWord) continue
            if (!f.hasDate && !f.hotelWord) continue
            out.add(Cand("hotel", mt.range.first, mt.range.last + 1, 0.8f, sentence = sp))
        }
        for (mt in HOTEL_WORD.findAll(m)) {
            if (out.size >= MAX_CANDIDATES) return
            val sp = sentenceOf(sentences, mt.range.first) ?: continue
            if (!factsOf(sp).bookVerb) continue
            val name = HOTEL_NAME.find(m, mt.range.first)?.takeIf { it.range.first == mt.range.first }?.groupValues?.get(1)
            out.add(Cand("hotel", mt.range.first, mt.range.last + 1, 0.8f, label = name, sentence = sp))
        }
    }

    private fun cabs(m: String, out: MutableList<Cand>) {
        for (mt in CAB.findAll(m)) {
            val brand = (mt.groupValues[1].ifEmpty { mt.groupValues[2] }).trim()
            val label = brand.takeIf { it.isNotEmpty() }?.split(' ')?.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            out.add(Cand("cab", mt.range.first, mt.range.last + 1, 0.85f, label = label))
        }
    }

    /** PNR / booking reference anchors; their type is decided by what sits around them. */
    private fun references(m: String, out: MutableList<Cand>) {
        for (mt in REF.findAll(m)) {
            val ref = mt.groupValues[2]
            val isPnr = mt.groupValues[1].isNotEmpty()
            val hasDigit = ref.any { it.isDigit() }
            if (!hasDigit && !(isPnr && ref.length == 6)) continue
            val win = window(m, mt.range.first, mt.range.last + 1, 160)
            // the keyword that matched ("PNR") says nothing about the kind of booking
            val around = (m.substring(win.first, maxOf(win.first, mt.range.first)) + " " + m.substring(minOf(mt.range.last + 1, win.last + 1), win.last + 1))
                .lowercase(Locale.ROOT).replace(Regex("(?:web|online|airport|self|mobile)\\s*-?\\s*check-?in"), " ")
            val neighbour = out.filter { !it.local && it.ref == null && closeTogether(m, it.start, it.end, mt.range.first, mt.range.last + 1) }
                .minByOrNull { kotlin.math.abs(it.start - mt.range.first) }
            val type = when {
                neighbour != null -> neighbour.type
                ref.length == 10 && ref.all { it.isDigit() } -> "train"
                Regex("""(?<![a-z])(?:irctc|train|rail|coach|berth|sleeper|rajdhani|shatabdi|express)(?![a-z])""").containsMatchIn(around) -> "train"
                Regex("""(?<![a-z])(?:bus|redbus|abhibus|volvo)(?![a-z])""").containsMatchIn(around) -> "bus"
                Regex("""(?<![a-z])(?:hotel|resort|stay|room|check-?in|airbnb|oyo)(?![a-z])""").containsMatchIn(around) -> "hotel"
                else -> "flight"
            }
            val guessed = neighbour == null && !(FLIGHT_CONTEXT.containsMatchIn(around) || type != "flight")
            out.add(Cand(type, mt.range.first, mt.range.last + 1, if (guessed) 0.6f else 0.8f, ref = ref))
        }
    }

    private fun appointments(m: String, sentences: List<Span>, dates: List<DateHit>, out: MutableList<Cand>) {
        for (sp in sentences) {
            val s = m.substring(sp.start, sp.end)
            val hasDate = dates.any { it.start >= sp.start && it.end <= sp.end }
            val question = s.trimEnd().endsWith("?")
            val person = WITH_PERSON.find(s)?.groupValues?.get(1)?.let { normalisePerson(it) }
            var label: String? = null
            var type: String? = null
            var anchor: IntRange? = null
            var conf = 0.0f
            val appt = APPOINTMENT_WORD.find(s)
            val med = MEDICAL_WORD.find(s)
            val dr = DOCTOR_NAME.find(s)
            val ev = EVENT_WORD.find(s)
            when {
                appt != null -> {
                    type = "appointment"; anchor = appt.range; conf = if (hasDate) 0.9f else 0.6f
                    label = "Appointment" + (person?.let { " with $it" } ?: "")
                }
                (med != null || (dr != null && hasDate)) && hasDate -> {
                    type = "appointment"; anchor = (med ?: dr)!!.range; conf = 0.8f
                    val kind = med?.groupValues?.get(1)?.lowercase(Locale.ROOT)?.replace(Regex("\\s+"), " ")
                    label = (kind?.replaceFirstChar { it.uppercase() }?.let { "$it appointment" } ?: "Appointment") +
                        (person?.let { " with $it" } ?: "")
                }
                ev != null && hasDate -> {
                    type = "event"; anchor = ev.range; conf = if (ev.groupValues[1].lowercase(Locale.ROOT) in SOCIAL) 0.65f else 0.75f
                    label = ev.groupValues[1].replaceFirstChar { it.uppercase() } + (person?.let { " with $it" } ?: "")
                }
            }
            if (type == null || anchor == null) continue
            if (question) conf -= 0.2f
            out.add(Cand(type, sp.start + anchor.first, sp.start + anchor.last + 1, conf, label = label, sentence = sp, local = true))
        }
    }

    private val SOCIAL = setOf("lunch", "dinner", "brunch", "party")

    private fun normalisePerson(p: String): String =
        p.replace(Regex("^(Dr|Mr|Mrs|Ms|Prof)\\.?\\s*"), "$1. ").trim()

    // ---------- merging ----------

    private fun merge(m: String, cands: List<Cand>): List<Cand> {
        val sorted = cands.sortedBy { it.start }
        val out = ArrayList<Cand>()
        for (c in sorted) {
            val prev = out.lastOrNull { it.type == c.type }
            if (prev != null && !c.local && !prev.local && compatible(m, prev, c)) {
                prev.end = maxOf(prev.end, c.end)
                prev.start = minOf(prev.start, c.start)
                prev.anchors.addAll(c.anchors)
                prev.conf = maxOf(prev.conf, c.conf)
                if (prev.ref == null) prev.ref = c.ref
                if (prev.number == null) prev.number = c.number
                if (prev.label == null) prev.label = c.label
            } else {
                out.add(c)
            }
        }
        // a PNR-only candidate takes the type of a booking next to it
        val typed = ArrayList<Cand>()
        for (c in out) {
            if (c.ref != null && c.number == null && c.type == "flight") {
                val neighbour = out.firstOrNull { it !== c && it.type != "flight" && it.ref == null && closeTogether(m, it, c) && !it.local }
                if (neighbour != null && c.conf < 0.8f) {
                    neighbour.ref = c.ref
                    neighbour.anchors.addAll(c.anchors)
                    neighbour.start = minOf(neighbour.start, c.start)
                    neighbour.end = maxOf(neighbour.end, c.end)
                    continue
                }
            }
            typed.add(c)
        }
        return typed
    }

    private fun closeTogether(m: String, a: Cand, b: Cand): Boolean = closeTogether(m, a.start, a.end, b.start, b.end)

    private fun closeTogether(m: String, aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Boolean {
        val lo = minOf(aEnd, bEnd)
        val hi = maxOf(aStart, bStart)
        if (hi - lo > 220) return false
        return !m.substring(minOf(lo, hi), maxOf(lo, hi)).contains("\n\n")
    }

    private fun compatible(m: String, a: Cand, b: Cand): Boolean {
        if (!closeTogether(m, a, b)) return false
        if (a.number != null && b.number != null && a.number != b.number) return false
        if (a.ref != null && b.ref != null && a.ref != b.ref) return false
        return true
    }

    // ---------- details ----------

    private fun window(m: String, start: Int, end: Int, radius: Int): IntRange {
        var lo = maxOf(0, start - radius)
        var hi = minOf(m.length, end + radius)
        val before = m.lastIndexOf("\n\n", start)
        if (before >= lo) lo = before + 2
        val after = m.indexOf("\n\n", end)
        if (after in 0 until hi) hi = after
        return lo until maxOf(lo, hi)
    }

    private fun sentenceOf(sentences: List<Span>, pos: Int): Span? {
        val i = Sentences.indexAt(sentences, pos)
        return if (i < 0) null else sentences[i]
    }

    private class Route(val from: String, val to: String, val start: Int, val end: Int)

    private fun findRoute(m: String, c: Cand): Route? {
        val win = window(m, c.start, c.end, 90)
        val lo = win.first
        val hi = win.last + 1
        if (hi <= lo) return null
        val slice = m.substring(lo, hi)
        // IATA pairs first; the closest one at or after the anchor wins
        var best: Route? = null
        var bestDist = Int.MAX_VALUE
        for (mt in ROUTE_IATA.findAll(slice)) {
            val a = mt.groupValues[1]
            val b = mt.groupValues[2]
            if (a in Gazetteer.NOT_IATA || b in Gazetteer.NOT_IATA || a == b) continue
            val known = a in Gazetteer.IATA && b in Gazetteer.IATA
            if (!known && c.type != "flight") continue
            if (!known && c.number == null) continue
            val s = lo + mt.range.first
            val dist = if (s >= c.end) s - c.end else (c.start - (lo + mt.range.last + 1)).coerceAtLeast(0) + 40
            if (dist < bestDist) { bestDist = dist; best = Route(a, b, s, lo + mt.range.last + 1) }
        }
        if (best != null) return best
        for (mt in ROUTE_CITY.findAll(slice)) {
            val a = mt.groupValues[1]
            val b = mt.groupValues[2]
            val fromCue = mt.value.startsWith("from", ignoreCase = true)
            if (Gazetteer.isNotName(a.split(' ').first()) && !Gazetteer.isCity(a)) continue
            val bothCities = Gazetteer.isCity(a) && Gazetteer.isCity(b)
            if (!bothCities && !fromCue) continue
            if (a.equals(b, true)) continue
            return Route(a, b, lo + mt.range.first, lo + mt.range.last + 1)
        }
        return null
    }

    private fun pickStart(m: String, c: Cand, dates: List<DateHit>, zone: ZoneId, sentences: List<Span>): DateHit? {
        val anchorSentences = c.anchors.mapNotNull { sentenceOf(sentences, it.first) }
        val lo: Int
        val hi: Int
        if (c.local && c.sentence != null) {
            lo = c.sentence.start; hi = c.sentence.end
        } else {
            val w = window(m, c.start, c.end, 200)
            lo = w.first; hi = w.last + 1
        }
        var best: DateHit? = null
        var bestScore = Int.MAX_VALUE
        for (d in dates) {
            if (d.start < lo || d.end > hi) continue
            if (c.anchors.any { d.start <= it.last && it.first < d.end }) continue
            var score = c.anchors.minOf { a -> if (d.start > a.last) d.start - (a.last + 1) else a.first - d.end + 5 }
            val before = m.substring(maxOf(lo, d.start - 28), d.start)
            if (START_NEGATIVE.containsMatchIn(before)) score += 1000
            else if (START_POSITIVE.containsMatchIn(before)) score -= 40
            if (anchorSentences.any { d.start >= it.start && d.end <= it.end }) score -= 100 // same sentence as the anchor
            if (!d.hasDate && c.local.not()) score += 20
            if (score < bestScore) { bestScore = score; best = d }
        }
        return best?.let { completeWithNeighbour(it, dates, lo, hi, zone, c) }
    }

    /** "parso meeting hai 5 baje": a lone time borrows the day of the nearest date-only hit in the window, and vice versa. */
    private fun completeWithNeighbour(best: DateHit, dates: List<DateHit>, lo: Int, hi: Int, zone: ZoneId, c: Cand): DateHit {
        val needsDate = best.hasTime && !best.hasDate
        val needsTime = best.hasDate && !best.hasTime && best.precision == DatePrecision.DAY
        if (!needsDate && !needsTime) return best
        val other = dates
            .filter { it !== best && it.start >= lo && it.end <= hi && (if (needsDate) it.hasDate && !it.hasTime else it.hasTime && !it.hasDate) }
            .minByOrNull { minOf(kotlin.math.abs(it.start - best.end), kotlin.math.abs(best.start - it.end)) } ?: return best
        val dateHit = if (needsDate) other else best
        val timeHit = if (needsDate) best else other
        val date = Instant.ofEpochMilli(dateHit.epochMs).atZone(zone).toLocalDate()
        val time = Instant.ofEpochMilli(timeHit.epochMs).atZone(zone).toLocalTime()
        val epoch = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        return DateHit(
            minOf(best.start, other.start), maxOf(best.end, other.end), epoch, DatePrecision.TIME,
            minOf(best.confidence, other.confidence), best.ambiguous || other.ambiguous, hasDate = true, hasTime = true,
        )
    }

    private fun isoDate(epochMs: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toString()

    private fun build(text: String, m: String, sentences: List<Span>, c: Cand, dates: List<DateHit>, zone: ZoneId): Extraction? {
        val route = if (c.type == "flight" || c.type == "train" || c.type == "bus") findRoute(m, c) else null
        val start = pickStart(m, c, dates, zone, sentences)
        var conf = c.conf
        if (start != null && c.type != "appointment" && c.type != "event") conf = minOf(0.95f, conf + 0.03f)
        if (conf < 0.3f) return null
        var s = c.start
        var e = c.end
        if (route != null) { s = minOf(s, route.start); e = maxOf(e, route.end) }
        val label = StringBuilder()
        when (c.type) {
            "flight", "train", "bus" -> {
                label.append(c.type.replaceFirstChar { it.uppercase() })
                if (c.number != null) label.append(' ').append(c.number)
                else if (c.ref != null) label.append(" PNR ").append(c.ref)
                if (route != null) label.append(' ').append(route.from).append('\u2192').append(route.to)
            }
            "hotel" -> {
                label.append("Hotel")
                c.label?.let { label.append(' ').append(it) }
                if (start != null && start.hasDate) label.append(" check-in ").append(isoDate(start.epochMs, zone))
            }
            "cab" -> {
                label.append("Cab")
                c.label?.let { label.append(" (").append(it).append(')') }
            }
            else -> label.append(c.label ?: c.type.replaceFirstChar { it.uppercase() })
        }
        val attrs = LinkedHashMap<String, String>()
        attrs[BookingAttrs.TYPE] = c.type
        val ref = c.ref ?: c.number
        if (ref != null) attrs[BookingAttrs.REF] = ref
        if (c.ref != null && c.number != null) attrs[BookingExtraAttrs.NUMBER] = c.number!!
        else if (c.number != null) attrs[BookingExtraAttrs.NUMBER] = c.number!!
        route?.let { attrs[BookingAttrs.FROM] = it.from; attrs[BookingAttrs.TO] = it.to }
        if (start != null) {
            attrs[BookingAttrs.START] = start.epochMs.toString()
            attrs[DateAttrs.START_PRECISION] = start.precision.attr
        }
        return Extraction(ExtractionKind.BOOKING, label.toString(), s, e, conf, RuleExtractor.ID, epochMs = start?.epochMs, attrs = attrs)
    }
}
