package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LegacyRows
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The owner's rule since D370 and D371: every request asks for Atom's on-device model only. Personal and work items may go (work counts
 * as personal), a sensitive item never does, and a call or a stay never does, whatever the labels say (the work and personal labels an
 * older version kept: no engine reads them since D421, and their rows still say nothing about where a request runs).
 */
class AiOnDeviceRuleTest {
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
        val labels = LegacyRows(f)
        init {
            labels.appLabel("com.slack", "work")
            labels.personLabel("Kabir", "personal")
        }
        val on = AiSettings(on = true)
        fun items(vararg ids: String) = f.store.itemsByIds(ids.toList())
        fun plan(vararg ids: String, question: String? = null): AiPlan =
            assertIs<AiOutcome.Ok<AiPlan>>(AiFlow.plan(AiTask.ANSWER, items(*ids), on, question)).value
    }

    @Test fun personalAndWorkItemsGoAndEveryRequestIsOnDeviceOnly() {
        val w = World()
        for (ids in listOf(arrayOf(w.own), arrayOf(w.family), arrayOf(w.friendOnSlack), arrayOf(w.work), arrayOf(w.work, w.family, w.own))) {
            for (question in listOf(null, "when?")) {
                val p = w.plan(*ids, question = question)
                assertEquals(ids.toSet(), p.packed.ids.toSet(), "items ${ids.toList()}")
                assertEquals(AiPrivacy.ON_DEVICE_ONLY, p.privacy)
                assertTrue("\"privacy\":\"on_device_only\"" in p.request)
                assertFalse("allow_cloud" in p.request)
            }
        }
    }

    @Test fun aWorkLabelDoesNotChangeWhereARequestMayRun() {
        val w = World()
        w.labels.itemLabel(w.own, "work") // the owner's own word
        w.labels.personLabel("Priya", "work")
        val p = w.plan(w.work, w.own)
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, p.privacy)
        assertFalse("allow_cloud" in p.request)
    }

    @Test fun aSensitiveItemIsNeverSent() {
        val w = World()
        val code = w.f.note("Your OTP is 482913", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.whatsapp", sender = "Bank")
        w.f.store.updateItem(code, sensitivity = Sensitivity.SENSITIVE)
        val sensitive = w.items(code).single()
        assertFalse(AiEligibility.mayUse(sensitive, w.on))
        assertEquals(AiErrorKind.NOTHING_TO_SEND, assertIs<AiOutcome.Err>(AiFlow.plan(AiTask.ANSWER, listOf(sensitive), w.on, "code?")).error.kind)
        val p = w.plan(code, w.own)
        assertEquals(listOf(w.own), p.packed.ids)
        assertFalse("482913" in p.request)
        assertEquals(1, p.skipped)
    }

    @Test fun aCallOrAStayNeverReachesAnAiWhateverTheLabels() {
        // calls and stays are local only (D142): a work label on the person, the app or the item does not change that
        val w = World()
        w.labels.personLabel("Priya", "work")
        w.labels.itemLabel(w.work, "work")
        val work = w.items(w.work).single()
        val call = work.copy(kind = ItemKind.CALL, source = CaptureSource.CALL_LOG)
        val stay = work.copy(kind = ItemKind.STAY, source = CaptureSource.PLACES)
        for (item in listOf(call, stay)) assertFalse(AiEligibility.mayUse(item, w.on), "${item.kind}")
        assertEquals(AiErrorKind.NOTHING_TO_SEND, assertIs<AiOutcome.Err>(AiFlow.plan(AiTask.ANSWER, listOf(call, stay), w.on, "when?")).error.kind)
    }

    @Test fun nothingGoesWithTheSwitchOff() {
        val w = World()
        assertEquals(AiErrorKind.OFF, assertIs<AiOutcome.Err>(AiFlow.plan(AiTask.ANSWER, w.items(w.own), AiSettings(on = false))).error.kind)
        assertTrue(w.items(w.own, w.work).none { AiEligibility.mayUse(it, AiSettings(on = false)) })
    }

    @Test fun aSavedAnswerMayGoAgainOnTheDevice() {
        val w = World()
        val atom = "io.github.namanwtf.atom"
        w.labels.appLabel(atom, "work")
        val saved = (w.f.store.capture(AiEligibility.savedAnswer("when?", "Thursday", "from Atom", atom, personal = true, now = 5L)) as CaptureResult.Stored).itemId
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, w.plan(saved).privacy)
    }

    @Test fun aCloudAnswerIsRefusedForEveryRequest() {
        val w = World()
        for (ids in listOf(arrayOf(w.work), arrayOf(w.own), arrayOf(w.work, w.own))) {
            val p = w.plan(*ids)
            val r = AiFlow.finish(p, """{"jsonrpc":"2.0","id":${p.requestId},"result":{"v":1,"isError":false,"structuredContent":{"v":1,"text":"Thursday","where":"cloud","citations":[]}}}""")
            assertEquals(AiErrorKind.PRIVACY_BROKEN, assertIs<AiOutcome.Err>(r).error.kind)
        }
    }

    @Test fun cloudRefusedReadsAsAnAnswerNotAnError() {
        // Atom without an on-device model refuses an on_device_only request: the code is understood, nothing is shown as an answer
        val w = World()
        val p = w.plan(w.own)
        val r = AiFlow.finish(p, """{"jsonrpc":"2.0","id":${p.requestId},"error":{"code":-32011,"message":"no on-device model"}}""")
        assertEquals(AiErrorKind.CLOUD_REFUSED, assertIs<AiOutcome.Err>(r).error.kind)
    }

    @Test fun theRowSaysOnDeviceOnly() {
        val w = World()
        val plan = w.plan(w.work, w.family)
        assertIs<AiOutcome.Ok<AiPending>>(AiAudit.begin(w.f.store, "io.github.namanwtf.atom", plan))
        assertEquals("on_device_only", w.f.store.audit.list(20).single { it.action == AuditAction.AI_GENERATE }.dataClass)
    }
}
