package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.SensitiveClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D439, spec 2.6 and 6.3: how a fact's words are cleaned and compared, which secrets are never kept, and which classes a text has. */
class FactRulesTest {
    @Test fun cleaningAndComparing() {
        assertEquals("Likes tea", FactRules.clean("  Likes\u200B \t\n tea  "))
        assertEquals("likes tea", FactRules.norm("Likes   TEA"))
        assertEquals(FactRules.norm("ＬＩＫＥＳ tea"), FactRules.norm("likes tea")) // full-width letters compare as plain ones
        assertEquals(FactRules.rejectionHash("Likes  TEA"), FactRules.rejectionHash("likes tea"))
        assertEquals(64, FactRules.rejectionHash("x").length)
        assertTrue(FactRules.rejectionHash("x").all { it in '0'..'9' || it in 'a'..'f' })
        // the joiners Devanagari needs stay
        assertEquals("क्\u200Dष", FactRules.clean("क्\u200Dष"))
    }

    @Test fun secretsAreNeverKept() {
        for (s in listOf(
            "My OTP is 482913",
            "ＯＴＰ 482913",
            "O\u200BTP 482913",
            "The wifi password is Hunter22",
            "Mom's phone PIN is 1947",
            "CVV 482",
            "card pin: 4821",
            "UPI PIN 482913",
            "Card 4111 1111 1111 1111",
            "4111111111111111",
            "PAN ABCDE1234F",
            "ABCDE1234F is my PAN",
            "Aadhaar 1234 5678 9012",
            "1234 5678 9012 is mine",
            "1234-5678-9012",
            "aadhaar number 123456789012",
            "account number 123456789012",
            "A/c no: 50100123456",
            "passport number K1234567",
            "my pan is abcde1234f",
            "passport j1234567",
            "card 4111.1111.1111.1111",
        )) assertTrue(FactRules.holdsSecret(s), s)
    }

    @Test fun everydayFactsAreNotSecrets() {
        for (s in listOf(
            "Prefers window seats",
            "Works at Acme since 2019",
            "Call Sam on 9876543210",
            "The flat is on floor 12",
            "Card ending 1234",
            "4111 1111 1111 1112", // fails the Luhn check
            "Account ending XX1234",
            "Lives in Pune 411001", // a postal code
            "Has a passport",
            "Takes the 8:15 train",
            "Order 123456789012 arrived", // twelve digits, not said to be an Aadhaar
            "abcde1234f", // the shape of a PAN in lower case, with no word for it
            "Pincode 411001",
            "PNR 4521367890",
            "Likes tea",
            "Version 1.2.3.4 is out",
        )) assertFalse(FactRules.holdsSecret(s), s)
    }

    @Test fun theLuhnCheck() {
        assertTrue(FactRules.luhn("4111 1111 1111 1111"))
        assertTrue(FactRules.luhn("5500-0000-0000-0004"))
        assertFalse(FactRules.luhn("4111 1111 1111 1112"))
        assertFalse(FactRules.luhn("411111111111")) // too short for a card
    }

    @Test fun sensitiveClasses() {
        assertEquals(SensitiveClass.HEALTH, FactRules.sensitiveClass("Takes insulin twice a day"))
        assertEquals(SensitiveClass.HEALTH, FactRules.sensitiveClass("Has asthma"))
        assertEquals(SensitiveClass.MONEY, FactRules.sensitiveClass("Salary is paid on the 1st"))
        assertEquals(SensitiveClass.MONEY, FactRules.sensitiveClass("Rent ₹25000"))
        assertEquals(SensitiveClass.IDENTITY, FactRules.sensitiveClass("Passport renewal due"))
        assertEquals(SensitiveClass.BELIEFS, FactRules.sensitiveClass("Goes to the temple on Tuesdays"))
        assertEquals(SensitiveClass.INTIMATE, FactRules.sensitiveClass("Dating Sam since May"))
        assertEquals(SensitiveClass.LOCATION, FactRules.sensitiveClass("Home address is 12 Hill Road"))
        assertEquals(SensitiveClass.LEGAL, FactRules.sensitiveClass("Has a court date in March"))
        assertEquals(SensitiveClass.HEALTH, FactRules.sensitiveClass("डॉक्टर से मिलना है"))
        assertEquals(SensitiveClass.HEALTH, FactRules.sensitiveClass("ＤＯＣＴＯＲ on Friday")) // folded
        for (s in listOf("Prefers window seats", "Likes masala chai", "Works at Acme", "Plays chess on Sundays", "Learns Python")) {
            assertNull(FactRules.sensitiveClass(s), s)
        }
        // a keyword inside a longer Latin word is not the keyword ("emi" in "Remington")
        assertNull(FactRules.sensitiveClass("Collects Remington typewriters"))
        assertNull(FactRules.sensitiveClass("Reads about ballet"))
    }

    @Test fun aCallerCanRaiseTheClassButNeverLowerIt() {
        assertNull(FactRules.classOf("Likes tea", null, null))
        assertEquals(SensitiveClass.HEALTH, FactRules.classOf("Likes tea", null, SensitiveClass.HEALTH))
        assertEquals(SensitiveClass.HEALTH, FactRules.classOf("Takes insulin", null, null))
        // Engram's own class wins over the caller's
        assertEquals(SensitiveClass.HEALTH, FactRules.classOf("Takes insulin", null, SensitiveClass.MONEY))
        // the about counts too
        assertEquals(SensitiveClass.HEALTH, FactRules.classOf("Every morning", "medication", null))
    }
}
