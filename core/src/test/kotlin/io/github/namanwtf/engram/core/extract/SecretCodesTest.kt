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

    @Test fun aDayFarAheadIsNoToDo() {
        assertTrue(digest("Pay Rs 500 by 20 Nov 2027.", Direction.SELF).todos.isEmpty())
        assertEquals(listOf("Pay ₹500"), digest("Pay Rs 500 by 20 Dec 2026.", Direction.SELF).todos.map { it.text })
    }
}
