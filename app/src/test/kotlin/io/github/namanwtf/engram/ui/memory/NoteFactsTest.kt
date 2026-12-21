package io.github.namanwtf.engram.ui.memory

import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.DateAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.LinkView
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D428: a note's facts come only from what Engram holds for it (found in it, linked to it, its fields, its way back), never a fact the
 * person removed; a sensitive note shows only how it came in and when; the type picks the first rows; the table stays short.
 */
class NoteFactsTest {
    private val at = 1_765_000_000_000L

    private fun item(
        type: NoteType = NoteType.NOTE, source: CaptureSource = CaptureSource.MANUAL, kind: ItemKind = ItemKind.NOTE, text: String = "words",
        sender: String? = null, direction: Direction = Direction.SELF, sensitivity: Sensitivity = Sensitivity.PERSONAL,
    ) = Item(
        id = "i1", kind = kind, source = source, createdAt = at, updatedAt = at, title = "", text = text, dueAt = null,
        sensitivity = sensitivity, direction = direction, sender = sender, app = null, thread = null, state = "active", type = type,
    )

    private fun found(kind: String, value: String, ms: Long? = null, attrs: Map<String, String> = emptyMap(), state: UserState = UserState.AUTO, by: String = "rules") =
        StoredExtraction("x-$kind-$value", "i1", kind, value, 0, value.length, 0.9f, by, ms, attrs, state)

    private fun link(name: String, type: EntityType, state: UserState = UserState.AUTO) = LinkView(
        Link("l-$name", "item", "i1", "mentions", "entity", "e-$name", 0.9f, "i1", null, "extractor:rules", state), name, "e-$name", type,
    )

    private fun todo(state: String = "open", user: UserState = UserState.AUTO) =
        Commitment("c-$state-$user", "i1", "mine", null, "Do it", null, state, 0.8f, user)

    private fun detail(
        item: Item = item(), found: List<StoredExtraction> = emptyList(), links: List<LinkView> = emptyList(), todos: List<Commitment> = emptyList(),
        origin: Origin? = null, app: String? = null, transcript: TranscriptInfo? = null, visits: Int? = null,
    ) = ItemDetail(item, found, links, todos, transcript = transcript, origin = origin, originApp = app, visits = visits)

    private fun keys(d: ItemDetail) = NoteFacts.of(d).map { it.key }
    private fun row(d: ItemDetail, key: FactKey) = NoteFacts.of(d).firstOrNull { it.key == key }
    private fun words(f: NoteFact?) = f?.values?.map { (it as FactValue.Words).text }

    @Test fun aPlainNoteHasOnlyWhereItCameFromAndWhenSoNoTable() {
        val facts = NoteFacts.of(detail(app = "  "))
        assertEquals(listOf(FactKey.FROM, FactKey.SAVED), facts.map { it.key })
        assertEquals(FactValue.Source(CaptureSource.MANUAL, null), facts[0].values.single())
        assertEquals(FactValue.Moment(at), facts[1].values.single())
        assertFalse(NoteFacts.worthATable(facts))
    }

    @Test fun theAppItCameFromIsNamed() {
        assertEquals(FactValue.Source(CaptureSource.NOTIFICATION, "WhatsApp"), row(detail(item(source = CaptureSource.NOTIFICATION), app = " WhatsApp "), FactKey.FROM)!!.values.single())
    }

    @Test fun oneFactBeyondThoseTwoMakesATable() {
        assertTrue(NoteFacts.worthATable(NoteFacts.of(detail(found = listOf(found("amount", "INR 500"))))))
    }

    @Test fun aCallOrAStayHasNoRows() {
        assertEquals(emptyList(), NoteFacts.of(detail(item(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG), found = listOf(found("person", "Riya")))))
        assertEquals(emptyList(), NoteFacts.of(detail(item(kind = ItemKind.STAY, source = CaptureSource.PLACES), links = listOf(link("Home", EntityType.PLACE)))))
    }

    private fun call(c: CallDetails, sensitivity: Sensitivity = Sensitivity.PERSONAL) =
        item(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG, sensitivity = sensitivity).copy(call = c)

    private fun stay(st: StayDetails, sensitivity: Sensitivity = Sensitivity.PERSONAL) =
        item(kind = ItemKind.STAY, source = CaptureSource.PLACES, sensitivity = sensitivity).copy(stay = st)

    private val toit = StayDetails(12.97, 77.64, 35.0, at, at + 2 * 3_600_000L + 25 * 60_000L, placeId = "p1", placeName = "Toit")

    @Test fun aCallSaysWhoWhichWayWhenHowLongAndTheNumberOfANamedCaller() {
        val c = CallDetails("+91 98450 12345", "Riya", CallType.OUTGOING, at, 372)
        val facts = NoteFacts.of(detail(call(c), found = listOf(found("person", "Asha"))))
        assertEquals(listOf(FactKey.WHO, FactKey.WHICH_WAY, FactKey.WHEN, FactKey.HOW_LONG, FactKey.NUMBER), facts.map { it.key })
        assertEquals(
            listOf<FactValue>(FactValue.Caller(c), FactValue.CallKind(CallType.OUTGOING), FactValue.Moment(at), FactValue.Duration(372), FactValue.Words("+91 98450 12345")),
            facts.map { it.values.single() },
        )
        assertTrue(facts.none { it.alert })
        assertTrue(NoteFacts.worthATable(facts))
    }

    @Test fun aMissedCallIsMarkedAndHasNoLength() {
        for (type in listOf(CallType.MISSED, CallType.VOICEMAIL)) {
            val facts = NoteFacts.of(detail(call(CallDetails("+91 80 4719 2200", null, type, at, 0))))
            // no name: the number is who, so it is not said twice
            assertEquals(listOf(FactKey.WHO, FactKey.WHICH_WAY, FactKey.WHEN), facts.map { it.key }, "$type")
            assertEquals(listOf(FactKey.WHICH_WAY), facts.filter { it.alert }.map { it.key }, "$type")
        }
        for (type in listOf(CallType.INCOMING, CallType.REJECTED)) {
            val facts = NoteFacts.of(detail(call(CallDetails("+91 80 4719 2200", "Asha", type, at, 9))))
            assertTrue(facts.none { it.alert }, "$type")
            assertTrue(facts.any { it.key == FactKey.HOW_LONG }, "$type")
        }
        // a blank number is not a row
        assertNull(row(detail(call(CallDetails(" ", "Asha", CallType.INCOMING, at, 9))), FactKey.NUMBER))
    }

    @Test fun aStaySaysThePlaceWhenHowLongHowManyStaysAndHowSure() {
        val facts = NoteFacts.of(detail(stay(toit), links = listOf(link("Home", EntityType.PLACE)), visits = 6))
        assertEquals(listOf(FactKey.PLACE, FactKey.WHEN, FactKey.HOW_LONG, FactKey.VISITS, FactKey.ACCURACY), facts.map { it.key })
        assertEquals(
            listOf<FactValue>(FactValue.StayPlace(toit), FactValue.Span(toit.arrivedAt, toit.leftAt), FactValue.Duration(8700), FactValue.Visits(6), FactValue.Distance(35.0)),
            facts.map { it.values.single() },
        )
    }

    @Test fun theStaysAtAPlaceAreCountedOnlyForANamedPlaceAndNeverOnASensitiveNote() {
        assertNull(row(detail(stay(toit.copy(placeId = null, placeName = null)), visits = 6), FactKey.VISITS))
        assertNull(row(detail(stay(toit, Sensitivity.SENSITIVE), visits = 6), FactKey.VISITS))
        assertNull(row(detail(stay(toit), visits = 0), FactKey.VISITS))
        assertNull(row(detail(stay(toit), visits = null), FactKey.VISITS))
        assertEquals(FactValue.Visits(1), row(detail(stay(toit), visits = 1), FactKey.VISITS)!!.values.single())
    }

    @Test fun aSensitiveCallOrStayShowsWhatItIsAndNothingFromOtherNotes() {
        // its own details are what it is (as a sensitive note's text is shown on its page); only the count of other stays is held back
        val c = CallDetails("+91 98450 12345", "Riya", CallType.INCOMING, at, 40)
        assertEquals(NoteFacts.of(detail(call(c))), NoteFacts.of(detail(call(c, Sensitivity.SENSITIVE))))
        assertEquals(
            NoteFacts.of(detail(stay(toit))).map { it.key },
            NoteFacts.of(detail(stay(toit, Sensitivity.SENSITIVE), visits = 6)).map { it.key },
        )
    }

    @Test fun aSensitiveNoteShowsOnlyHowItCameInAndWhen() {
        val d = detail(
            item(sensitivity = Sensitivity.SENSITIVE, sender = "HDFC Bank", direction = Direction.INCOMING),
            found = listOf(found("amount", "INR 4999"), found("date", "today", at)), links = listOf(link("HDFC Bank", EntityType.ORG)), todos = listOf(todo()),
        )
        assertEquals(listOf(FactKey.FROM, FactKey.SAVED), keys(d))
    }

    @Test fun whatThePersonRemovedNeverShows() {
        val d = detail(
            found = listOf(found("person", "Riya", state = UserState.REJECTED), found("place", "Toit"), found("amount", "INR 9", state = UserState.REJECTED)),
            links = listOf(link("Asha", EntityType.PERSON, UserState.REJECTED), link("Indiranagar", EntityType.PLACE, UserState.REJECTED)),
            todos = listOf(todo(user = UserState.REJECTED)),
        )
        assertNull(row(d, FactKey.WHO))
        assertNull(row(d, FactKey.AMOUNT))
        assertNull(row(d, FactKey.TODO))
        assertEquals(listOf("Toit"), words(row(d, FactKey.WHERE)))
    }

    @Test fun noRemovedFactOfAnyKindShows() {
        val no = UserState.REJECTED
        val d = detail(
            found = listOf(
                found("date", "Friday", at, state = no), found("booking", "6E 2134", attrs = mapOf(BookingAttrs.REF to "ABX12K"), state = no),
                found("org", "Toit", state = no), found("place", "Indiranagar", state = no),
            ),
            links = listOf(link("Flat move", EntityType.PROJECT, no), link("Acme", EntityType.ORG, no)),
        )
        for (k in listOf(FactKey.WHEN, FactKey.BOOKING, FactKey.ORG, FactKey.WHERE, FactKey.TOPIC)) assertNull(row(d, k), "$k")
        assertFalse(NoteFacts.worthATable(NoteFacts.of(d)))
        // a removed booking does not hide one that was kept
        val kept = detail(found = listOf(found("booking", "old", attrs = mapOf(BookingAttrs.REF to "R1"), state = no), found("booking", "new", attrs = mapOf(BookingAttrs.REF to "R2"))))
        assertEquals(listOf("R2"), words(row(kept, FactKey.BOOKING)))
    }

    @Test fun whoIsTheSenderFirstThenLinksThenFoundOnceEach() {
        val d = detail(
            item(sender = "Riya Sharma", direction = Direction.INCOMING),
            found = listOf(found("person", "riya sharma"), found("person", "Kabir")), links = listOf(link("Asha", EntityType.PERSON), link("  ", EntityType.PERSON)),
        )
        assertEquals(listOf("Riya Sharma", "Asha", "Kabir"), words(row(d, FactKey.WHO)))
    }

    @Test fun aSenderOfAMessageThePersonSentIsNotWho() {
        assertNull(row(detail(item(sender = "Me", direction = Direction.OUTGOING)), FactKey.WHO))
    }

    @Test fun moreThanThreeValuesAreCounted() {
        val d = detail(found = listOf("A", "B", "C", "D", "E").map { found("person", it) })
        val who = row(d, FactKey.WHO)!!
        assertEquals(listOf("A", "B", "C"), words(who))
        assertEquals(2, who.more)
        assertEquals(0, row(detail(found = listOf("A", "B", "C").map { found("person", it) }), FactKey.WHO)!!.more)
    }

    @Test fun datesAreInOrderOnceEachTwoAtMostAndADayIsADay() {
        val day = 86_400_000L
        val d = detail(
            found = listOf(
                found("date", "Friday", at + 3 * day, mapOf(DateAttrs.PRECISION to "day")), found("date", "Monday 9", at + day), found("date", "Mon", at + day),
                found("date", "later", at + 9 * day), found("date", "no time"),
            ),
        )
        val w = row(d, FactKey.WHEN)!!
        assertEquals(listOf(FactValue.Moment(at + day), FactValue.Moment(at + 3 * day, dayOnly = true)), w.values)
        assertEquals(1, w.more)
    }

    @Test fun aDueTimeIsItsOwnRow() {
        assertEquals(listOf(FactValue.Moment(at + 5)), row(detail(item().copy(dueAt = at + 5)), FactKey.DUE)!!.values)
    }

    @Test fun aBookingShowsItsReferenceAndItsTypeNamesTheRow() {
        val d = detail(found = listOf(found("booking", "IndiGo 6E 2134", attrs = mapOf(BookingAttrs.REF to " ABX12K ", BookingAttrs.TYPE to "flight")), found("booking", "other")))
        val b = row(d, FactKey.BOOKING)!!
        assertEquals(listOf("ABX12K"), words(b))
        assertEquals("flight", b.kind)
        assertEquals(listOf("IndiGo 6E 2134"), words(row(detail(found = listOf(found("booking", " IndiGo 6E 2134 "))), FactKey.BOOKING)))
    }

    @Test fun aTopicIsOnlyAProjectItIsLinkedTo() {
        val d = detail(found = listOf(found("org", "Acme")), links = listOf(link("Flat move", EntityType.PROJECT), link("Acme Corp", EntityType.ORG)))
        assertEquals(listOf("Flat move"), words(row(d, FactKey.TOPIC)))
        assertEquals(listOf("Acme Corp", "Acme"), words(row(d, FactKey.ORG)))
    }

    @Test fun openToDosAreCounted() {
        val d = detail(todos = listOf(todo(), todo(user = UserState.KEPT), todo(state = "done"), todo(user = UserState.REJECTED)))
        assertEquals(listOf(FactValue.Count(2)), row(d, FactKey.TODO)!!.values)
        assertNull(row(detail(todos = listOf(todo(state = "done"))), FactKey.TODO))
    }

    @Test fun amountsAreKeptOnceEach() {
        assertEquals(listOf("INR 32000", "INR 150000"), words(row(detail(found = listOf(found("amount", "INR 32000"), found("amount", "INR 150000"), found("amount", " INR 32000"))), FactKey.AMOUNT)))
    }

    @Test fun theSiteIsTheHostOfAWebWayBackOrOfALinkNote() {
        val web = Origin("i1", OriginKind.WEB, url = "https://www.zomato.com/bangalore/toit", at = at)
        assertEquals(listOf("zomato.com"), words(row(detail(origin = web), FactKey.SITE)))
        assertEquals(listOf("example.org"), words(row(detail(item(type = NoteType.LINK, text = "read https://example.org/a later")), FactKey.SITE)))
        // a note that is not a link does not get the site of an address in its words
        assertNull(row(detail(item(text = "read https://example.org/a later")), FactKey.SITE))
        // nor does a way back that is not on the web
        assertNull(row(detail(origin = Origin("i1", OriginKind.APP, app = "WhatsApp", at = at)), FactKey.SITE))
    }

    @Test fun eachTypeLeadsWithWhatItIsAbout() {
        val all = listOf(found("date", "Friday", at), found("place", "Toit"), found("person", "Riya"), found("amount", "INR 1"))
        assertEquals(FactKey.WHO, keys(detail(item(type = NoteType.MESSAGE), found = all)).first())
        assertEquals(listOf(FactKey.WHEN, FactKey.WHERE), keys(detail(item(type = NoteType.EVENT), found = all)).take(2))
        assertEquals(listOf(FactKey.AMOUNT, FactKey.WHEN), keys(detail(item(type = NoteType.DOCUMENT), found = all)).take(2))
        assertEquals(listOf(FactKey.FROM, FactKey.SAVED), keys(detail(item(type = NoteType.SCREENSHOT), found = all)).take(2))
        val web = Origin("i1", OriginKind.WEB, url = "https://example.org/", at = at)
        assertEquals(FactKey.SITE, keys(detail(item(type = NoteType.LINK), found = all, origin = web)).first())
        // otherwise the one order, ending with where it came from and when
        assertEquals(listOf(FactKey.WHEN, FactKey.WHO, FactKey.WHERE, FactKey.AMOUNT, FactKey.FROM, FactKey.SAVED), keys(detail(found = all)))
    }

    @Test fun everyTypeOrdersEveryKeyOnce() {
        for (t in NoteType.entries) assertEquals(FactKey.entries.toSet(), NoteFacts.order(t).toSet(), "$t")
        for (t in NoteType.entries) assertEquals(FactKey.entries.size, NoteFacts.order(t).size, "$t")
    }

    @Test fun theTableIsShortAndAlwaysSaysWhereItCameFromAndWhen() {
        val d = detail(
            item().copy(dueAt = at),
            found = listOf(found("booking", "B"), found("date", "d", at), found("person", "P"), found("place", "Q"), found("amount", "INR 1"), found("org", "O")),
            links = listOf(link("T", EntityType.PROJECT)), todos = listOf(todo()),
        )
        val facts = NoteFacts.of(d)
        assertEquals(NoteFacts.MAX_ROWS, facts.size)
        assertEquals(listOf(FactKey.BOOKING, FactKey.WHEN, FactKey.DUE, FactKey.WHO, FactKey.FROM, FactKey.SAVED), facts.map { it.key })
        // a screenshot keeps them first
        assertEquals(listOf(FactKey.FROM, FactKey.SAVED, FactKey.BOOKING, FactKey.WHEN, FactKey.DUE, FactKey.WHO), keys(d.copy(item = d.item.copy(type = NoteType.SCREENSHOT))))
    }

    @Test fun theTokensAllowAsManyRowsAsTheFacts() {
        assertEquals(NoteFacts.MAX_ROWS, io.github.namanwtf.engram.ui.theme.NoteTokens.MaxFactRows)
    }

    /** The person's summary and Atom's digest both exist (D428): the facts do not depend on either, so what was found still shows. */
    @Test fun theFactsStayWhenThePersonAndAtomBothSummarised() {
        val found = listOf(found("date", "Friday", at, by = "atom"), found("org", "Toit", by = "atom"), found("person", "Riya"))
        val plain = detail(item(type = NoteType.MESSAGE), found = found)
        val both = detail(item(type = NoteType.MESSAGE).copy(summary = "Said yes", atom = AtomDigest("Dinner", "Riya asks about dinner", "m")), found = found)
        assertEquals(NoteFacts.of(plain), NoteFacts.of(both))
        assertEquals(listOf(FactKey.WHO, FactKey.WHEN, FactKey.ORG, FactKey.FROM, FactKey.SAVED), keys(both))
    }

    @Test fun amountsAreWrittenTheWayThePhoneWritesMoney() {
        val india = Locale.forLanguageTag("en-IN")
        assertEquals("₹32,000", NoteFacts.amountText("INR 32000", india))
        assertEquals("$150,000", NoteFacts.amountText("USD 150000", Locale.US))
        assertEquals("₹1,200.50", NoteFacts.amountText("INR 1200.50", india))
        assertEquals("₹1,200", NoteFacts.amountText("INR 1200.00", india))
        assertEquals("$12.50", NoteFacts.amountText("USD 12.5", Locale.US))
        // anything else as kept
        assertEquals("about 40 rupees", NoteFacts.amountText(" about 40 rupees ", india))
        assertEquals("XYZ 12", NoteFacts.amountText("XYZ 12", india))
    }

    @Test fun whoWroteWhatWasCaptured() {
        val t = TranscriptInfo("i1", "a1", "m", "en", 0.9f, at, at, UserState.AUTO)
        val voice = item(type = NoteType.VOICE, source = CaptureSource.VOICE, kind = ItemKind.VOICE)
        assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(voice, transcript = t)))
        assertEquals(CapturedBy.TRANSCRIPT_CORRECTED, capturedBy(detail(voice, transcript = t.copy(userState = UserState.CORRECTED))))
        // a transcript is said whatever the note's type: the person may retype a voice note, and a screenshot a voice note joined (D320)
        // holds the recording's transcript; a model's words are never said to be the person's
        for (type in listOf(NoteType.NOTE, NoteType.JOURNAL, NoteType.LEARNED)) {
            assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(voice.copy(type = type), transcript = t)), "$type")
        }
        val joined = item(type = NoteType.SCREENSHOT, source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT)
        assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(joined, transcript = t)))
        assertEquals(CapturedBy.TRANSCRIPT_CORRECTED, capturedBy(detail(joined, transcript = t.copy(userState = UserState.CORRECTED))))
        val shared = item(type = NoteType.NOTE, source = CaptureSource.SHARE)
        assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(shared, transcript = t)))
        val message = item(type = NoteType.MESSAGE, source = CaptureSource.NOTIFICATION, sender = "Riya", direction = Direction.INCOMING)
        assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(message, transcript = t)))
        // words the person wrote on a voice note before any transcript are kept as a corrected record with no model: theirs
        assertEquals(CapturedBy.YOU, capturedBy(detail(voice.copy(type = NoteType.JOURNAL), transcript = t.copy(modelId = "", userState = UserState.CORRECTED))))
        assertEquals(CapturedBy.TRANSCRIPT, capturedBy(detail(voice, transcript = t.copy(modelId = ""))))
        assertEquals(CapturedBy.YOU, capturedBy(detail(voice)))
        assertEquals(CapturedBy.SENDER, capturedBy(detail(item(source = CaptureSource.NOTIFICATION, sender = "Riya", direction = Direction.INCOMING), app = "WhatsApp")))
        assertEquals(CapturedBy.APP, capturedBy(detail(item(source = CaptureSource.NOTIFICATION, sender = " ", direction = Direction.INCOMING), app = "Uber")))
        assertEquals(CapturedBy.CAPTURED, capturedBy(detail(item(source = CaptureSource.NOTIFICATION))))
        assertEquals(CapturedBy.YOU, capturedBy(detail(item(source = CaptureSource.MANUAL))))
        assertEquals(CapturedBy.SHARED, capturedBy(detail(item(source = CaptureSource.SHARE))))
        assertEquals(CapturedBy.SHARED, capturedBy(detail(item(source = CaptureSource.CLIPBOARD))))
        assertEquals(CapturedBy.CALENDAR, capturedBy(detail(item(source = CaptureSource.CALENDAR))))
        assertEquals(CapturedBy.CAPTURED, capturedBy(detail(item(source = CaptureSource.SCREENSHOT))))
    }
}
