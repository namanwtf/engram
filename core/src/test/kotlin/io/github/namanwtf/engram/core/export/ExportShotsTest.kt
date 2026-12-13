package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.shots.DAY
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ShotsFixture
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D192, D193: previews, removed images and "keep this image" go out in an export and come back; a file that lies about them is refused. */
class ExportShotsTest {
    private val p = Phrase()

    private fun restored(from: StoreFixture): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(exportOf(from, p)), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val r = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }.reason
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"), "nothing of a refused file is kept")
        return r
    }

    @Test fun previewsRemovedImagesAndKeptImagesComeBack() {
        val s = ShotsFixture()
        val gone = s.shot(40.0, "an old receipt")
        val kept = s.shot(41.0, "a meme I like")
        val young = s.shot(2.0, "today's screenshot")
        val unread = s.shot(1.0, text = null, thumb = false)
        val e = ImageExpiry(s.store)
        e.keep(listOf(kept))
        assertEquals(listOf(gone), e.remove(listOf(gone)))
        val removedAt = e.state(gone)!!.removedAt!!
        val preview = s.store.readAttachment(s.thumbOf(gone)!!.id)!!
        val youngImage = s.store.readAttachment(s.imageOf(young)!!.id)!!

        val b = restored(s.f)
        val bi = ImageExpiry(b.store)
        // the removed image stays removed, with its date, its text and its preview
        assertNull(b.store.getItem(gone)!!.attachments.firstOrNull { it.kind == "image" })
        assertEquals(removedAt, bi.state(gone)!!.removedAt)
        assertEquals("an old receipt", b.store.recognizedText(gone).single().text)
        assertContentEquals(preview, b.store.readAttachment(b.store.getItem(gone)!!.attachments.single { it.kind == "thumb" }.id))
        // the image kept on purpose stays kept, and is not offered
        assertTrue(bi.state(kept)!!.kept)
        assertEquals(emptyList(), ExpiryCandidates(b.store).list(b.clock + 100 * DAY).map { it.itemId }.filter { it == gone || it == kept })
        // an untouched screenshot comes back with both files
        assertContentEquals(youngImage, b.store.readAttachment(b.store.getItem(young)!!.attachments.single { it.kind == "image" }.id))
        assertNotNull(b.store.getItem(young)!!.attachments.singleOrNull { it.kind == "thumb" })
        assertNull(bi.state(young))
        // only the screenshot never read waits for its reading again: a preview is not read, nor is a removed image
        val queued = b.db.query("SELECT item_id FROM jobs WHERE kind = ? AND state = 'pending'", listOf(MemoryStore.JOB_OCR)) { it.getString(0) }
        assertEquals(listOf(unread), queued)
    }

    @Test fun anEarlierSchemaFileWithAnImageStateIsDamage() {
        val s = ShotsFixture()
        val id = s.shot(40.0)
        // an image state row in a file written by an earlier schema (5 or 6), which had no such table
        for (earlier in ExportFormat.FORMAT1_MIN_SCHEMA until Table.IMAGE_EXPIRY.since) {
            val old = craft(p, schema = earlier) { w -> w.row(Table.IMAGE_EXPIRY, listOf(id, "keep", 1L)); w.end() }
            assertEquals(ExportException.Reason.DAMAGED, rejected(old))
        }
        // the same row in a file of the current schema is checked for real: there is no such screenshot in it
        val orphan = craft(p) { w -> w.row(Table.IMAGE_EXPIRY, listOf(id, "keep", 1L)); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, rejected(orphan))
        // a state Engram never writes
        s.store.db.execute("INSERT INTO image_expiry(item_id, state, at) VALUES(?, 'shredded', 1)", listOf(id))
        assertEquals(ExportException.Reason.DAMAGED, rejected(exportOf(s.f, p)))
    }

    @Test fun aRemovedImageThatIsStillThereIsDamage() {
        val s = ShotsFixture()
        val id = s.shot(40.0)
        s.store.db.execute("INSERT INTO image_expiry(item_id, state, at) VALUES(?, 'removed', 1)", listOf(id))
        assertEquals(ExportException.Reason.DAMAGED, rejected(exportOf(s.f, p)))
    }

    @Test fun anImageStateOrAPreviewOfSomethingElseIsDamage() {
        val s = ShotsFixture()
        val shared = s.shot(40.0, "a shared picture", thumb = false, source = CaptureSource.SHARE, kind = ItemKind.PHOTO)
        s.store.db.execute("INSERT INTO image_expiry(item_id, state, at) VALUES(?, 'keep', 1)", listOf(shared))
        assertEquals(ExportException.Reason.DAMAGED, rejected(exportOf(s.f, p)))

        val t = ShotsFixture()
        val other = t.shot(40.0, "a shared picture", thumb = false, source = CaptureSource.SHARE, kind = ItemKind.PHOTO)
        t.store.db.execute("UPDATE attachments SET kind = 'thumb' WHERE item_id = ?", listOf(other))
        assertEquals(ExportException.Reason.DAMAGED, rejected(exportOf(t.f, p)))
    }

    @Test fun twoPreviewsOfOneScreenshotAreDamage() {
        val s = ShotsFixture()
        val id = s.shot(40.0)
        // the full image passed off as a second preview (it is small enough to be one)
        s.store.db.execute("UPDATE attachments SET kind = 'thumb' WHERE item_id = ? AND kind = 'image'", listOf(id))
        assertEquals(ExportException.Reason.DAMAGED, rejected(exportOf(s.f, p)))
    }
}
