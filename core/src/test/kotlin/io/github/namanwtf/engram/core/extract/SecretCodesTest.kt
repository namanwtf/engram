package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SensitivityRules
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One-time, login and security codes (D317): never a to-do, never in a title or a line of the summary, and the capture is sensitive.
 * English, Hindi and Hinglish. The clock is Saturday 12 December 2026, 10:00 IST.
 */
class SecretCodesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun digest(text: String, direction: Direction = Direction.INCOMING) =
        RuleExtractor.digest(text, ExtractionContext(now, zone, direction, "AX-AMAZON"))

    private val codes = mapOf(
        "Your Amazon code is AB12CD. Valid till 10:30 pm today. Don't share it with anyone." to "AB12CD",
        "Your login code is X7K2P9, valid till 12 Dec 11:00. Do not share." to "X7K2P9",
        "Your security code is QW12ER. It expires on 12 Dec." to "QW12ER",
        "Your authentication code: 8XK2LP valid until 12 Dec 10:30" to "8XK2LP",
        "482913 is your OTP for login. Valid till 10:20." to "482913",
        "Use 5512 to sign in. Never share this code." to "5512",
        "Your 2FA code is 771204, valid for 10 minutes" to "771204",
        "Your access code is K9P2QZ. Valid till 20 Dec." to "K9P2QZ",
        "आपका ओटीपी 482913 है। इसे किसी से शेयर न करें। 12 दिसंबर तक मान्य।" to "482913",
        "आपका लॉगिन कोड X7K2P9 है, इसे किसी से साझा न करें" to "X7K2P9",
        "Aapka login code X7K2P9 hai, kisi ko share mat karo. 20 dec tak valid." to "X7K2P9",
        "Code AB12CD hai, share na karein. 20 dec tak valid hai" to "AB12CD",
    )

    @Test fun aSecretCodeIsNeverAToDoTitleOrLine() {
        for ((text, code) in codes) {
            val d = digest(text)
            assertTrue(d.todos.isEmpty(), "$text -> ${d.todos}")
            assertFalse(code in d.title, "$text -> title ${d.title}")
            assertTrue(d.summary.none { code in it }, "$text -> summary ${d.summary}")
            assertFalse(d.title.startsWith("Valid"), "$text -> title ${d.title}")
        }
    }

    @Test fun aTextThatIsOnlyACodeIsTitledAsOne() {
        assertEquals(GistRules.SECRET_TITLE, digest("482913 is your OTP for login. Valid till 10:20.").title)
        assertEquals(GistRules.SECRET_TITLE_HI, digest("आपका ओटीपी 482913 है। इसे किसी से शेयर न करें।").title)
        assertTrue(digest("482913 is your OTP for login. Valid till 10:20.").summary.isEmpty())
    }

    @Test fun aSecretCodeMakesTheCaptureSensitive() {
        for ((text, _) in codes) assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
    }

    @Test fun aCouponIsStillACouponAndOrdinaryWordsAreNotSecrets() {
        assertEquals(listOf("Use code SAVE20"), digest("Use code SAVE20 to get 20% off. Valid till 20 Dec.").todos.map { it.text })
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Use code SAVE20 to get 20% off. Valid till 20 Dec."))
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Don't share the party photos yet"))
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Security deposit refund of Rs 15000 by 20 Dec"))
    }

    @Test fun aCodeThatRunsOutWithinTheDayIsNoToDo() {
        assertTrue(digest("Use code SAVE20. Valid till 12 Dec.").todos.isEmpty(), "only today")
        assertTrue(digest("Use code SAVE20. Valid till 20 Dec 11:00.").todos.isEmpty(), "a time of day")
    }

    @Test fun aDayFarAheadIsNoToDoUnlessItsYearIsSaid() {
        // 10 Dec with no year, read on 12 Dec, is next year's: 363 days ahead, more often a year read wrong than meant
        assertTrue(digest("Pay Rs 500 by 10 Dec.", Direction.SELF).todos.isEmpty())
        // a year said is meant
        assertEquals(listOf("Pay ₹500"), digest("Pay Rs 500 by 20 Nov 2027.", Direction.SELF).todos.map { it.text })
        assertEquals(listOf("Pay ₹500"), digest("Pay Rs 500 by 20 Dec 2026.", Direction.SELF).todos.map { it.text })
    }

    /** Codes written in groups, or on a line of their own, with the words on another line (review of D317). */
    private val grouped = mapOf(
        "Your WhatsApp code: 482-913\nDon't share this code with others" to "482-913",
        "Your Amazon code is 123-456. Don't share it." to "123-456",
        "Your verification code is 123 456" to "123 456",
        "Your one time code:\n482913\nDo not share this with anyone." to "482913",
        "Use code K9F2XQ to sign in. Expires at 10:15 am." to "K9F2XQ",
        "Aapka OTP hai\n4829-1305\nkisi ko mat batao" to "4829-1305",
        "आपका कोड 482 913 है। इसे किसी से शेयर न करें।" to "482 913",
    )

    @Test fun aCodeInGroupsOrOnItsOwnLineIsStillSecret() {
        for ((text, code) in grouped) {
            val d = digest(text)
            assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
            assertTrue(d.todos.isEmpty(), "$text -> ${d.todos}")
            assertFalse(code in d.title, "$text -> title ${d.title}")
            assertTrue(d.summary.none { code in it }, "$text -> summary ${d.summary}")
        }
    }

    @Test fun aYearIsNotACode() {
        val text = "Don't share the photos from trip 2024 yet"
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(text))
        assertFalse(digest(text).title == GistRules.SECRET_TITLE, digest(text).title)
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Never share it with anyone, the 2025 budget is a draft"))
    }

    @Test fun aShopSayingDoNotShareItsCodeIsStillACoupon() {
        val text = "Use code FLAT500 to get 10% off. Valid till 20 Dec. Don't share this code with others."
        val d = digest(text)
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(text))
        assertEquals(listOf("Use code FLAT500"), d.todos.map { it.text })
        assertFalse(d.title == GistRules.SECRET_TITLE, d.title)
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Get 20% cashback with promo SAVE20. Never share this code."))
        // with a strong word, the shop's words do not make it a coupon
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("Use code 482913 as your OTP. Don't share it."))
    }

    @Test fun aSecurityDepositOrAnAddressBlocksNoToDo() {
        val deposit = digest("Security deposit of Rs 20,000 is due by 20 Dec.", Direction.SELF)
        assertTrue(deposit.todos.isNotEmpty(), deposit.toString())
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Security deposit of Rs 20,000 is due by 20 Dec."), "deposit")
        val address = "Deliver to 12 MG Road, Bengaluru, PIN 560001. Pay Rs 500 by 20 Dec."
        assertEquals(listOf("Pay ₹500"), digest(address, Direction.SELF).todos.map { it.text })
        // an address's PIN code is not a secret; the word PIN otherwise marks a capture sensitive, as before D317: the safe side
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(address))
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("Pincode 400051, near the station"))
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("Ask the bank about the PIN for the new card"))
        // a security code or PIN is still one
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("Your security PIN is 4821"))
    }

    /** Weak words beside an ordinary number: no secret, no secret title, and the to-do stays (third review of D317). */
    private val ordinary = listOf(
        "Security will keep the parcel for flat 1204 at the gate.",
        "Ask security to let the plumber into B-1204 on 20 Dec",
        "Sign in at the reception, room 2104, at 3 pm on 20 Dec",
        "Please verify the bill for order 40213 and pay Rs 900 by 20 Dec",
        "Login to the portal and submit form 1099 by 20 Dec",
        "PIN code of the new office is 400051, move on 20 Dec",
        "Meeting at 1830 with the auth team",
    )

    @Test fun aWeakWordBesideAnOrdinaryNumberIsNoSecret() {
        for (text in ordinary) {
            assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(text), text)
            val d = digest(text, Direction.SELF)
            assertTrue(d.title.isNotBlank() && d.title != GistRules.SECRET_TITLE, "$text -> ${d.title}")
        }
        assertEquals("Security will keep the parcel for flat 1204 at the gate.", digest(ordinary[0], Direction.SELF).title)
        assertEquals("Meeting at 1830 with the auth team", digest(ordinary[6], Direction.SELF).title)
        assertTrue(digest(ordinary[3], Direction.SELF).todos.any { it.text == "Pay ₹900" }, digest(ordinary[3], Direction.SELF).todos.toString())
        assertTrue(digest(ordinary[4], Direction.SELF).todos.any { it.text.startsWith("Submit") }, digest(ordinary[4], Direction.SELF).todos.toString())
        // a weak word followed at once by a code keeps that line out of the title, and nothing more
        val login = "Login: AB12CD for the gym locker app, renew by 20 Dec"
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(login))
        assertFalse("AB12CD" in digest(login).title, digest(login).title)
        // the PIN beside a phone number: the word PIN marks it sensitive (the safe side), but it is no code and keeps its title
        val call = "Call me at 98765 43210 about the PIN for the new card"
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(call))
        assertEquals(call, digest(call, Direction.SELF).title)
    }

    /** A PIN or a password given, or one that is someone's or a card's (fourth review of D317). */
    private val pins = mapOf(
        "Your PIN is 4821" to "4821",
        "ATM PIN 4821" to "4821",
        "UPI PIN 482913" to "482913",
        "Card PIN: 4821, expires 20 Dec" to "4821",
        "New debit card PIN set to 7731" to "7731",
        "Mom's phone PIN is 1947" to "1947",
        "Password: Hunter22" to "Hunter22",
        "Wifi password is AB12CD, ask at the desk" to "AB12CD",
        "Set the PIN to 482913" to "482913",
        "PIN changed to 7731" to "7731",
        "The password for the router is ZX81Q7" to "ZX81Q7",
        "Wifi password: HOME2026guest" to "HOME2026guest",
    )

    /** A PIN of six digits is an address's postal code only on a line that shows an address (fifth review of D317). */
    @Test fun aSixDigitPinIsAPostalCodeOnlyOnAnAddressLine() {
        for (text in listOf(
            "Delivery to 12 MG Road, Bengaluru PIN 560001", "Address: 12 MG Road, Bengaluru, PIN: 560001", "12 MG Road, Bengaluru PIN 560001",
            "Ship to Flat 4, Andheri East, Mumbai - PIN 400069. Deliver by 20 Dec", "Deliver to 4 Park Street, Kolkata, PIN 700016 by 20 Dec",
        )) {
            assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(text), text)
            assertFalse(digest(text).title == GistRules.SECRET_TITLE, "$text -> ${digest(text).title}")
        }
        for (text in listOf("PIN: 482913", "PIN 482913", "PIN-482913", "Netbanking\nPIN: 482913", "SBI\nPIN: 482913", "State Bank PIN 482913", "HDFC Bank, PIN 482913",
            // a comma or a dash alone is not an address (sixth review of D317), and a thing with a PIN is never one
            "Mom's phone, PIN 482913", "Gym locker - PIN 482913", "Office door – PIN 482913", "Home wifi, PIN 482913", "Mumbai - PIN 400069",
            // a number opening the line is no house number (seventh review of D317)
            "2 Factor PIN 482913", "2 factor pin 482913", "5 Dec: PIN 482913", "10 things to do. PIN 482913", "100 rupees, PIN 482913",
        )) {
            val d = digest(text)
            assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
            assertEquals(GistRules.SECRET_TITLE, d.title, text)
            assertTrue(d.summary.none { "482913" in it }, "$text -> summary ${d.summary}")
        }
    }

    @Test fun aPinOrAPasswordGivenIsASecret() {
        for ((text, pin) in pins) {
            val d = digest(text)
            assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
            assertEquals(GistRules.SECRET_TITLE, d.title, text)
            assertFalse(pin in d.title, "$text -> title ${d.title}")
            assertTrue(d.summary.none { pin in it }, "$text -> summary ${d.summary}")
            assertTrue(d.todos.isEmpty(), "$text -> ${d.todos}")
        }
        // "Renew it": a card's PIN that expires is not a card to renew
        assertTrue(digest("Card PIN: 4821, expires 20 Dec", Direction.SELF).todos.isEmpty())
        // "your code is" alone is a shop's word too: a coupon keeps its to-do
        val coupon = "Your code is SAVE20. Use code SAVE20 to get 20% off. Valid till 20 Dec."
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(coupon))
        assertEquals(listOf("Use code SAVE20"), digest(coupon).todos.map { it.text })
    }

    /** The word password with plain words after the colon: sensitive by the word, but no password is given (sixth review of D317). */
    @Test fun plainWordsAfterPasswordAreNoPassword() {
        for (text in listOf(
            "Password: reset link sent to your email", "Password: expires on 20 Dec, change it before then",
            "Password = required for the form, submit by 20 Dec", "Passcode: same as before",
        )) {
            val d = digest(text, Direction.SELF)
            assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
            assertTrue(d.title.isNotBlank() && d.title != GistRules.SECRET_TITLE, "$text -> ${d.title}")
        }
        // the date taken out of its clause leaves no hole in the title
        assertEquals("Password: expires, change it before then", digest("Password: expires on 20 Dec, change it before then", Direction.SELF).title.substringBefore(" ·"))
    }

    @Test fun aCodeThatIsTheCodeToLogInIsStrong() {
        val text = "Paytm: 4829 is the code to log in. Valid till 20 Dec."
        val d = digest(text)
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text))
        assertEquals(GistRules.SECRET_TITLE, d.title)
        assertTrue(d.summary.none { "4829" in it }, d.summary.toString())
        assertTrue(d.todos.isEmpty(), d.todos.toString())
    }

    @Test fun aCodeToUseOrThatIsYoursIsStrong() {
        for (text in listOf("Enter 482910 to verify your number", "482910 is your Instagram code", "Type K9F2XQ to log in", "771204 is your PIN")) {
            assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(text), text)
            assertEquals(GistRules.SECRET_TITLE, digest(text).title, text)
        }
        // Telegram's warning: give, tell, send and forward are warnings as share is
        val telegram = "Telegram code: 48291\nDo not give this code to anyone, even if they say they are from Telegram!"
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(telegram))
        assertFalse("48291" in digest(telegram).title)
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("Never forward this OTP: 5521"))
    }
}
