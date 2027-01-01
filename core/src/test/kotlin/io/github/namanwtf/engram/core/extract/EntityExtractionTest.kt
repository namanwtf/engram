package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EntityExtractionTest {

    private fun names(text: String): List<String> = extract(text).people().map { it.value }
    private fun amount(text: String): List<String> = extract(text).amounts().map { it.value }

    // ---- people ----

    @Test fun fromAsha() {
        val p = extract("from Asha").people().single()
        assertEquals("Asha", p.value)
        assertEquals(0.85f, p.confidence)
    }

    @Test fun greetingCue() {
        val text = "Hi Asha, are you there?"
        val p = extract(text).people().single()
        assertEquals("Asha", p.span(text))
    }

    @Test fun withDrRao() {
        val text = "with Dr. Rao"
        val p = extract(text).people().single()
        assertEquals("Dr. Rao", p.value)
        assertEquals("Dr. Rao", p.span(text))
        assertEquals(0.9f, p.confidence)
    }

    @Test fun nameThenSpeechVerb() = assertEquals(listOf("Asha"), names("Asha said she is late"))
    @Test fun askRahul() = assertEquals(listOf("Rahul"), names("please ask Rahul about it"))
    @Test fun mention() = assertEquals(listOf("priya"), names("ping @priya about the deck"))
    @Test fun twoWordName() = assertEquals(listOf("Asha Verma"), names("Please call Asha Verma tomorrow"))

    @Test fun chatSenderLine() {
        val p = extract("Asha: hello there").people().single()
        assertEquals("Asha", p.value)
        assertEquals(0.8f, p.confidence)
    }

    @Test fun whatsappExportLine() {
        val p = extract("12/12/2026, 10:30 - Rahul Sharma: see you then").people().single()
        assertEquals("Rahul Sharma", p.value)
    }

    @Test fun capitalisedWordInTheMiddleIsAWeakGuess() {
        val p = extract("did you see what Kavya posted").people().single()
        assertEquals("Kavya", p.value)
        assertEquals(0.6f, p.confidence)
    }

    @Test fun hinglishNameWithParticle() = assertEquals(listOf("Rahul"), names("Rahul ne bola ki aa raha hai"))

    @Test fun devanagariTitle() = assertEquals(listOf("डॉ. वर्मा"), names("डॉ. वर्मा से मिलना है"))
    @Test fun devanagariHonorific() = assertEquals(listOf("मेहता"), names("मेहता जी आ गए"))
    @Test fun devanagariCommonName() = assertEquals(listOf("राहुल"), names("राहुल ने कहा"))
    @Test fun devanagariHaanJiIsNotAName() = assertEquals(emptyList(), names("हाँ जी ठीक है"))

    @Test fun monthsAndWeekdaysAreNeverPeople() {
        assertEquals(emptyList(), names("from December"))
        assertEquals(emptyList(), names("meet with Friday"))
        assertEquals(emptyList(), names("see you on Monday"))
    }

    @Test fun brandsAndSentenceStartersAreNeverPeople() {
        assertEquals(emptyList(), names("order from Amazon"))
        assertEquals(emptyList(), names("Thanks for the update"))
        assertEquals(emptyList(), names("Please send it today"))
        assertEquals(emptyList(), names("Kal Aaj Parso"))
    }

    @Test fun labelsAreNotChatSenders() {
        assertEquals(emptyList(), names("Reminder: bring the laptop"))
        assertEquals(emptyList(), names("Total Amount: Rs 500"))
    }

    @Test fun shoutingTextHasNoPeople() = assertEquals(emptyList(), names("YOUR PARCEL IS OUT FOR DELIVERY TODAY"))

    @Test fun titleCaseTextHasNoBarePeople() = assertEquals(emptyList(), names("the Quick Brown Fox Jumps Over The Lazy Dog Again"))

    @Test fun merchantNamesAfterAllCapsAreNotPeople() =
        assertEquals(emptyList(), names("Rs 450.00 debited on 11-12-26 to ABC Store."))

    @Test fun placesAfterAtAreNotPeople() = assertEquals(emptyList(), names("Table booked at Olive Bistro tonight"))

    @Test fun ordinaryCapitalisedWordsAreNotPeople() {
        // capitalised common words, the shape screen text and headings throw at the rules, must never become people
        assertEquals(emptyList(), names("opened Search and Music and went Home"))
        assertEquals(emptyList(), names("tapped Settings then Camera then Gallery"))
        assertEquals(emptyList(), names("flip the Head over the Tail of the Pair"))
    }

    @Test fun technicalAndRoleTermsAreNotPeople() {
        assertEquals(emptyList(), names("spoke to the Engineer and the Tester about it"))
        assertEquals(emptyList(), names("the Marketing and Sales reports are ready"))
        assertEquals(emptyList(), names("enable Bluetooth for Device Pairing"))
    }

    @Test fun realNameInTheSameShapeStillIs() {
        // the guard is about dictionary words, not about the weak bare-capitalised cue: a real name there still counts
        assertEquals(listOf("Giang"), names("did you see what Giang posted"))
        assertEquals(listOf("Kavya"), names("opened the note Kavya shared"))
    }

    // ---- amounts ----

    @Test fun rupeeSymbolWithGrouping() = assertEquals(listOf("INR 1200"), amount("₹1,200"))
    @Test fun rsWithDot() = assertEquals(listOf("INR 500"), amount("Rs. 500"))
    @Test fun rsWithoutSpace() = assertEquals(listOf("INR 500"), amount("Rs.500/-"))
    @Test fun inrWithDecimals() = assertEquals(listOf("INR 1200.50"), amount("INR 1200.50"))
    @Test fun dollar() = assertEquals(listOf("USD 20"), amount("$20"))
    @Test fun usdCode() = assertEquals(listOf("USD 20"), amount("USD 20"))
    @Test fun rupeesBefore() = assertEquals(listOf("INR 300"), amount("rupees 300"))
    @Test fun rupeesAfter() = assertEquals(listOf("INR 500"), amount("500 rupees"))
    @Test fun indianGrouping() = assertEquals(listOf("INR 120000"), amount("Rs 1,20,000"))
    @Test fun scaleWords() = assertEquals(listOf("INR 5000", "INR 150000"), amount("Rs 5k and ₹1.5 lakh"))
    @Test fun devanagariAmount() = assertEquals(listOf("INR 500"), amount("₹ ५००"))
    @Test fun hindiRupaye() = assertEquals(listOf("INR 300"), amount("300 रुपये"))
    @Test fun euro() = assertEquals(listOf("EUR 15.50"), amount("€15.50"))
    @Test fun trailingZerosAreKept() = assertEquals(listOf("INR 450.00"), amount("Rs 450.00 debited"))
    @Test fun spanCoversTheWholeAmount() {
        val text = "paid ₹1,200 yesterday"
        assertEquals("₹1,200", extract(text).amounts().single().span(text))
    }
    @Test fun plainNumbersAreNotAmounts() {
        assertEquals(emptyList(), amount("I have 500 followers"))
        assertEquals(emptyList(), amount("room 1200"))
    }
    @Test fun bareRsInsideAWordIsNotACurrency() = assertEquals(emptyList(), amount("hours 500"))

    // ---- places and organisations ----

    @Test fun cityAfterACue() {
        val p = extract("I will be in mumbai next week").places().single()
        assertEquals("mumbai", p.value)
        assertEquals(0.85f, p.confidence)
    }

    @Test fun capitalisedCityAnywhere() = assertEquals(0.75f, extract("Delhi is cold").places().single().confidence)

    @Test fun airportName() = assertEquals("Delhi Airport", extract("meet me at Delhi Airport").places().single().value)

    @Test fun devanagariCity() = assertEquals("दिल्ली", extract("मैं दिल्ली जा रहा हूँ").places().single().value)

    @Test fun orgBySuffix() {
        val orgs = extract("HDFC Bank and Tata Consultancy Services Pvt Ltd").orgs().map { it.value }
        assertEquals(listOf("HDFC Bank", "Tata Consultancy Services Pvt Ltd"), orgs)
    }

    @Test fun suffixAloneIsNotAnOrg() = assertTrue(extract("the bank was closed and the company is Ltd").orgs().isEmpty())
}
