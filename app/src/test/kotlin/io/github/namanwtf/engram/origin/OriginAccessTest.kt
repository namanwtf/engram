package io.github.namanwtf.engram.origin

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginKind
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D426: opening a note's origin is an ACTION_VIEW of what it holds and nothing else (a web address only http or https, and only as
 * BROWSABLE; a file with its read grant handed on; a calendar event by id), and the check of a local source tells "gone" from "Engram may
 * no longer open it" without asking for any permission.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class OriginAccessTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun origin(kind: OriginKind, url: String? = null, location: String? = null) = Origin("i1", kind, url = url, location = location, at = 1_000L)

    // ---- opening ----------------------------------------------------------------------------------------------------------------

    @Test fun aWebAddressOpensAsABrowsableView() {
        val i = OriginAccess.viewIntent(origin(OriginKind.WEB, url = "https://example.com/a?b=1"))!!
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals(Uri.parse("https://example.com/a?b=1"), i.data)
        assertTrue(i.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(i.component)
        assertNull(i.`package`)
        assertEquals(0, i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** D431: an address written "HTTPS://" opens as "https://": apps match an intent's scheme as written, in lower case. */
    @Test fun aWebAddressOpensWithItsSchemeInLowerCase() {
        val i = OriginAccess.viewIntent(origin(OriginKind.WEB, url = "HTTPS://Example.com/Post"))!!
        assertEquals("https", i.data!!.scheme)
        assertEquals("https://Example.com/Post", i.data.toString())
        assertTrue(i.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test fun anAddressThatIsNotAWebOneOpensNothing() {
        for (u in listOf("javascript:alert(1)", "intent://x#Intent;scheme=a;end", "file:///sdcard/a.pdf", "content://a/b", "https://", "https://a b.com/")) {
            assertNull(OriginAccess.viewIntent(origin(OriginKind.WEB, url = u)), u)
        }
        assertNull(OriginAccess.viewIntent(origin(OriginKind.WEB)))
    }

    @Test fun aFileOpensWithItsReadGrantHandedOn() {
        val i = OriginAccess.viewIntent(origin(OriginKind.FILE, location = "content://docs.example/document/7"))!!
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals(Uri.parse("content://docs.example/document/7"), i.data)
        assertTrue(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, i.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertFalse(i.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test fun aGalleryOrNonContentFileOpensNothing() {
        // the person's own photos and videos are a later step (they need a media permission Engram does not ask for here)
        assertNull(OriginAccess.viewIntent(origin(OriginKind.FILE, location = "content://media/external/images/media/12")))
        assertNull(OriginAccess.viewIntent(origin(OriginKind.FILE, location = "file:///sdcard/a.pdf")))
        assertNull(OriginAccess.viewIntent(origin(OriginKind.FILE, location = "https://example.com/a.pdf")))
        assertNull(OriginAccess.viewIntent(origin(OriginKind.GALLERY, location = "content://media/external/images/media/12")))
    }

    @Test fun anEventOpensInTheCalendarById() {
        val i = OriginAccess.viewIntent(origin(OriginKind.CALENDAR, location = "42"))!!
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals(Uri.parse("content://com.android.calendar/events/42"), i.data)
        assertNull(OriginAccess.viewIntent(origin(OriginKind.CALENDAR, location = "42/../1")))
        assertNull(OriginAccess.viewIntent(origin(OriginKind.CALENDAR)))
    }

    @Test fun anAppAndATimeOpenNothing() {
        assertNull(OriginAccess.viewIntent(Origin("i1", OriginKind.APP, app = "com.whatsapp", at = 1L)))
    }

    // ---- checking ---------------------------------------------------------------------------------------------------------------

    /** A document provider: "present" is there, "gone" is not, "denied" refuses Engram, "lost" throws as a provider that forgot it does. */
    class Files : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? =
            when (uri.lastPathSegment) {
                "present" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("Lease 4B.pdf")) }
                "gone" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
                "denied" -> throw SecurityException("no grant")
                "lost" -> throw IllegalArgumentException("unknown document")
                "missing" -> throw RuntimeException(FileNotFoundException("missing"))
                else -> null
            }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    /** The calendar: event 42 is there. */
    class Calendar : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
            MatrixCursor(arrayOf(CalendarContract.Events._ID)).apply { if (args?.firstOrNull() == "42") addRow(arrayOf(42L)) }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private fun file(name: String) = origin(OriginKind.FILE, location = "content://docs.example/document/$name")

    @Test fun aFileIsThereGoneOrNoLongerOpenable() {
        Robolectric.setupContentProvider(Files::class.java, "docs.example")
        assertEquals(OriginState.PRESENT, OriginAccess.check(app, file("present")))
        assertEquals(OriginState.GONE, OriginAccess.check(app, file("gone")))
        assertEquals(OriginState.GONE, OriginAccess.check(app, file("lost")))
        assertEquals(OriginState.GONE, OriginAccess.check(app, file("nothing"))) // the provider answers no cursor
        assertEquals(OriginState.UNREACHABLE, OriginAccess.check(app, file("denied")))
        assertEquals(OriginState.UNREACHABLE, OriginAccess.check(app, file("missing"))) // anything else: not said to be gone
    }

    @Test fun aFileWhoseAppIsGoneIsGone() {
        assertEquals(OriginState.GONE, OriginAccess.check(app, origin(OriginKind.FILE, location = "content://nobody.here/document/1")))
    }

    @Test fun anEventIsUnknownWithoutCalendarAccess() {
        Robolectric.setupContentProvider(Calendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        assertEquals(OriginState.UNKNOWN, OriginAccess.check(app, origin(OriginKind.CALENDAR, location = "42")))
    }

    @Test fun anEventIsThereOrGoneWithCalendarAccess() {
        Robolectric.setupContentProvider(Calendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        assertEquals(OriginState.PRESENT, OriginAccess.check(app, origin(OriginKind.CALENDAR, location = "42")))
        assertEquals(OriginState.GONE, OriginAccess.check(app, origin(OriginKind.CALENDAR, location = "43")))
    }

    @Test fun aWebAddressIsNeverChecked() {
        // no internet: Engram cannot tell whether a page is still there, and says so
        assertEquals(OriginState.WEB, OriginAccess.check(app, origin(OriginKind.WEB, url = "https://example.com/")))
        assertEquals(OriginState.NONE, OriginAccess.check(app, Origin("i1", OriginKind.APP, at = 1L)))
    }

    @Test fun aSharedFilesLastingGrantIsGivenBack() {
        val doc = Uri.parse("content://docs.example/document/present")
        val other = Uri.parse("content://docs.example/document/kept")
        app.contentResolver.takePersistableUriPermission(doc, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.contentResolver.takePersistableUriPermission(other, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // one Engram holds no grant for, and addresses that are not a file's, are skipped without a fault
        OriginAccess.release(app, listOf(doc.toString(), "content://docs.example/document/none", "https://example.com/a", "file:///sdcard/a"))
        assertEquals(listOf(other), app.contentResolver.persistedUriPermissions.map { it.uri })
    }

    @Test fun aGrantThatCannotBeGivenBackDoesNotStopTheOthers() {
        // Android refuses to release a grant Engram does not hold (a sender that allowed the file for that moment only)
        val released = ArrayList<String>()
        val resolver = object : ContentResolver(app) {
            override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {
                if (uri.lastPathSegment == "none") throw SecurityException("no persistable grant")
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, modeFlags)
                released += uri.toString()
            }
        }
        val context = object : ContextWrapper(app) { override fun getContentResolver(): ContentResolver = resolver }
        OriginAccess.release(context, listOf("content://docs.example/document/none", "content://docs.example/document/1"))
        assertEquals(listOf("content://docs.example/document/1"), released)
    }

    // ---- what the row says ------------------------------------------------------------------------------------------------------

    @Test fun theHostIsWhatTheRowSays() {
        assertEquals("zomato.com", OriginAccess.host("https://www.zomato.com/bangalore/toit"))
        assertEquals("news.example.org", OriginAccess.host("http://news.example.org"))
        assertNull(OriginAccess.host("javascript:alert(1)"))
        assertNull(OriginAccess.host(null))
    }

    @Test fun anAppNameIsCleanedAndFallsBackToWhatWasRecorded() {
        assertEquals("WhatsApp", OriginAccess.appName(app, "WhatsApp"))
        assertEquals("com.not.installed", OriginAccess.appName(app, "com.not.installed"))
        assertEquals("Evil Notes", OriginAccess.appName(app, "Evil\u202E Notes"))
        assertNull(OriginAccess.appName(app, null))
        assertNull(OriginAccess.appName(app, " "))
    }
}
