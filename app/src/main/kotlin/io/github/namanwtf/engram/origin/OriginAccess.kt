package io.github.namanwtf.engram.origin

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import io.github.namanwtf.engram.core.link.LinkDisplay
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules
import java.io.FileNotFoundException

/** What the Note screen can say about where a note's thing lives (D426). */
enum class OriginState {
    /** A web address: opened by the app for links; Engram has no network, so it cannot check whether it is still there. */
    WEB,
    /** On this phone, and Engram checked it is there. */
    PRESENT,
    /** On this phone no longer: deleted or moved (or the app that kept it is gone). */
    GONE,
    /** Still on the phone maybe, but Engram is no longer allowed to open it (a file shared for that moment only). */
    UNREACHABLE,
    /** On this phone, but Engram may not look (no calendar access now): offered to open, nothing said about it. */
    UNKNOWN,
    /** Only the app and the time: nothing to open. */
    NONE,
}

/**
 * Opening a note's origin and checking it is still there (D426). Opening is an ACTION_VIEW of the address the origin holds, never a
 * fetch: Engram has no network permission. Checking is one look on this phone, for the note on screen only, with access Engram already
 * has (a file's own grant; the calendar's while that source is on); no new permission.
 */
object OriginAccess {
    /** The intent that opens [o] where it lives, or null when it has nowhere to open (only an app and a time) or its address is not one to hand out. */
    fun viewIntent(o: Origin): Intent? = when (o.kind) {
        // the scheme in lower case: isWeb takes "HTTPS://", but an app's intent filter matches the scheme as written (D431)
        OriginKind.WEB -> o.url?.takeIf { OriginRules.isWeb(it) }?.let { Intent(Intent.ACTION_VIEW, it.toUri().normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE) }
        OriginKind.FILE -> o.location?.takeIf { OriginRules.isFileUri(it) && !OriginRules.isGallery(it) }?.let {
            Intent(Intent.ACTION_VIEW, it.toUri()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        OriginKind.CALENDAR -> o.location?.takeIf { OriginRules.isEventId(it) }?.let {
            Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, it.toLong()))
        }
        OriginKind.APP, OriginKind.GALLERY -> null
    }

    /**
     * Gives back the lasting read grant Engram may hold for each shared file in [uris] (taken at share when the sender allowed it), once
     * no note comes from it any more (D426). A file Engram holds no grant for is skipped. Only read grants on content addresses.
     */
    fun release(context: Context, uris: List<String>) {
        for (u in uris) {
            if (!OriginRules.isFileUri(u)) continue
            runCatching { context.contentResolver.releasePersistableUriPermission(u.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    /** Whether [o] is still where it was, as far as Engram can tell from this phone. Blocking: call it off the main thread. */
    fun check(context: Context, o: Origin): OriginState = when (o.kind) {
        OriginKind.WEB -> OriginState.WEB
        OriginKind.FILE -> o.location?.takeIf { OriginRules.isFileUri(it) }?.let { checkFile(context, it.toUri()) } ?: OriginState.NONE
        OriginKind.CALENDAR -> o.location?.takeIf { OriginRules.isEventId(it) }?.let { checkEvent(context, it.toLong()) } ?: OriginState.NONE
        OriginKind.APP, OriginKind.GALLERY -> OriginState.NONE
    }

    private fun checkFile(context: Context, uri: Uri): OriginState = try {
        // no provider answers (its app is gone), or it has no such file: gone
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) OriginState.PRESENT else OriginState.GONE
        } ?: OriginState.GONE
    } catch (_: SecurityException) {
        OriginState.UNREACHABLE
    } catch (_: FileNotFoundException) {
        OriginState.GONE
    } catch (_: IllegalArgumentException) {
        OriginState.GONE // a provider that no longer knows the address
    } catch (_: Exception) {
        OriginState.UNREACHABLE
    }

    private fun checkEvent(context: Context, id: Long): OriginState {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return OriginState.UNKNOWN
        return try {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI, arrayOf(CalendarContract.Events._ID),
                "${CalendarContract.Events._ID} = ? AND ${CalendarContract.Events.DELETED} = 0", arrayOf(id.toString()), null,
            )?.use { c -> if (c.moveToFirst()) OriginState.PRESENT else OriginState.GONE } ?: OriginState.UNKNOWN
        } catch (_: Exception) {
            OriginState.UNKNOWN
        }
    }

    /** The site a web address opens, to say on the row ("opens example.com"): its host without "www.", shown as text only; null when it has none. */
    fun host(url: String?): String? {
        val h = url?.takeIf { OriginRules.isWeb(it) }?.let { runCatching { it.toUri().host }.getOrNull() }?.removePrefix("www.")
        return h?.takeIf { it.isNotBlank() }?.let { LinkDisplay.safeLabel(it, fallback = it, maxChars = 60) }
    }

    /**
     * The name to show for the app an origin names: its label when it is a package Android lets Engram see, else what Engram was told (a
     * screenshot's file name gives the app's own name). Blocking.
     */
    fun appName(context: Context, app: String?): String? {
        if (app.isNullOrBlank()) return null
        val label = if (' ' in app || '.' !in app) null
        else runCatching { context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString() } }.getOrNull()
        // an app's label is the app's own words: shown as text only, cleaned of controls and direction marks, and short
        return LinkDisplay.safeLabel(label, fallback = LinkDisplay.safeLabel(app, fallback = app))
    }
}
