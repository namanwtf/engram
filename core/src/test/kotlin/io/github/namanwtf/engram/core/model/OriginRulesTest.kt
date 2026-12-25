package io.github.namanwtf.engram.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D426: what a capture's way back is, and which values are kept at all. */
class OriginRulesTest {
    private val at = 1_765_000_000_000L

    private fun cap(source: CaptureSource, kind: ItemKind = ItemKind.NOTE, text: String = "", origin: NewOrigin? = null, app: String? = null, event: EventDetails? = null) =
        NewCapture(source, kind, text, createdAt = at, origin = origin, app = app, event = event)

    @Test fun theFirstWebAddressWithoutTheSentencesEnd() {
        assertEquals("https://youtu.be/abc?t=1", OriginRules.webAddress("watch this https://youtu.be/abc?t=1. so good"))
        assertEquals("http://example.com/a(b", OriginRules.webAddress("(see http://example.com/a(b)"))
        assertEquals("https://a.example/x", OriginRules.webAddress("first https://a.example/x then https://b.example/y"))
        assertEquals("HTTPS://Example.com/Post", OriginRules.webAddress("HTTPS://Example.com/Post"))
        assertNull(OriginRules.webAddress("no address here, only example.com"))
        assertNull(OriginRules.webAddress("javascript:alert(1) intent://x ftp://files.example/a"))
        assertNull(OriginRules.webAddress("https://" + "a".repeat(OriginRules.MAX_URL)), "too long")
    }

    /** D431: every web address read in a picture, in order, once each, without the sentence's end, at most [max]; only ones Engram opens. */
    @Test fun theWebAddressesInATextInOrderOnceEach() {
        assertEquals(
            listOf("https://www.zomato.com/b/TX81Q", "http://maps.app.goo.gl/Toit42"),
            OriginRules.webAddresses("Manage: https://www.zomato.com/b/TX81Q. Map: http://maps.app.goo.gl/Toit42, again https://www.zomato.com/b/TX81Q!"),
        )
        assertEquals(emptyList(), OriginRules.webAddresses("ftp://x.org mailto:a@b.c javascript:alert(1) https:// www.example.com/a"))
        assertEquals(emptyList(), OriginRules.webAddresses(""))
        val many = (1..9).joinToString(" ") { "https://s$it.example.com/" }
        assertEquals((1..5).map { "https://s$it.example.com/" }, OriginRules.webAddresses(many))
        assertEquals(listOf("https://s1.example.com/", "https://s2.example.com/"), OriginRules.webAddresses(many, max = 2))
        // the first of them is the one webAddress gives
        assertEquals(OriginRules.webAddress(many), OriginRules.webAddresses(many).first())
    }

    private fun note(source: CaptureSource, sensitivity: Sensitivity) = Item(
        id = "i1", kind = ItemKind.SCREENSHOT, source = source, createdAt = at, updatedAt = at, title = "", text = "", dueAt = null,
        sensitivity = sensitivity, direction = io.github.namanwtf.engram.core.extract.Direction.SELF, sender = null, app = null, thread = null, state = "active",
    )

    /** D431: a sensitive note never offers a web address read off a screen (when read, or worked out later from a screenshot's text). */
    @Test fun aSensitiveNoteNeverOffersAnAddressReadOffAScreen() {
        val url = "https://bank.example.com/login?token=91AB"
        val screen = Origin("i1", OriginKind.WEB, url = url, at = at, how = OriginHow.SCREEN)
        val later = screen.copy(how = OriginHow.BACKFILL)
        val said = screen.copy(how = OriginHow.CAPTURE)
        val app = Origin("i1", OriginKind.APP, app = "com.whatsapp", at = at)
        val secret = note(CaptureSource.SCREENSHOT, Sensitivity.SENSITIVE)
        assertNull(OriginRules.offerable(secret, screen))
        assertNull(OriginRules.offerable(secret, later))
        assertNull(OriginRules.offerable(note(CaptureSource.CAMERA, Sensitivity.SENSITIVE), screen))
        // what a source said, or what was shared, is the way back the person kept; an app opens nothing
        assertEquals(said, OriginRules.offerable(secret, said))
        assertEquals(later, OriginRules.offerable(note(CaptureSource.SHARE, Sensitivity.SENSITIVE), later))
        assertEquals(app, OriginRules.offerable(secret, app))
        assertNull(OriginRules.offerable(secret, null))
        // a sensitive screenshot whose way back is its app and the time, worked out later (no address): still offered, it opens nothing
        val appLater = Origin("i1", OriginKind.APP, app = "com.whatsapp", at = at, how = OriginHow.BACKFILL)
        assertEquals(appLater, OriginRules.offerable(secret, appLater))
        assertFalse(OriginRules.readOffScreen(secret, appLater))
        // a note that is not sensitive offers them all
        for (o in listOf(screen, later, said, app)) assertEquals(o, OriginRules.offerable(note(CaptureSource.SCREENSHOT, Sensitivity.PERSONAL), o))
        assertTrue(OriginRules.readOffScreen(secret, screen) && OriginRules.readOffScreen(secret, later))
        assertFalse(OriginRules.readOffScreen(note(CaptureSource.SHARE, Sensitivity.PERSONAL), later) || OriginRules.readOffScreen(secret, said))
    }

    @Test fun onlyAWebAddressWithAHostIsOneToOpen() {
        for (ok in listOf("https://example.com", "http://example.com/a?b=c#d", "https://xn--e1afmkfd.xn--p1ai/")) assertTrue(OriginRules.isWeb(ok), ok)
        for (bad in listOf(null, "", "https://", "https:///etc/passwd", "https://@evil", "content://media/1", "file:///sdcard/a", "intent://x#Intent;end",
            "javascript:alert(1)", "https://exa mple.com", "https://example.com/\n", "market://details?id=x",
            // a control character that is not a space: a NUL or a DEL hidden in the address
            "https://e.com/\u0000", "https://e.com/a\u007Fb")) assertFalse(OriginRules.isWeb(bad), bad.toString())
    }

    @Test fun aScreenshotsAddressIsAWebAddressOrAnAddressBarNearItsTop() {
        assertEquals("https://example.com/a", OriginRules.screenAddress("Riya\nsee https://example.com/a\nok"))
        assertEquals("https://youtube.com/watch?v=abc", OriginRules.screenAddress("9:41\n\nyoutube.com/watch?v=abc\nA video title"))
        assertEquals("https://www.reddit.com/r/india/comments/1", OriginRules.screenAddress("www.reddit.com/r/india/comments/1\nPost"))
        assertNull(OriginRules.screenAddress("9:41\nInbox\nPromotions\nyoutube.com/watch?v=abc"), "only the first three lines can be an address bar")
        assertNull(OriginRules.screenAddress("riya@gmail.com\nexample.com\nHello"), "a host alone, or an email, is not an address bar")
        assertNull(OriginRules.screenAddress("Are we still on for Friday dinner?"))
        assertNull(OriginRules.screenAddress(""))
    }

    @Test fun theAppAScreenshotWasTakenInFromItsFileName() {
        assertEquals("Chrome", OriginRules.appFromScreenshotName("Screenshot_20261209-200312_Chrome.jpg"))
        assertEquals("WhatsApp", OriginRules.appFromScreenshotName("Screenshot_20261209-200312_WhatsApp.png"))
        assertEquals("com.android.chrome", OriginRules.appFromScreenshotName("Screenshot_2026-12-09-20-03-12-123_com.android.chrome.jpg"))
        assertNull(OriginRules.appFromScreenshotName("Screenshot_20261209-200312.png"), "a Pixel's name says no app")
        assertNull(OriginRules.appFromScreenshotName("Screenshot_20261209_200312.png"), "digits are not an app")
        assertNull(OriginRules.appFromScreenshotName("IMG_20261209_Chrome.jpg"))
        assertNull(OriginRules.appFromScreenshotName("Screenshot_1_<script>.png"))
        assertNull(OriginRules.appFromScreenshotName(null))
    }

    @Test fun eachSourceKeepsItsWayBack() {
        // a post shared from an app: its address, and the app when it said who it is
        val web = OriginRules.of("i", cap(CaptureSource.SHARE, ItemKind.WEB, "https://www.instagram.com/p/xyz/ look", NewOrigin(app = "com.instagram.android")))!!
        assertEquals(Origin("i", OriginKind.WEB, url = "https://www.instagram.com/p/xyz/", app = "com.instagram.android", at = at), web)
        // a file shared from where it lives
        val file = OriginRules.of("i", cap(CaptureSource.SHARE, text = "", origin = NewOrigin(fileUri = "content://com.android.providers.downloads.documents/document/42", fileName = "lease.pdf")))!!
        assertEquals(Origin("i", OriginKind.FILE, location = "content://com.android.providers.downloads.documents/document/42", label = "lease.pdf", at = at), file)
        // a photo from the gallery is the person's own: PR 4 keeps it by reference; here only the time
        assertEquals(OriginKind.APP, OriginRules.of("i", cap(CaptureSource.SHARE, ItemKind.PHOTO, origin = NewOrigin(fileUri = "content://media/external/images/media/9")))!!.kind)
        // shared words without an address: who (if told) and when
        assertEquals(Origin("i", OriginKind.APP, at = at), OriginRules.of("i", cap(CaptureSource.SHARE, text = "pick up milk")))
        // a screenshot: the app its file name gave; its address comes once its text is read
        assertEquals(Origin("i", OriginKind.APP, app = "Chrome", at = at), OriginRules.of("i", cap(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, origin = NewOrigin(app = "Chrome"))))
        // a notification: the app that posted it
        assertEquals(Origin("i", OriginKind.APP, app = "com.whatsapp", at = at), OriginRules.of("i", cap(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", app = "com.whatsapp")))
        // a calendar event, by its id
        assertEquals(Origin("i", OriginKind.CALENDAR, location = "7", at = at), OriginRules.of("i", cap(CaptureSource.CALENDAR, ItemKind.EVENT, event = EventDetails("1", 7, at, at + 1))))
        // another app over Cosmos Link
        assertEquals(Origin("i", OriginKind.WEB, url = "https://example.com/a", app = "app.atom", at = at), OriginRules.of("i", cap(CaptureSource.LINK, text = "read https://example.com/a", origin = NewOrigin(app = "app.atom"))))
        // a notification's text with an address is still the notification's: its app is the way back
        assertEquals(OriginKind.APP, OriginRules.of("i", cap(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "https://bank.example/otp", app = "com.bank"))!!.kind)
    }

    @Test fun aNoteThatLivesInEngramOrACallOrAStayHasNone() {
        for (s in listOf(CaptureSource.MANUAL, CaptureSource.TILE, CaptureSource.VOICE, CaptureSource.DAY_PAGE, CaptureSource.CLIPBOARD, CaptureSource.IMPORT, CaptureSource.CAMERA)) {
            assertNull(OriginRules.of("i", cap(s, text = "https://example.com/a")), s.wire)
        }
        assertNull(OriginRules.of("i", cap(CaptureSource.CALL_LOG, ItemKind.CALL)))
        assertNull(OriginRules.of("i", cap(CaptureSource.PLACES, ItemKind.STAY)))
        assertNull(OriginRules.of("i", cap(CaptureSource.SHARE, ItemKind.CALL, "https://example.com")), "a call's kind from anywhere")
    }

    @Test fun aSourcesWordsAreCheckedBeforeTheyAreKept() {
        // a file address that is not content://, or too long: not kept as a file
        assertEquals(OriginKind.APP, OriginRules.of("i", cap(CaptureSource.SHARE, origin = NewOrigin(fileUri = "file:///data/data/x/db")))!!.kind)
        assertEquals(OriginKind.APP, OriginRules.of("i", cap(CaptureSource.SHARE, origin = NewOrigin(fileUri = "content://a/" + "b".repeat(OriginRules.MAX_URL))))!!.kind)
        // an app name with a control character, or blank: not told
        assertNull(OriginRules.of("i", cap(CaptureSource.SHARE, origin = NewOrigin(app = "evil\u0000app")))!!.app)
        assertNull(OriginRules.of("i", cap(CaptureSource.SHARE, origin = NewOrigin(app = "  ")))!!.app)
    }

    @Test fun onlyWhatItsKindNeedsIsValid() {
        assertTrue(OriginRules.valid(Origin("i", OriginKind.WEB, url = "https://e.com/a", at = at)))
        assertTrue(OriginRules.valid(Origin("i", OriginKind.WEB, url = "https://e.com/a", at = at, how = OriginHow.SCREEN)))
        assertTrue(OriginRules.valid(Origin("i", OriginKind.FILE, location = "content://p/1", label = "a.pdf", at = at)))
        assertTrue(OriginRules.valid(Origin("i", OriginKind.CALENDAR, location = "7", at = at)))
        assertTrue(OriginRules.valid(Origin("i", OriginKind.APP, app = "Chrome", at = at)))
        assertTrue(OriginRules.valid(Origin("i", OriginKind.APP, at = at, how = OriginHow.BACKFILL)))
        for (bad in listOf(
            Origin("i", OriginKind.GALLERY, location = "content://media/external/images/media/9", at = at), // PR 4
            Origin("i", OriginKind.WEB, at = at),
            Origin("i", OriginKind.WEB, url = "javascript:alert(1)", at = at),
            Origin("i", OriginKind.WEB, url = "https://e.com", location = "7", at = at),
            Origin("i", OriginKind.FILE, location = "content://media/external/images/media/9", at = at),
            Origin("i", OriginKind.FILE, location = "file:///a", at = at),
            Origin("i", OriginKind.FILE, location = "content:///x", at = at), // no authority: no app's file
            Origin("i", OriginKind.FILE, location = "content://p/1", url = "https://e.com", at = at),
            Origin("i", OriginKind.CALENDAR, location = "x7", at = at),
            Origin("i", OriginKind.CALENDAR, location = "7", url = "https://e.com", at = at),
            Origin("i", OriginKind.APP, url = "https://e.com", at = at),
            Origin("i", OriginKind.APP, location = "content://p/1", at = at),
            Origin("i", OriginKind.APP, label = "a.pdf", at = at),
            Origin("i", OriginKind.APP, at = at, how = OriginHow.SCREEN),
            Origin("i", OriginKind.APP, app = "a\nb", at = at),
            Origin("i", OriginKind.APP, at = 0),
        )) assertFalse(OriginRules.valid(bad), bad.toString())
    }

    /**
     * An app's name or a file's name, as kept: at most 255 characters, not blank, no control characters. Anything else is allowed (an app's
     * label has spaces and any script; the Note screen shows it as text only, cleaned by LinkDisplay.safeLabel). A screenshot's file
     * name gives only a name of letters, digits, spaces and ._+- ([OriginRules.appFromScreenshotName]).
     */
    @Test fun anAppsNameIsShortNotBlankAndHasNoControlCharacter() {
        for (ok in listOf("Chrome", "Google Chrome", "com.android.chrome", "a<b> c", "हिंदी ऐप", "x".repeat(OriginRules.MAX_NAME))) {
            assertTrue(OriginRules.isAppName(ok), ok)
            assertTrue(OriginRules.valid(Origin("i", OriginKind.APP, app = ok, at = at)), ok)
            assertTrue(OriginRules.valid(Origin("i", OriginKind.FILE, location = "content://p/1", label = ok, at = at)), ok)
        }
        for (bad in listOf(null, "", "   ", "a\u0000b", "a\tb", "a\u001Bb", "a\u007Fb", "a\u0085b", "x".repeat(OriginRules.MAX_NAME + 1))) {
            assertFalse(OriginRules.isAppName(bad), bad.toString())
            assertFalse(OriginRules.valid(Origin("i", OriginKind.APP, app = bad ?: "", at = at)), bad.toString())
            assertFalse(OriginRules.valid(Origin("i", OriginKind.FILE, location = "content://p/1", label = bad ?: "", at = at)), bad.toString())
        }
    }

    @Test fun storedValuesNeverChange() {
        assertEquals(listOf("web", "file", "calendar", "app", "gallery"), OriginKind.entries.map { it.wire })
        assertEquals(listOf("capture", "screen", "backfill"), OriginHow.entries.map { it.wire })
        assertEquals(setOf(OriginKind.WEB, OriginKind.FILE, OriginKind.CALENDAR, OriginKind.APP), OriginKind.written)
    }
}
