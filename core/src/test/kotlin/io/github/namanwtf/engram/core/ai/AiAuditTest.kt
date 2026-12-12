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
        assertEquals("allow_cloud", sent.dataClass)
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

    @Test fun forgettingAnItemLeavesOnlyItsIdInTheLog() {
        // the answer itself is never stored (unless the person saves it as a note), so a forget has nothing else to reach
        val f = StoreFixture()
        val secret = "marmoset-4410"
        val id = f.note("The spare key is with Ravi, tag $secret")
        val plan = (AiFlow.plan(AiTask.SUMMARIZE, f.store.itemsByIds(listOf(id)), AiSettings(AiMode.ON_DEVICE)) as AiOutcome.Ok).value
        AiAudit.record(f.store.audit, "io.github.namanwtf.atom", AiTask.SUMMARIZE, plan.privacy, plan.packed, AiWhere.ON_DEVICE, "ok")
        f.store.forgetter.forgetItem(id)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)))
        val row = f.store.audit.list(20).first { it.action == AuditAction.AI_GENERATE }
        assertEquals(listOf(id), AiAudit.parse(row.detail)!!.ids)
        for (e in f.store.audit.list(50)) assertFalse(secret in e.detail || secret in e.dataClass)
    }
}
