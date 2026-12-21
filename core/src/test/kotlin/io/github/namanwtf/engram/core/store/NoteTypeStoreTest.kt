package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.TypeBy
import io.github.namanwtf.engram.core.places.DetectedStay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D425: a note is kept with the type its source, kind and files give, and the person can change it on the Note screen. */
class NoteTypeStoreTest {
    private val f = StoreFixture()

    private fun keep(c: NewCapture): String = (f.store.capture(c) as CaptureResult.Stored).itemId

    private fun type(id: String) = f.store.getItem(id)!!.let { it.type to it.typeBy }

    @Test fun eachWayInKeepsItsType() {
        for (s in listOf("share", "screenshot", "calendar", "calendar:42", "places", "manual")) f.store.consents.set(s, true)
        val photo = keep(NewCapture(CaptureSource.SHARE, ItemKind.PHOTO, "", createdAt = f.clock, attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(10)))))
        val video = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "", createdAt = f.clock + 1, attachments = listOf(NewAttachment("file", "video/mp4", ByteArray(10)))))
        val pdf = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "the lease", createdAt = f.clock + 2, attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(10)))))
        val link = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/post/1", createdAt = f.clock + 3))
        val typed = f.note("Buy milk")
        val day = keep(NewCapture(CaptureSource.DAY_PAGE, ItemKind.NOTE, "A quiet Sunday", createdAt = f.clock + 4))
        val at = f.clock + 3_600_000
        val event = keep(NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, "Dentist", "Dentist", at, sourceKey = "calendar:42:7:$at", event = EventDetails("42", 7, at, at + 3_600_000)))
        val stay = keep(f.store.local.capture(DetectedStay(28.6, 77.2, 20.0, f.clock - 7_200_000, f.clock - 3_600_000, 5)))
        assertEquals(NoteType.PHOTO, type(photo).first)
        assertEquals(NoteType.VIDEO, type(video).first)
        assertEquals(NoteType.DOCUMENT, type(pdf).first)
        assertEquals(NoteType.LINK, type(link).first)
        assertEquals(NoteType.NOTE, type(typed).first)
        assertEquals(NoteType.JOURNAL, type(day).first)
        assertEquals(NoteType.EVENT, type(event).first)
        assertEquals(NoteType.PLACE, type(stay).first)
        for (id in listOf(photo, video, pdf, link, typed, day, event, stay)) assertEquals(TypeBy.CAPTURE, type(id).second)
    }

    @Test fun aScreenshotsPreviewDoesNotMakeItAPhoto() {
        f.store.consents.set("screenshot", true)
        val id = keep(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = f.clock,
            attachments = listOf(NewAttachment("image", "image/png", ByteArray(10)), NewAttachment("thumb", "image/webp", ByteArray(10)))))
        assertEquals(NoteType.SCREENSHOT, type(id).first)
    }

    @Test fun thePersonGivesATypeAndItIsTheirs() {
        val id = f.note("git rebase -i HEAD~3 squashes the last three")
        assertTrue(f.store.setType(id, NoteType.CODE))
        assertEquals(NoteType.CODE to TypeBy.PERSON, type(id))
        assertTrue(f.store.setType(id, NoteType.LEARNED))
        assertEquals(NoteType.LEARNED to TypeBy.PERSON, type(id))
        assertFalse(f.store.setType("no-such-note", NoteType.CODE))
    }

    @Test fun aTypeIsNotAnEditOfTheNote() {
        val id = f.note("Dinner with Riya on Friday at 8")
        val before = f.store.getItem(id)!!
        f.clock += 60_000
        f.store.setType(id, NoteType.JOURNAL)
        assertEquals(before.copy(type = NoteType.JOURNAL, typeBy = TypeBy.PERSON), f.store.getItem(id)!!, "only the type changed")
    }

    @Test fun aCallOrAPlaceIsNeitherGivenNorChanged() {
        f.store.consents.set("places", true)
        val note = f.note("x")
        assertFalse(f.store.setType(note, NoteType.CALL))
        assertFalse(f.store.setType(note, NoteType.PLACE))
        assertEquals(NoteType.NOTE to TypeBy.CAPTURE, type(note))
        val stay = keep(f.store.local.capture(DetectedStay(28.6, 77.2, 20.0, f.clock - 7_200_000, f.clock - 3_600_000, 5)))
        assertFalse(f.store.setType(stay, NoteType.NOTE), "what a stay is is what made it")
        assertEquals(NoteType.PLACE to TypeBy.CAPTURE, type(stay))
    }

    @Test fun thePersonsTypeOutlivesTheSourceReadingTheThingAgain() {
        f.store.consents.set("calendar", true); f.store.consents.set("calendar:42", true)
        val at = f.clock + 3_600_000
        fun read(title: String) = keep(NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, title, title, at, sourceKey = "calendar:42:7:$at", event = EventDetails("42", 7, at, at + 3_600_000)))
        val id = read("Standup")
        f.store.setType(id, NoteType.AI_SESSION)
        assertEquals(id, read("Standup with the team"), "the same event, read again with a new title")
        assertEquals(NoteType.AI_SESSION to TypeBy.PERSON, type(id))
    }
}
