package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Notifications are kept per app: allowed, never allowed, allowed and then switched off; and forgetting the source removes them all. */
class NotificationCaptureTest {
    private fun StoreFixture.post(app: String, text: String, title: String = "Asha") =
        store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, text, title, clock, direction = Direction.INCOMING, sender = title, app = app, actor = "notification"))

    private fun fixture() = StoreFixture().also {
        it.store.consents.set("notification", true)
        it.store.consents.set("notification:com.chat", true)
    }

    @Test fun onlyAllowedAppsAreKept() {
        val f = fixture()
        assertIs<CaptureResult.Stored>(f.post("com.chat", "can you send the deck by Friday?"))
        assertIs<CaptureResult.Refused>(f.post("com.bank", "Rs 500 debited"))
        assertIs<CaptureResult.Refused>(f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "no app", createdAt = f.clock)))
        assertEquals(1, f.store.itemCount())
        assertEquals("consent:notification:com.chat@${f.clock}", f.store.events().single().consent)
        assertTrue(f.store.audit.list().count { it.action == "capture_refused" } == 2)
    }

    @Test fun aRevokedAppIsRefusedAndWhatItGaveStays() {
        val f = fixture()
        assertIs<CaptureResult.Stored>(f.post("com.chat", "first message"))
        f.store.consents.set("notification:com.chat", false)
        assertIs<CaptureResult.Refused>(f.post("com.chat", "second message"))
        assertEquals(listOf("first message"), f.store.items(source = CaptureSource.NOTIFICATION).map { it.text })
        // the master switch off refuses an allowed app too
        f.store.consents.set("notification:com.chat", true)
        f.store.consents.set("notification", false)
        assertIs<CaptureResult.Refused>(f.post("com.chat", "third message"))
    }

    @Test fun oneTimeCodesAndBankMessagesAreSensitive() {
        val f = fixture()
        f.store.consents.set("notification:com.bank", true)
        val otp = (f.post("com.bank", "482913 is your OTP for login. Do not share it.", "HDFC Bank") as CaptureResult.Stored).itemId
        val debit = (f.post("com.bank", "Rs 1,200.00 debited from A/c XX1234 on 11-12-26. Avl Bal Rs 5,000", "HDFC Bank") as CaptureResult.Stored).itemId
        val hindi = (f.post("com.bank", "आपके खाते से ₹500 डेबिट किए गए", "बैंक") as CaptureResult.Stored).itemId
        val chat = (f.post("com.chat", "see you at lunch") as CaptureResult.Stored).itemId
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(otp)!!.sensitivity)
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(debit)!!.sensitivity)
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(hindi)!!.sensitivity)
        assertEquals(Sensitivity.PERSONAL, f.store.getItem(chat)!!.sensitivity)
    }

    @Test fun forgettingTheSourceRemovesItemsExtractionsCardsAndFullText() {
        val f = fixture()
        val keep = f.note("a note about the quarterly deck")
        val id = (f.post("com.chat", "can you send the zebrafinch deck by Friday?") as CaptureResult.Stored).itemId
        f.store.cards.refresh()
        assertTrue(f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ?", listOf(id)) > 0)
        assertTrue(f.store.cards.list().any { it.sourceRef == id }, "a reply-owed card exists before")
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("zebrafinch")))

        assertEquals(1, f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION).items)
        assertNull(f.store.getItem(id))
        for (t in listOf("extractions", "cards", "embeddings", "links", "commitments", "events")) assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t WHERE item_id = ?", listOf(id)), t)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("zebrafinch")))
        assertTrue(f.store.cards.list().none { it.sourceRef == id })
        assertTrue(!f.store.vectors.contains(id))
        assertEquals(keep, f.store.items().single().id)
        // a source that reads on its own is switched off with it, and the list of apps (their package names) goes too
        assertTrue(!f.store.consents.isEnabled("notification"))
        assertTrue(!f.store.consents.isEnabled("notification:com.chat"))
        assertTrue(f.store.consents.notificationAppStates().isEmpty())
        assertIs<CaptureResult.Refused>(f.post("com.chat", "a new message after the forget"))
    }

    @Test fun cardSpendsAndCodesAreSensitiveInEnglishHindiAndHinglish() {
        val sensitive = listOf(
            "Txn of INR 500 on HDFC Bank Card XX1234 at AMAZON",
            "INR 500 spent on card ending 1234",
            "Rs. 2,340 spent on your ICICI card xx9876 at Swiggy",
            "482910 is your Instagram code",
            "Your WhatsApp code is 4829. Don't share it",
            "aapka login code 482910 hai",
            "Rs 500 kharch hue aapke card se",
            "आपके कार्ड XX1234 से ₹500 का लेनदेन हुआ",
            "482910 आपका कोड है",
            "आपका ओटीपी 4829 है",
        )
        for (t in sensitive) assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify(t), t)
        val ordinary = listOf("see you at 5", "the meeting moved to room 1204", "I spent the evening reading", "kal milte hain 4 baje", "code review at 3pm")
        for (t in ordinary) assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify(t), t)
    }
}
