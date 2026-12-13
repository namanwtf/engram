package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiAuditTest {
    @Test fun everyRequestIsLoggedWithWhatWasSentButNotTheText() {
        val f = StoreFixture()
        val secret = "quokka-zebra-7741"
        val a = f.note("Flight to Pune $secret on Friday")
        val b = f.note("Hotel booking near the station")
        val items = f.store.itemsByIds(listOf(a, b))
        val plan = (AiFlow.plan(AiTask.ANSWER, items, AiSettings(AiMode.CLOUD), "when is my flight?") as AiOutcome.Ok).value
        AiAudit.record(f.store.audit, "io.github.namanwtf.atom", AiTask.ANSWER, plan.privacy, plan.packed, AiWhere.CLOUD, "ok")
        AiAudit.record(f.store.audit, "io.github.namanwtf.atom", AiTask.DRAFT_REPLY, AiPrivacy.ON_DEVICE_ONLY, null, null, AiErrorKind.CERT_MISMATCH.wire)

        val rows = f.store.audit.list(10).filter { it.action == AuditAction.AI_GENERATE }
        assertEquals(2, rows.size)
        val refused = rows[0]
        assertFalse(refused.allowed) // nothing left Engram
        assertEquals(0, refused.n)
        assertEquals("cert_mismatch", AiAudit.parse(refused.detail)!!.result)
        val sent = rows[1]
        assertTrue(sent.allowed)
        assertEquals("io.github.namanwtf.atom", sent.actor)
        // the person's own notes are personal by the owner's rule (D174): even in the cloud mode they are asked on this phone only
        assertEquals("on_device_only", sent.dataClass)
        assertEquals(2, sent.n)
        val e = assertNotNull(AiAudit.parse(sent.detail))
        assertEquals("answer", e.task)
        assertEquals("cloud", e.where)
        assertEquals("ok", e.result)
        assertEquals(setOf(a, b), e.ids.toSet())
        assertEquals(plan.packed.chars, e.chars)
        assertFalse(secret in sent.detail)
        // counted as a read by that app on the Privacy screen
        assertEquals(listOf(Triple("io.github.namanwtf.atom", 1, 2)), f.store.audit.readsByActor().filter { it.first == "io.github.namanwtf.atom" })
    }

    @Test fun eightIdsFitInTheDetail() {
        val ids = (1..8).map { "01JABCDEFGHJKMNPQRSTVWXY" + "%02d".format(it) }
        val d = AiAudit.detail(AiTask.DRAFT_REPLY, 24_000, AiWhere.ON_DEVICE, AiErrorKind.CLOUD_REFUSED.wire, ids)
        assertTrue(d.length <= AiAudit.MAX_DETAIL)
        assertEquals(ids, AiAudit.parse(d)!!.ids)
    }

    @Test fun forgettingAnItemTakesItsIdOutOfEveryAiRow() {
        // the answer itself is never stored (unless the person saves it as a note); the ids are ULIDs (they carry the creation
        // time), so the forget removes them from the AI rows in the same transaction and leaves the count
        val f = StoreFixture()
        val secret = "marmoset-4410"
        val id = f.note("The spare key is with Ravi, tag $secret")
        val other = f.note("The bike lock is in the hall drawer")
        val plan = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(id, other)), AiSettings(AiMode.ON_DEVICE)) as AiOutcome.Ok).value
        AiAudit.record(f.store.audit, "io.github.namanwtf.atom", AiTask.SUMMARIZE, plan.privacy, plan.packed, AiWhere.ON_DEVICE, "ok")
        val pending = (AiAudit.begin(f.store, "io.github.namanwtf.atom", plan) as AiOutcome.Ok).value
        f.store.forgetter.forgetItem(id)
        assertTrue(pending.watch.forgotten, "the request still on its way is told, so it does not hand the items over")
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)))
        val rows = f.store.audit.list(20).filter { it.action == AuditAction.AI_GENERATE }
        assertEquals(2, rows.size)
        for (row in rows) {
            assertEquals(listOf(other), AiAudit.parse(row.detail)!!.ids)
            assertEquals(2, row.n) // how many were sent stays
            assertFalse(id in row.detail)
        }
        // a request still running when the item was forgotten does not bring the id back with its result
        AiAudit.finish(f.store, pending, handedOver = true, where = AiWhere.ON_DEVICE, result = "ok")
        val done = f.store.audit.get(pending.rowId)!!
        assertEquals(listOf(other), AiAudit.parse(done.detail)!!.ids)
        assertEquals("ok", AiAudit.parse(done.detail)!!.result)
        for (e in f.store.audit.list(50)) assertFalse(secret in e.detail || secret in e.dataClass || id in e.detail)
    }

    @Test fun aRequestIsLoggedBeforeItIsSentAndThenGetsItsResult() {
        val f = StoreFixture()
        val a = f.note("Train to Jaipur on the 14th")
        val plan = (AiFlow.plan(AiTask.ANSWER, f.store.itemsByIds(listOf(a)), AiSettings(AiMode.ON_DEVICE), "when?") as AiOutcome.Ok).value
        val row = (AiAudit.begin(f.store, "io.github.namanwtf.atom", plan) as AiOutcome.Ok).value
        assertFalse(row.watch.forgotten)
        val before = f.store.audit.get(row.rowId)!!
        assertEquals(AiAudit.PENDING, AiAudit.parse(before.detail)!!.result)
        assertEquals(listOf(a), AiAudit.parse(before.detail)!!.ids)
        assertTrue(before.allowed)
        AiAudit.finish(f.store, row, handedOver = true, where = AiWhere.CLOUD, result = AiErrorKind.PRIVACY_BROKEN.wire)
        val after = AiAudit.parse(f.store.audit.get(row.rowId)!!.detail)!!
        assertEquals("privacy_broken", after.result)
        assertEquals("cloud", after.where) // where the provider said it ran is kept
        assertEquals(1, f.store.audit.list(10).count { it.action == AuditAction.AI_GENERATE }) // one row, updated
    }

    @Test fun aRequestThatWasNotHandedOverEndsWithNoIds() {
        val f = StoreFixture()
        val a = f.note("Dentist on Tuesday")
        val plan = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(a)), AiSettings(AiMode.ON_DEVICE)) as AiOutcome.Ok).value
        val row = (AiAudit.begin(f.store, "io.github.namanwtf.atom", plan) as AiOutcome.Ok).value
        AiAudit.finish(f.store, row, handedOver = false, where = null, result = "cancelled")
        val r = f.store.audit.get(row.rowId)!!
        val e = AiAudit.parse(r.detail)!!
        assertEquals(emptyList(), e.ids)
        assertEquals(0, e.chars)
        assertEquals(0, r.n)
        assertFalse(r.allowed)
        assertEquals("cancelled", e.result)
    }

    @Test fun anItemForgottenAfterPlanningIsNotLoggedOrSent() {
        val f = StoreFixture()
        val a = f.note("The parcel is at the station")
        val b = f.note("Pick up the parcel on Monday")
        val plan = (AiFlow.plan(AiTask.ANSWER, f.store.itemsByIds(listOf(a, b)), AiSettings(AiMode.ON_DEVICE), "where?") as AiOutcome.Ok).value
        f.store.forgetter.forgetItem(a)
        val r = AiAudit.begin(f.store, "io.github.namanwtf.atom", plan)
        assertEquals(AiErrorKind.FORGOTTEN, (r as AiOutcome.Err).error.kind)
        assertEquals(0, f.store.audit.list(20).count { it.action == AuditAction.AI_GENERATE }, "no row with the forgotten id")
        for (e in f.store.audit.list(50)) assertFalse(a in e.detail)
    }

    @Test fun anItemMarkedSensitiveAfterPlanningIsNotLoggedOrSent() {
        val f = StoreFixture()
        val a = f.note("The water bill is due on the 20th")
        val plan = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(a)), AiSettings(AiMode.ON_DEVICE)) as AiOutcome.Ok).value
        f.store.updateItem(a, sensitivity = io.github.namanwtf.engram.core.model.Sensitivity.SENSITIVE)
        val r = AiAudit.begin(f.store, "io.github.namanwtf.atom", plan)
        assertEquals(AiErrorKind.CHANGED, (r as AiOutcome.Err).error.kind)
        assertEquals(0, f.store.audit.list(20).count { it.action == AuditAction.AI_GENERATE })
    }

    @Test fun anItemThatIsNowPersonalIsNotSentWithTheSwitchOff() {
        val f = StoreFixture()
        val a = f.note("Dinner on Saturday at 8")
        val off = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(a)), AiSettings(AiMode.ON_DEVICE, includePersonal = false)) as AiOutcome.Ok).value
        // the item as it is when the row is written: personal (here, another plan's view of it with a sender)
        val personal = f.note("Dinner on Saturday at 8, see you", sender = "Asha")
        val stale = off.copy(packed = off.packed.copy(items = off.packed.items.map { it.copy(id = personal) }))
        assertEquals(AiErrorKind.CHANGED, (AiAudit.begin(f.store, "io.github.namanwtf.atom", stale) as AiOutcome.Err).error.kind)
        assertEquals(0, f.store.audit.list(20).count { it.action == AuditAction.AI_GENERATE })
        // with the switch on the same item may go
        val on = stale.copy(settings = AiSettings(AiMode.ON_DEVICE, includePersonal = true))
        assertTrue(AiAudit.begin(f.store, "io.github.namanwtf.atom", on) is AiOutcome.Ok)
    }

    @Test fun aFinishedRequestIsNoLongerWatched() {
        val f = StoreFixture()
        val a = f.note("The spare umbrella is with the guard")
        val plan = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(a)), AiSettings(AiMode.ON_DEVICE)) as AiOutcome.Ok).value
        val p = (AiAudit.begin(f.store, "io.github.namanwtf.atom", plan) as AiOutcome.Ok).value
        AiAudit.finish(f.store, p, handedOver = true, where = AiWhere.ON_DEVICE, result = "ok")
        f.store.forgetter.forgetItem(a)
        assertFalse(p.watch.forgotten)
    }

    @Test fun openInAtomIsCountedAsARead() {
        assertTrue(AuditAction.OPEN_IN_ATOM in AuditAction.reads)
    }
}
