package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the person's Work and Personal labels make of an item ([WorkLabels.isWork]). These tests were part of the cloud rule (D174), which
 * is gone (D370); the labels themselves stay, and so does what they mean.
 */
class WorkLabelsTest {
    private class World {
        val f = StoreFixture()
        init {
            f.store.consents.set("notification", true)
            for (app in listOf("com.slack", "com.whatsapp")) f.store.consents.set("notification:$app", true)
        }
        val work = f.note("The Q1 launch review moved to Thursday", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Priya")
        val friendOnSlack = f.note("Movie tonight?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Kabir")
        val own = f.note("Buy a birthday gift for Didi")
        init {
            f.store.matters.setAppLabel("com.slack", Label.WORK)
            f.store.matters.setPersonLabel("Kabir", null, Label.PERSONAL)
        }
        fun item(id: String) = f.store.itemsByIds(listOf(id)).single()
        fun labels() = f.store.matters.workLabels()
    }

    @Test fun aPersonalLabelAnywhereKeepsAnItemPersonal() {
        val w = World()
        assertTrue(w.labels().isWork(w.item(w.work)))
        assertFalse(w.labels().isWork(w.item(w.friendOnSlack))) // a friend in the work app
        assertFalse(w.labels().isWork(w.item(w.own))) // nothing labelled: personal by default
    }

    @Test fun aTypedNoteThatMentionsAWorkPersonStaysPersonal() {
        val w = World()
        w.f.store.matters.setPersonLabel("Priya Rao", null, Label.WORK)
        val asStored = w.item(w.f.note("Told Priya Rao about my divorce lawyer, she knows a good one"))
        for (item in listOf(asStored, asStored.copy(people = listOf("Priya Rao")), asStored.copy(sender = "Priya Rao"))) {
            assertFalse(w.labels().isWork(item), "people: ${item.people}, sender: ${item.sender}")
        }
        for (source in listOf(CaptureSource.VOICE, CaptureSource.SCREENSHOT, CaptureSource.SHARE)) {
            assertFalse(w.labels().isWork(asStored.copy(source = source, app = "com.slack")), "$source")
        }
    }

    @Test fun aMessageFromFamilyThatMentionsAWorkPersonStaysPersonal() {
        val w = World()
        w.f.store.matters.setPersonLabel("Priya Rao", null, Label.WORK)
        val wife = w.f.note("Priya Rao called about your offsite, call her back", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.whatsapp", sender = "Meera")
        val item = w.item(wife).let { it.copy(people = it.people + "Priya Rao") }
        assertFalse(w.labels().isWork(item))
        w.f.store.matters.setAppLabel("com.whatsapp", Label.WORK)
        w.f.store.matters.setPersonLabel("Meera", null, Label.PERSONAL)
        assertFalse(w.labels().isWork(item))
    }

    @Test fun aWorkMessageThatNamesAPersonalPersonIsPersonal() {
        val w = World()
        w.f.store.matters.setPersonLabel("Didi", null, Label.PERSONAL)
        assertFalse(w.labels().isWork(w.item(w.work).let { it.copy(people = it.people + "Didi") }))
    }

    @Test fun theOwnerCanMarkOneItemWorkButAPersonalPersonInItStillWins() {
        val w = World()
        w.f.store.matters.setItemLabel(w.own, Label.WORK)
        assertTrue(w.labels().isWork(w.item(w.own)))
        assertFalse(w.labels().isWork(w.item(w.own).copy(people = listOf("Kabir"))))
        w.f.store.matters.setItemLabel(w.work, Label.PERSONAL)
        assertFalse(w.labels().isWork(w.item(w.work)))
        w.f.store.matters.setItemLabel(w.work, null)
        assertTrue(w.labels().isWork(w.item(w.work)))
    }

    @Test fun aSavedAnswerIsPersonalEvenWhenTheProviderAppIsLabelledWork() {
        val w = World()
        val atom = "io.github.namanwtf.atom"
        w.f.store.matters.setAppLabel(atom, Label.WORK)
        val saved = (w.f.store.capture(AiEligibility.savedAnswer("when?", "Thursday", "from Atom", atom, personal = false, now = 5L)) as CaptureResult.Stored).itemId
        assertEquals(atom, w.item(saved).app)
        assertFalse(w.labels().isWork(w.item(saved)))
    }

    @Test fun forgettingAPersonalPersonButKeepingTheirItemsKeepsThemPersonal() {
        val w = World()
        val dm = w.f.note("Can you pick up Maa from the station?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Didi")
        w.f.store.matters.setPersonLabel("Didi", null, Label.PERSONAL)
        assertFalse(w.labels().isWork(w.item(dm)))
        val didi = w.f.store.graph.entities(EntityType.PERSON).single { it.name == "Didi" }
        w.f.store.forgetter.forgetEntity(didi.id, withItems = false)
        val after = w.item(dm)
        assertEquals(null, after.sender)
        assertTrue(w.f.store.matters.labels().none { it.target == LabelTarget.PERSON && it.key == "didi" }, "the label went")
        assertEquals(Label.PERSONAL, w.f.store.matters.itemLabel(dm))
        assertFalse(w.labels().isWork(after))
        assertTrue(w.f.db.query("SELECT name FROM matters WHERE target = ?", listOf("item:$dm")) { it.getString(0) }.single().isEmpty())
        w.f.store.forgetter.forgetItem(dm)
        assertEquals(0L, w.f.db.count("SELECT COUNT(*) FROM matters WHERE target = ?", listOf("item:$dm")))
    }
}
