package io.github.namanwtf.engram.ui.common

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabelsFormatTest {
    private fun <T> assertAllDistinctAndReal(name: String, ids: List<Int>, values: List<T>) {
        assertTrue(ids.all { it != 0 }, "$name: every value needs a string")
        assertEquals(ids.size, ids.toSet().size, "$name: two values share one string: ${values.zip(ids)}")
    }

    @Test fun everyEnumValueHasItsOwnString() {
        assertAllDistinctAndReal("source", CaptureSource.entries.map { it.labelRes() }, CaptureSource.entries)
        assertAllDistinctAndReal("source why", CaptureSource.entries.map { it.whyRes() }, CaptureSource.entries)
        assertAllDistinctAndReal("item kind", ItemKind.entries.map { it.labelRes() }, ItemKind.entries)
        assertAllDistinctAndReal("sensitivity", Sensitivity.entries.map { it.labelRes() }, Sensitivity.entries)
        assertAllDistinctAndReal("user state", UserState.entries.map { it.labelRes() }, UserState.entries)
        assertAllDistinctAndReal("card kind", CardKind.entries.map { it.labelRes() }, CardKind.entries)
    }

    @Test fun everyEnumValueHasAnIcon() {
        // a `when` without a branch would not compile; this guards against one that throws or returns nothing at run time
        CaptureSource.entries.forEach { it.icon() }
        ItemKind.entries.forEach { it.icon() }
    }

    @Test fun everyKindOfFactTheRulesProduceHasAName() {
        // extractions are stored in lower case; an unknown kind would show its raw name
        for (k in ExtractionKind.entries) assertTrue(extractionKindRes(k.name.lowercase()) != null, "no string for fact kind $k")
        assertNull(extractionKindRes("something-new"))
    }

    @Test fun theItemScreenSaysWhatTheThingIs() {
        fun booking(type: String?, state: UserState = UserState.AUTO) = StoredExtraction(
            "e", "i", "booking", "6E 203", 0, 6, 0.9f, "rules", null, if (type == null) emptyMap() else mapOf(BookingAttrs.TYPE to type), state,
        )
        assertEquals(R.string.booking_flight, itemTitleRes(ItemKind.MESSAGE, listOf(booking("flight"))), "a booking is not a \"Note\"")
        assertEquals(R.string.booking_train, itemTitleRes(ItemKind.NOTE, listOf(booking("train"))))
        assertEquals(R.string.ext_booking, itemTitleRes(ItemKind.NOTE, listOf(booking(null))))
        assertEquals(R.string.ext_booking, itemTitleRes(ItemKind.NOTE, listOf(booking("spaceship"))))
        assertEquals(R.string.item_title, itemTitleRes(ItemKind.NOTE, listOf(booking("flight", UserState.REJECTED))), "a rejected booking is no booking")
        assertEquals(R.string.kind_photo, itemTitleRes(ItemKind.PHOTO, emptyList()))
        assertEquals(R.string.kind_screenshot, itemTitleRes(ItemKind.SCREENSHOT, emptyList()))
        assertEquals(R.string.kind_voice, itemTitleRes(ItemKind.VOICE, emptyList()))
        for (k in listOf(ItemKind.NOTE, ItemKind.MESSAGE, ItemKind.WEB, ItemKind.EVENT, ItemKind.OTHER)) assertEquals(R.string.item_title, itemTitleRes(k, emptyList()), k.name)
    }

    @Test fun searchReasonsAreTranslatedAndKeepTheirName() {
        assertEquals(io.github.namanwtf.engram.R.string.reason_words to null, searchReasonRes("words match"))
        assertEquals(io.github.namanwtf.engram.R.string.reason_similar to null, searchReasonRes("similar wording"))
        assertEquals(io.github.namanwtf.engram.R.string.reason_recent to null, searchReasonRes("recent"))
        assertEquals(io.github.namanwtf.engram.R.string.reason_mentions to "Asha Sharma", searchReasonRes("mentions Asha Sharma"))
        assertEquals(io.github.namanwtf.engram.R.string.reason_mentions to null, searchReasonRes("mentions"))
        assertEquals(io.github.namanwtf.engram.R.string.reason_other to "brand new reason", searchReasonRes("brand new reason"))
    }

    @Test fun onlySourcesThatWorkAreOffered() {
        // the share sheet, the tile, voice notes, pictures from the gallery (D102), the screenshot watcher, notifications, the calendar
        // and the call log (D140) exist; the rest must not show a switch that does nothing. Places (D141) was removed in D444.
        assertEquals(
            listOf(
                CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.VOICE, CaptureSource.CAMERA, CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR,
                CaptureSource.CALL_LOG,
            ),
            ToggleableSources,
        )
        // clipboard is not built yet; places was removed for battery (D444) and is offered nowhere
        for (s in listOf(CaptureSource.CLIPBOARD, CaptureSource.PLACES)) {
            assertTrue(s !in ToggleableSources, "$s is not offered")
        }
    }

    @Test fun aRestoreSetsEverySwitchOnThisScreenOff() {
        // the restore screen says every way of capturing starts off: every switch the app shows must be one a restore sets off
        for (s in ToggleableSources) assertTrue(s.wire in io.github.namanwtf.engram.core.export.Restorer.SOURCES_OFF, "$s stays on after a restore")
    }

    @Test fun attachmentKindsAndFileTypesReadInWords() {
        assertNotEquals(attachmentKindRes("image"), attachmentKindRes("audio"))
        assertEquals(attachmentKindRes("file"), attachmentKindRes("anything-else"))
        assertEquals(mimeLabelRes("image/png"), mimeLabelRes("IMAGE/JPEG"))
        assertEquals(mimeLabelRes("image/png"), mimeLabelRes("image/webp; charset=binary"))
        assertNotEquals(mimeLabelRes("image/png"), mimeLabelRes("audio/ogg"))
        assertNotEquals(mimeLabelRes("video/mp4"), mimeLabelRes("application/pdf"))
        assertNotEquals(mimeLabelRes("text/plain"), mimeLabelRes("application/octet-stream"))
        assertEquals(mimeLabelRes("application/octet-stream"), mimeLabelRes(""))
    }

    @Test fun sizesPickTheirUnit() {
        assertEquals(SizeUnit.BYTES, sizeUnit(0))
        assertEquals(SizeUnit.BYTES, sizeUnit(1023))
        assertEquals(SizeUnit.KB, sizeUnit(1024))
        assertEquals(SizeUnit.KB, sizeUnit(1_048_575))
        assertEquals(SizeUnit.MB, sizeUnit(1_048_576))
    }

    @Test fun percentIsWholeAndClamped() {
        assertEquals("87%", Format.percent(0.876f))
        assertEquals("0%", Format.percent(-0.5f))
        assertEquals("100%", Format.percent(7f))
        assertEquals("50%", Format.percent(0.5f))
    }

    @Test fun theInitialIsTheFirstWholeCharacter() {
        assertEquals("A", initialOf("asha sharma"))
        assertEquals("A", initialOf("  Asha"))
        assertEquals("आ", initialOf("आशा शर्मा"))
        assertEquals("É", initialOf("émile"))
        assertEquals("?", initialOf(""))
        assertEquals("?", initialOf("   "))
        // a character outside the basic plane is two chars; it must not be cut in half
        assertEquals("𝐀", initialOf("𝐀bc")) // mathematical bold A
        assertEquals("😀", initialOf("😀 smile"))
    }

    @Test fun dayOfAMomentIsItsLocalDate() {
        val noon = java.time.LocalDate.of(2026, 12, 12).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(java.time.LocalDate.of(2026, 12, 12), Format.day(noon))
    }
}
