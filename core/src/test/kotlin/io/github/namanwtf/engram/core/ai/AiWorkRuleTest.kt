package io.github.namanwtf.engram.core.ai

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
        fun plan(workInCloud: Boolean, vararg ids: String): AiPlan = assertIs<AiOutcome.Ok<AiPlan>>(AiFlow.plan(AiTask.ANSWER, items(*ids), settings(workInCloud), "when?")).value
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
        val work = w.items(w.work).single()
        val call = work.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG)
        val stay = work.copy(kind = ItemKind.STAY, source = CaptureSource.PLACES)
        for (item in listOf(call, stay)) {
            assertTrue(w.settings(true).labels.isWork(item), "labelled work")
            assertFalse(AiEligibility.mayGoToCloud(item, w.settings(true)))
            assertFalse(AiEligibility.mayUse(item, w.settings(true)))
        }
        assertIs<AiOutcome.Err>(AiFlow.plan(AiTask.ANSWER, listOf(call, stay), w.settings(true), "when?"))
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
