package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StoreTest {
    @Test fun captureWritesEventAndItemAndAudit() {
        val f = StoreFixture()
        val id = f.note("Buy milk and eggs", "Groceries")
        val item = f.store.getItem(id)!!
        assertEquals("Groceries", item.title)
        assertEquals(Sensitivity.PERSONAL, item.sensitivity)
        val ev = f.store.events().single()
        assertEquals(id, ev.itemId)
        assertEquals("manual", ev.source)
        assertTrue(f.store.audit.list().any { it.action == "write" })
    }

    @Test fun theLogCanBeReadForSomeActionsOnly() {
        // D422: Apps and AIs reads only what apps did, so a phone full of captures cannot push their reads out of the newest rows
        val f = StoreFixture()
        f.store.audit.log("com.example.notes", AuditAction.SEARCH, "memory.read.general", "", 2)
        repeat(5) { f.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "note $it", createdAt = f.clock)) }
        f.store.audit.log("com.example.notes", AuditAction.GET, "memory.read.general", "", 1)
        val reads = f.store.audit.list(limit = 3, actions = AuditAction.reads)
        assertEquals(listOf(AuditAction.GET, AuditAction.SEARCH), reads.map { it.action }, "newest first, no capture between them")
        assertEquals(1, f.store.audit.list(limit = 1, actions = AuditAction.reads).size)
        assertEquals(1, f.store.audit.list(actor = "com.example.notes", actions = listOf(AuditAction.GET)).size)
        assertTrue(f.store.audit.list(actions = emptyList()).isEmpty())
        assertTrue(f.store.audit.list(limit = 3).any { it.action == "write" }, "without actions, every row as before")
    }

    @Test fun eventLogIsAppendOnly() {
        val f = StoreFixture()
        f.note("a")
        assertFailsWith<Exception> { f.db.execute("UPDATE events SET source = 'x'") }
        assertFailsWith<Exception> { f.db.execute("DELETE FROM events") }
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM events").toInt())
    }

    @Test fun passiveSourcesAreOffUntilEnabled() {
        val f = StoreFixture()
        val r = f.store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "x", createdAt = f.clock))
        assertTrue(r is CaptureResult.Refused)
        assertEquals(0, f.store.itemCount())
        assertTrue(f.store.audit.list().any { it.action == "capture_refused" })
        f.store.consents.set("screenshot", true)
        assertTrue(f.store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "x", createdAt = f.clock)) is CaptureResult.Stored)
        // notifications are per app, and the source itself must be on too
        assertTrue(f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", createdAt = f.clock, app = "com.chat")) is CaptureResult.Refused)
        f.store.consents.set("notification:com.chat", true)
        assertTrue(f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", createdAt = f.clock, app = "com.chat")) is CaptureResult.Refused)
        f.store.consents.set("notification", true)
        assertTrue(f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", createdAt = f.clock, app = "com.chat")) is CaptureResult.Stored)
        assertTrue(f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", createdAt = f.clock, app = "com.other")) is CaptureResult.Refused)
    }

    @Test fun sensitivityRules() {
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("Your OTP is 482913"))
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("card 4111 1111 1111 1111 exp 12/29"))
        assertEquals(Sensitivity.SENSITIVE, SensitivityRules.classify("PAN ABCDE1234F"))
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("lunch with Asha on Friday"))
        assertEquals(Sensitivity.PERSONAL, SensitivityRules.classify("order 1234 5678 9012 3456 shipped")) // fails Luhn
    }

    @Test fun attachmentsAreEncryptedAndReadable() {
        val f = StoreFixture()
        val png = ByteArray(150_000) { (it % 256).toByte() }
        val id = f.note("receipt", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/png", png)))
        val att = f.store.getItem(id)!!.attachments.single()
        assertEquals(150_000, att.size.toInt())
        assertContentEquals(png, f.store.readAttachment(att.id))
        val stored = f.blobs.blobs.values.single()
        assertTrue(stored.size > png.size)
        assertTrue(!stored.copyOfRange(30, 130).contentEquals(png.copyOfRange(0, 100)))
    }

    @Test fun imageWithoutTextQueuesOcr() {
        val f = StoreFixture()
        val id = f.note("", kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(10))))
        assertEquals(listOf(id to "ocr"), f.store.pendingJobs())
        f.store.setImageText(id, null, "Boarding pass gate 12", 0.9f, "test")
        assertTrue(f.store.pendingJobs(MemoryStore.JOB_OCR).isEmpty())
        // the read text is what Atom's digest is made from (D391): it waits for one now
        assertEquals(listOf(id to "digest"), f.store.pendingJobs())
        assertTrue(f.store.search.search("boarding").any { it.item.id == id })
    }

    @Test fun updateReindexes() {
        val f = StoreFixture()
        val id = f.note("alpha bravo")
        assertTrue(f.store.search.search("charlie").isEmpty())
        f.store.updateItem(id, text = "alpha charlie")
        assertEquals(id, f.store.search.search("charlie").first().item.id)
        assertTrue(f.store.search.search("bravo").none { it.reasons.contains("words match") })
    }

    @Test fun timelineIsNewestFirstAndPaged() {
        val f = StoreFixture()
        repeat(5) { f.clock += 1000; f.note("note $it") }
        val page = f.store.items(3)
        assertEquals(listOf("note 4", "note 3", "note 2"), page.map { it.text })
        assertEquals(listOf("note 1", "note 0"), f.store.items(3, page.last().createdAt).map { it.text })
    }
}
