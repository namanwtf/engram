package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The owner's rule (D174): personal messages and information never go to a cloud model, whatever the switches say; work material may,
 * but only once the person has confirmed that their company allows it, and until then work counts as personal.
 */
class AiWorkRuleTest {
    private class World {
        val f = StoreFixture()
        init {
            f.store.consents.set("notification", true)
            for (app in listOf("com.slack", "com.whatsapp")) f.store.consents.set("notification:$app", true)
        }
        val work = f.note("The Q1 launch review moved to Thursday", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Priya")
        val friendOnSlack = f.note("Movie tonight?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Kabir")
        val family = f.note("Call Maa on Sunday", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.whatsapp", sender = "Didi")
        val own = f.note("Buy a birthday gift for Didi")
        init {
            f.store.matters.setAppLabel("com.slack", Label.WORK)
            f.store.matters.setPersonLabel("Kabir", null, Label.PERSONAL)
        }
        fun items(vararg ids: String) = f.store.itemsByIds(ids.toList())
        fun settings(workInCloud: Boolean) = AiSettings(AiMode.CLOUD, includePersonal = true, workInCloud = workInCloud, labels = f.store.matters.workLabels())
        /** A request without a typed question (as from a card); [question] and [questionIsWork] for an Ask. */
        fun plan(workInCloud: Boolean, vararg ids: String, question: String? = null, questionIsWork: Boolean = false): AiPlan =
            assertIs<AiOutcome.Ok<AiPlan>>(AiFlow.plan(AiTask.ANSWER, items(*ids), settings(workInCloud), question, questionIsWork = questionIsWork)).value
        fun item(id: String) = items(id).single()
    }

    @Test fun personalNeverGoesWithAllowCloudWhateverTheSwitchesSay() {
        val w = World()
        for (confirmed in listOf(false, true)) {
            for (ids in listOf(arrayOf(w.own), arrayOf(w.family), arrayOf(w.friendOnSlack), arrayOf(w.work, w.family), arrayOf(w.work, w.own))) {
                val p = w.plan(confirmed, *ids)
                assertEquals(AiPrivacy.ON_DEVICE_ONLY, p.privacy, "items ${ids.toList()} with the confirmation $confirmed")
                assertTrue("on_device_only" in p.request)
                assertFalse("allow_cloud" in p.request)
            }
        }
    }

    @Test fun workGoesToTheCloudOnlyAfterTheCompanyConfirmation() {
        val w = World()
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(false, w.work).privacy) // work counts as personal until the person confirms
        val p = w.plan(true, w.work)
        assertEquals(AiPrivacy.ALLOW_CLOUD, p.privacy)
        assertEquals(listOf(w.work), p.packed.ids)
        // the on-device mode never asks for the cloud, labels or not
        val onDevice = AiFlow.plan(AiTask.ANSWER, w.items(w.work), w.settings(true).copy(mode = AiMode.ON_DEVICE)) as AiOutcome.Ok
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, onDevice.value.privacy)
    }

    @Test fun aPersonalLabelAnywhereKeepsAnItemPersonal() {
        val w = World()
        val labels = w.f.store.matters.workLabels()
        assertTrue(labels.isWork(w.items(w.work).single()))
        assertFalse(labels.isWork(w.items(w.friendOnSlack).single())) // a friend in the work app
        assertFalse(labels.isWork(w.items(w.own).single())) // nothing labelled: personal by default
        assertFalse(AiEligibility.mayGoToCloud(w.items(w.friendOnSlack).single(), w.settings(true)))
    }

    @Test fun aCallOrAStayWithAWorkPersonNeverReachesAnAiWhateverTheLabels() {
        // calls and stays are local only (D142): a work label on the person or the app does not change that
        val w = World()
        w.f.store.matters.setPersonLabel("Priya", null, Label.WORK)
        w.f.store.matters.setItemLabel(w.work, Label.WORK) // the owner's own word, the strongest there is
        val work = w.items(w.work).single()
        val call = work.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG)
        val stay = work.copy(kind = ItemKind.STAY, source = CaptureSource.PLACES)
        for (item in listOf(call, stay)) {
            assertTrue(w.settings(true).labels.isWork(item), "marked work")
            assertFalse(AiEligibility.mayGoToCloud(item, w.settings(true)))
            assertFalse(AiEligibility.mayUse(item, w.settings(true)))
        }
        assertIs<AiOutcome.Err>(AiFlow.plan(AiTask.ANSWER, listOf(call, stay), w.settings(true), "when?"))
    }

    @Test fun aTypedNoteThatMentionsAWorkPersonStaysPersonal() {
        // the reviewer's first probe: a person's Work label never makes anything work, least of all the owner's own words
        val w = World()
        w.f.store.matters.setPersonLabel("Priya Rao", null, Label.WORK)
        val note = w.f.note("Told Priya Rao about my divorce lawyer, she knows a good one")
        val asStored = w.item(note)
        for (item in listOf(asStored, asStored.copy(people = listOf("Priya Rao")), asStored.copy(sender = "Priya Rao"))) {
            assertFalse(w.settings(true).labels.isWork(item), "people: ${item.people}, sender: ${item.sender}")
            assertFalse(AiEligibility.mayGoToCloud(item, w.settings(true)))
        }
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, note).privacy)
        // a voice note, a screenshot, a share: the same
        for (source in listOf(CaptureSource.VOICE, CaptureSource.SCREENSHOT, CaptureSource.SHARE)) {
            assertFalse(w.settings(true).labels.isWork(asStored.copy(source = source, app = "com.slack")), "$source")
        }
    }

    @Test fun aMessageFromFamilyThatMentionsAWorkPersonStaysPersonal() {
        // the reviewer's second probe: the wife's WhatsApp that names a colleague
        val w = World()
        w.f.store.matters.setPersonLabel("Priya Rao", null, Label.WORK)
        val wife = w.f.note("Priya Rao called about your offsite, call her back", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.whatsapp", sender = "Meera")
        val item = w.item(wife).let { it.copy(people = it.people + "Priya Rao") }
        assertFalse(w.settings(true).labels.isWork(item))
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, wife).privacy)
        // even with WhatsApp used for work, a wife labelled Personal keeps it personal
        w.f.store.matters.setAppLabel("com.whatsapp", Label.WORK)
        w.f.store.matters.setPersonLabel("Meera", null, Label.PERSONAL)
        assertFalse(w.f.store.matters.workLabels().isWork(item))
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, wife).privacy)
    }

    @Test fun aWorkMessageThatNamesAPersonalPersonIsPersonal() {
        val w = World()
        w.f.store.matters.setPersonLabel("Didi", null, Label.PERSONAL)
        val item = w.item(w.work).let { it.copy(people = it.people + "Didi") }
        assertFalse(w.f.store.matters.workLabels().isWork(item))
    }

    @Test fun theOwnerCanMarkOneItemWorkButAPersonalPersonInItStillWins() {
        val w = World()
        w.f.store.matters.setItemLabel(w.own, Label.WORK)
        assertEquals(AiPrivacy.ALLOW_CLOUD, w.plan(true, w.own).privacy)
        val withKabir = w.item(w.own).copy(people = listOf("Kabir"))
        assertFalse(w.f.store.matters.workLabels().isWork(withKabir))
        // marked personal, a message from a work app is personal
        w.f.store.matters.setItemLabel(w.work, Label.PERSONAL)
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, w.work).privacy)
        w.f.store.matters.setItemLabel(w.work, null)
        assertEquals(AiPrivacy.ALLOW_CLOUD, w.plan(true, w.work).privacy)
    }

    @Test fun aTypedQuestionKeepsAskOnThePhoneUnlessMarkedWork() {
        val w = World()
        assertEquals(AiPrivacy.ALLOW_CLOUD, w.plan(true, w.work).privacy) // a card's task: no question
        val asked = w.plan(true, w.work, question = "is my divorce hearing before the Q1 review?")
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, asked.privacy)
        assertFalse("allow_cloud" in asked.request)
        assertEquals(AiPrivacy.ALLOW_CLOUD, w.plan(true, w.work, question = "when is the Q1 review?", questionIsWork = true).privacy)
        // marking the question work does not make a personal item work
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, w.work, w.family, question = "when?", questionIsWork = true).privacy)
    }

    @Test fun aSavedAnswerIsPersonalEvenWhenTheProviderAppIsLabelledWork() {
        val w = World()
        val atom = "io.github.namanwtf.atom"
        w.f.store.matters.setAppLabel(atom, Label.WORK)
        val saved = (w.f.store.capture(AiEligibility.savedAnswer("when?", "Thursday", "from Atom", atom, personal = false, now = 5L)) as io.github.namanwtf.engram.core.store.CaptureResult.Stored).itemId
        assertEquals(atom, w.item(saved).app)
        assertFalse(w.f.store.matters.workLabels().isWork(w.item(saved)))
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, saved).privacy)
    }

    @Test fun forgettingAPersonalPersonButKeepingTheirItemsKeepsThemPersonal() {
        // Didi labelled Personal writes in the work app; forgetting Didi (not the messages) takes the label and the sender, and the
        // message must not turn into work
        val w = World()
        val dm = w.f.note("Can you pick up Maa from the station?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Didi")
        w.f.store.matters.setPersonLabel("Didi", null, Label.PERSONAL)
        assertFalse(w.f.store.matters.workLabels().isWork(w.item(dm)))
        val didi = w.f.store.graph.entities(io.github.namanwtf.engram.core.model.EntityType.PERSON).single { it.name == "Didi" }
        w.f.store.forgetter.forgetEntity(didi.id, withItems = false)
        val after = w.item(dm)
        assertEquals(null, after.sender)
        assertTrue(w.f.store.matters.labels().none { it.target == io.github.namanwtf.engram.core.matters.LabelTarget.PERSON && it.key == "didi" }, "the label went")
        assertEquals(Label.PERSONAL, w.f.store.matters.itemLabel(dm))
        assertFalse(w.f.store.matters.workLabels().isWork(after))
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(true, dm).privacy)
        // the mark has no name in it
        assertTrue(w.f.db.query("SELECT name FROM matters WHERE target = ?", listOf("item:$dm")) { it.getString(0) }.single().isEmpty())
        // forgetting the item takes the mark too
        w.f.store.forgetter.forgetItem(dm)
        assertEquals(0L, w.f.db.count("SELECT COUNT(*) FROM matters WHERE target = ?", listOf("item:$dm")))
    }

    @Test fun theCloudIsCheckedAgainstTheLabelsAsTheyAreWhenTheRowIsWritten() {
        val w = World()
        val plan = w.plan(true, w.work)
        // the app is labelled personal between the plan and the send: nothing is written, nothing is sent
        w.f.store.matters.setAppLabel("com.slack", Label.PERSONAL)
        assertEquals(AiErrorKind.CHANGED, assertIs<AiOutcome.Err>(AiAudit.begin(w.f.store, "io.github.namanwtf.atom", plan)).error.kind)
        assertEquals(0, w.f.store.audit.list(20).count { it.action == AuditAction.AI_GENERATE })
        // labelled work again, it may go, and the row says allow_cloud
        w.f.store.matters.setAppLabel("com.slack", Label.WORK)
        assertIs<AiOutcome.Ok<AiPending>>(AiAudit.begin(w.f.store, "io.github.namanwtf.atom", plan))
        assertEquals("allow_cloud", w.f.store.audit.list(20).single { it.action == AuditAction.AI_GENERATE }.dataClass)
    }

    @Test fun aCloudAnswerToARequestThatHeldPersonalItemsIsRefused() {
        val w = World()
        val p = w.plan(true, w.work, w.own)
        val r = AiFlow.finish(p, """{"jsonrpc":"2.0","id":${p.requestId},"result":{"v":1,"isError":false,"structuredContent":{"v":1,"text":"Thursday","where":"cloud","citations":[]}}}""")
        assertEquals(AiErrorKind.PRIVACY_BROKEN, assertIs<AiOutcome.Err>(r).error.kind)
    }
}
