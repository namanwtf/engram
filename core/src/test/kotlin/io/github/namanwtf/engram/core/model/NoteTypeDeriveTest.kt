package io.github.namanwtf.engram.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D425: each rule of [NoteType.derive], in its order, and the note an odd or unknown combination falls to. */
class NoteTypeDeriveTest {
    private fun d(kind: String, source: String, vararg mimes: String) = NoteType.derive(kind, source, mimes.toList())

    @Test fun aSourceThatMakesOneKindDecidesFirst() {
        // even against a kind or a file that would say otherwise
        assertEquals(NoteType.SCREENSHOT, d("photo", "screenshot", "video/mp4"))
        assertEquals(NoteType.CALL, d("note", "call_log"))
        assertEquals(NoteType.PLACE, d("note", "places"))
        assertEquals(NoteType.EVENT, d("note", "calendar", "application/pdf"))
        assertEquals(NoteType.MESSAGE, d("web", "notification"))
        assertEquals(NoteType.JOURNAL, d("note", "day_page"))
    }

    @Test fun thenAKindThatSaysIt() {
        assertEquals(NoteType.SCREENSHOT, d("screenshot", "share"))
        assertEquals(NoteType.VOICE, d("voice", "voice", "audio/mp4"))
        assertEquals(NoteType.VOICE, d("voice", "link"))
        assertEquals(NoteType.CALL, d("call", "import"))
        assertEquals(NoteType.PLACE, d("stay", "import"))
        assertEquals(NoteType.EVENT, d("event", "link"))
        assertEquals(NoteType.MESSAGE, d("message", "link"))
        assertEquals(NoteType.LINK, d("web", "share", "image/png"))
    }

    @Test fun thenItsFilesWhateverTheirOrder() {
        assertEquals(NoteType.VIDEO, d("note", "share", "video/mp4"))
        assertEquals(NoteType.VIDEO, d("photo", "share", "image/jpeg", "video/mp4"))
        assertEquals(NoteType.VIDEO, d("photo", "share", "video/mp4", "image/jpeg"))
        assertEquals(NoteType.PHOTO, d("note", "share", "image/heic"))
        assertEquals(NoteType.PHOTO, d("other", "camera", "audio/ogg", "image/jpeg"))
        assertEquals(NoteType.VOICE, d("note", "share", "audio/mpeg"))
        assertEquals(NoteType.VOICE, d("note", "share", "application/pdf", "audio/mpeg"))
        for (m in listOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain", "application/octet-stream", "")) {
            assertEquals(NoteType.DOCUMENT, d("note", "share", m), m)
        }
        // the case and the spaces of a file type do not matter
        assertEquals(NoteType.VIDEO, d("note", "share", " VIDEO/MP4 "))
        // only spaces and ASCII letters, as the migration's SQL sees them: a tab or a dotted capital I makes it some other file
        assertEquals(NoteType.DOCUMENT, d("note", "share", "\tvideo/mp4"))
        assertEquals(NoteType.DOCUMENT, d("note", "share", "V\u0130DEO/mp4"))
    }

    @Test fun thenAPhotoWithoutAFileElseANote() {
        assertEquals(NoteType.PHOTO, d("photo", "link"))
        assertEquals(NoteType.NOTE, d("note", "manual"))
        assertEquals(NoteType.NOTE, d("other", "link"))
        assertEquals(NoteType.NOTE, d("note", "clipboard"))
        assertEquals(NoteType.NOTE, d("note", "tile"))
    }

    @Test fun anUnknownKindOrSourceFallsToItsFilesOrANote() {
        assertEquals(NoteType.NOTE, d("hologram", "pigeon"))
        assertEquals(NoteType.NOTE, d("", ""))
        assertEquals(NoteType.DOCUMENT, d("hologram", "pigeon", "application/x-weird"))
        assertEquals(NoteType.PHOTO, d("PHOTO", "Share", "image/png"), "stored values are lower case: an upper-case kind is not one")
        assertEquals(NoteType.NOTE, d("PHOTO", "Screenshot"))
    }

    @Test fun theStoredValuesNeverChange() {
        assertEquals(
            listOf("note", "journal", "topic", "learned", "highlight", "skill", "code", "ai_session", "screenshot", "photo", "video", "voice",
                "link", "document", "message", "event", "call", "place"),
            NoteType.entries.map { it.wire },
        )
        assertEquals(NoteType.NOTE, NoteType.parse("nonsense"))
        assertFalse(NoteType.known("nonsense")); assertTrue(NoteType.known("ai_session"))
        assertEquals(NoteType.entries - NoteType.CALL - NoteType.PLACE, NoteType.choosable)
        assertEquals(listOf("capture", "person", "ai"), TypeBy.entries.map { it.wire })
    }
}
