package io.github.namanwtf.engram.core.extract

import java.util.Locale

/** Small closed word lists used to keep entity rules conservative: places, IATA codes, names, and words that are not names. */
internal object Gazetteer {
    private fun set(s: String): Set<String> = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

    /** Single-word cities and regions (lower case). Multi-word ones are in [CITY_PHRASES]. */
    val CITIES: Set<String> = set(
        """
        delhi mumbai bombay bangalore bengaluru chennai kolkata calcutta hyderabad pune ahmedabad jaipur lucknow
        chandigarh gurgaon gurugram noida ghaziabad faridabad kochi cochin thiruvananthapuram trivandrum goa indore
        bhopal nagpur patna ranchi surat vadodara nashik coimbatore madurai mysore mysuru mangalore visakhapatnam
        vizag vijayawada guwahati bhubaneswar dehradun shimla manali amritsar ludhiana jodhpur udaipur agra varanasi
        kanpur allahabad prayagraj srinagar leh raipur thane kerala punjab gujarat rajasthan maharashtra karnataka
        london paris dubai singapore tokyo sydney toronto berlin bangkok kathmandu colombo dhaka doha
        seattle boston chicago melbourne amsterdam zurich istanbul seoul beijing shanghai
        """,
    )
    val CITY_PHRASES: Set<String> = setOf(
        "new delhi", "navi mumbai", "new york", "san francisco", "hong kong", "abu dhabi", "los angeles", "kuala lumpur",
    )
    val CITIES_DEV: Set<String> = set(
        "दिल्ली मुंबई बेंगलुरु बैंगलोर चेन्नई कोलकाता हैदराबाद पुणे जयपुर लखनऊ अहमदाबाद भोपाल इंदौर पटना गोवा चंडीगढ़ चंडीगढ नोएडा गुरुग्राम",
    )

    fun isCity(token: String): Boolean = token.lowercase(Locale.ROOT) in CITIES || token.lowercase(Locale.ROOT) in CITY_PHRASES

    val IATA: Set<String> = set(
        """
        DEL BOM BLR MAA HYD CCU AMD PNQ GOI COK TRV JAI LKO PAT IXC GAU BBI IDR NAG VNS SXR ATQ IXB IXR RPR IXM CJB VTZ UDR
        DED IXE CCJ IXZ AGR BHO RAJ SHL IMF DIB JDH GOX HBX VGA TIR IXA AJL
        DXB AUH DOH SIN BKK KUL HKG LHR LGW CDG FRA AMS JFK EWR SFO LAX ORD IAD YYZ SYD MEL NRT HND ICN PEK PVG DAC CMB KTM
        MLE IST ZRH FCO MAD BCN MUC DME JED RUH MCT KWI BAH SHJ DMK CGK MNL SEA BOS ATL DFW MIA YVR
        """,
    )

    /** Three-letter capitals that look like airport pairs but are not. */
    val NOT_IATA: Set<String> = set("PNR THE AND FOR NOT PAX SMS OTP UPI YOU ARE BUT ALL ANY NEW OLD ONE TWO ETA ETD ASAP FYI IST PDF URL APP")

    val AIRLINE_CODES: Set<String> = set(
        "6E AI UK SG IX QP G8 I5 S2 9W 2T EK QR EY SQ BA LH AF KL TK UA AA DL QF CX TG MH VS ET SV WY GF KU FZ G9 TR AK",
    )

    /** Hindi first names written in Devanagari: with a particle ("राहुल ने") or on their own they count as people. */
    val NAMES_DEV: Set<String> = set(
        """
        राहुल आशा प्रिया अमित सुनीता रवि सीमा पूजा रोहित अंजलि नेहा विक्रम संजय अजय दीपक मोहित सुरेश रमेश किरण कविता मनीष अनिल
        सुमित निधि श्वेता स्वाति सोनिया आरती अर्जुन विजय राजेश महेश सुनील प्रदीप मीना रीना सपना शिल्पा अनुराग गौरव आकाश
        """,
    )
    val DEV_NOT_NAMES: Set<String> = set("हाँ हां नहीं ठीक अच्छा ओके जी सुनिए अरे हम मैं आप तुम वो यह कल आज परसों नमस्ते नमस्कार धन्यवाद शुक्रिया साहब सर मैडम भाई दीदी")

    private val STOP: Set<String> = set(
        """
        i the this that these those we you he she they it and but so or if then also just please sure yes no not now today tomorrow
        tonight yesterday good morning evening night afternoon hello hi hey hii welcome sorry thanks thank thankyou ok okay can could
        would should shall do does did is are was were have has had what when where why how who which let any some all every
        each both one two three four five six seven eight nine ten first second last next one another other such very much many more
        most only own same than too again here there up down out off over under about after before because while until during
        everyone someone anyone nobody nothing everything anything somebody everybody anybody people team customer customers support
        admin manager boss sir madam mr mrs ms dr prof guys all folks friends group dear regards best cheers yours sincerely
        reminder note alert update updates subject from to cc bcc date time re fwd status booking pnr hotel flight train bus cab
        address phone email message warning notice important urgent sent total amount balance ref reference id otp ticket seat gate
        terminal dep arr departure arrival check checkin checkout appointment meeting event invoice order delivery tracking your my
        our his her their mine yours ours new old big small free paid due overdue available pending confirmed cancelled completed
        main mai mein mujhe mera meri mere tum tumhe tumhara tera teri aap aapko aapka hum hume humne humara wo woh yeh ye is us isko
        usko inko unko kal aaj parso abhi phir fir bas toh aur lekin par magar agar jab tab kya kab kaise kyun kahan kaun kitna haan
        han nahi nahin nhi acha accha achha theek thik ji bhai bhaiya didi yaar dost sahab bhabhi uncle aunty beta beti papa mummy
        mom dad bilkul zaroor pakka sach arre are oye namaste namaskar shukriya dhanyavaad
        whatsapp gmail google facebook instagram twitter youtube linkedin uber ola swiggy zomato amazon flipkart paytm phonepe gpay
        upi sms otp jio airtel vodafone bsnl indigo vistara spicejet akasa airasia emirates irctc hdfc icici sbi axis kotak pnb
        android iphone apple microsoft windows zoom teams slack meet netflix spotify hotstar prime telegram signal outlook yahoo
        excel word pdf ceo cto hr ai redbus oyo airbnb rapido
        diwali holi eid christmas easter navratri dussehra pongal onam lohri baisakhi ramzan ramadan janmashtami puja
        trip info details itinerary confirmation payment offer deal tip fyi summary agenda location venue notes todo action hyatt marriott taj hilton oberoi
        store shop mart restaurant cafe office school college home house room car bike phone laptop file files document invoice
        india indian english hindi hinglish
        monday tuesday wednesday thursday friday saturday sunday mon tue tues wed thu thur thurs fri sat sun
        january february march april may june july august september october november december jan feb mar apr jun jul aug sep sept oct nov dec
        """,
    )

    /**
     * Labels, place words and form fields that are never a person even though they are capitalised ("Passenger: ...",
     * "Park Avenue", "Taj Palace"). Kept apart from [STOP] so place suffixes still count as part of a place name.
     */
    private val NOT_A_NAME: Set<String> = set(
        """
        passenger passengers return returns departure departing arrival arriving avenue street lane plaza palace airport junction mall park road nagar colony
        market temple beach fort lake circle chowk bazaar bazar tower towers heights residency inn lodge villa pickup drop dropoff fare price cost fee fees
        tax taxes rate quantity qty item name gender age mobile contact destination source origin route stay nights guests class coach berth fromdate todate
        pax ticketno helpline website url link code coupon promo voucher discount cashback
        """,
    )

    /**
     * Ordinary English words that are not names but that a capitalised heading, a UI label or a technical note throws at the person rules
     * ("Search", "Music", "Engineer", "Device", "Maps"). A capitalised common word alone is the weakest of all the person cues, and screen
     * text and web pages are full of them, so these are never a person even capitalised. Kept apart from [STOP] (which drives sentence and
     * org trimming) and from [NOT_A_NAME] (place and form words) so each list stays about one thing. Deliberately broad: a missed borderline
     * name costs far less than a People list full of headings. Real names that happen to be a dictionary word (a surname "Head", say) are the
     * price of that, and the cue rules still find such a name next to "from", "Hi", "@" or a speech verb.
     */
    private val COMMON: Set<String> = set(
        """
        search find filter sort browse explore discover home profile account settings setting preferences options menu dashboard overview
        music video videos photo photos picture pictures gallery camera image images audio media player play pause stop record recording
        device devices pairing paired connect connected disconnect bluetooth wifi network mobile data hotspot screen display keyboard mouse
        battery storage memory cache backup restore sync syncing reset upgrade downgrade install uninstall setup login logout signin signout
        signup register password passcode pin fingerprint unlock lock security privacy permission permissions notification notifications
        download downloads upload share shared sharing export import open close save saved cancel submit send receive delete remove add create
        edit editing update updating refresh reload retry continue finish start started stop stopped next previous back forward skip done
        maps map location locations navigation directions route routes nearby search settings calendar clock alarm timer stopwatch weather
        engineer engineering developer development designer design tester testing qa analyst analytics manager management director founder
        founders intern interns lead leads consultant consulting officer executive assistant associate coordinator specialist supervisor
        architect scientist researcher research accountant accounting marketing sales support operations product products project projects
        head tail pair pairs face faces hand hands foot feet body heart brain mind level levels point points score scores line lines row rows
        column columns page pages section sections chapter title titles header footer sidebar panel panels button buttons field fields form
        forms table tables chart charts graph graphs report reports review reviews summary summaries overview version versions release build
        builds draft drafts sample samples example examples demo template templates default custom general basic advanced standard premium
        feature features tool tools service services system systems module modules plugin plugins widget widgets dialog toast banner popup
        test tests task tasks goal goals plan plans meeting call note file folder document documents link links image text label value values
        type types kind kinds mode modes state states step steps phase stage stages status info detail details content contents category
        north south east west top bottom left right center centre middle front rear inner outer upper lower
        """,
    )

    /** Words that are common English / Hinglish words, labels or brands (cities excluded). */
    fun isCommonWord(token: String): Boolean = token.lowercase(Locale.ROOT) in STOP

    /** True for words that are never a person's name: common words, labels, brands, weekdays, months, cities. */
    fun isNotName(token: String): Boolean {
        val l = token.lowercase(Locale.ROOT)
        if (l in STOP || l in NOT_A_NAME || l in COMMON || l in CITIES) return true
        val n = Lexicon.norm(token)
        return Lexicon.WEEKDAYS.map.containsKey(n) || Lexicon.MONTHS.map.containsKey(n)
    }
}
