package io.github.namanwtf.engram.capture

import android.app.Activity
import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.OriginRules

/**
 * The share sheet target. It has no screen: it hands what was shared to a worker thread, which seals it into the inbox, and closes at
 * once, so it works while Engram is locked and costs the sender nothing. Shared text is stored as data only; nothing in it is ever
 * treated as an instruction. Anyone can send to this component, so it is strict: content:// only, small, few, and never on the
 * main thread.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContext = applicationContext
        val shared = intent
        val resolver = contentResolver
        val sender = sender() // asked now, while this activity is the one Android started
        Thread {
            val outcome = try { handle(appContext, resolver, shared, sender) } catch (_: Throwable) { Capturer.Outcome.Failed("error") }
            Handler(Looper.getMainLooper()).post { Capturer.toast(appContext, outcome) }
        }.start()
        finish()
    }

    private fun handle(context: android.content.Context, resolver: ContentResolver, intent: Intent, sender: String?): Capturer.Outcome {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(MAX_TEXT)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().take(200)
        val attachments = ArrayList<Blob>()
        var total = 0L
        var file: Pair<Uri, String?>? = null
        for (uri in streams(intent)) {
            val blob = read(resolver, uri, MAX_TOTAL_BYTES - total) ?: continue
            total += blob.bytes.size
            attachments += blob
            // where the first file lives, to open it there again (D426); a photo or video of the gallery is the person's own, kept by reference in a later step
            if (file == null && !OriginRules.isGallery(uri.toString())) file = uri to displayName(resolver, uri)
        }
        // kept open for later only when the sender allowed it for good; most shares allow it for this moment only
        file?.first?.let { u -> runCatching { resolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        if (text.isBlank() && attachments.isEmpty()) return Capturer.Outcome.Failed("empty")
        val isImage = attachments.any { it.mime.startsWith("image/") }
        val kind = when {
            isImage -> ItemKind.PHOTO
            text.startsWith("http://") || text.startsWith("https://") -> ItemKind.WEB
            else -> ItemKind.NOTE
        }
        return Capturer.submit(
            context,
            NewCapture(
                source = CaptureSource.SHARE, kind = kind, text = text, title = subject, createdAt = Capturer.now(),
                // no label for the sender: the referrer can be set by the caller, so it is not evidence of anything
                attachments = attachments.map { NewAttachment(if (it.mime.startsWith("image/")) "image" else "file", it.mime, it.bytes) },
                actor = "share",
                // the sender, only when Android vouches for it (it chose to share who it is, Android 14 and later), and the file's place
                origin = NewOrigin(fileUri = file?.first?.toString(), fileName = file?.second, app = sender),
            ),
        )
    }

    /** The app that sent this, as Android itself knows it: only when that app chose to share who it is (Android 14 and later). */
    private fun sender(): String? = if (Build.VERSION.SDK_INT >= 34) runCatching { launchedFromPackage }.getOrNull() else null

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
    }.getOrNull()

    private class Blob(val mime: String, val bytes: ByteArray)

    private fun streams(intent: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
        }
        val clip: ClipData? = intent.clipData
        if (clip != null) for (i in 0 until minOf(clip.itemCount, MAX_FILES)) clip.getItemAt(i).uri?.let { out += it }
        // only content:// (a provider the sender grants us); file:// would let a sender point at this app's own files
        return out.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.take(MAX_FILES)
    }

    private fun read(resolver: ContentResolver, uri: Uri, budget: Long): Blob? = try {
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val limit = minOf(budget, MAX_BYTES.toLong()).toInt()
        val bytes = if (limit <= 0) null else resolver.openInputStream(uri)?.use { readLimited(it, limit) }
        if (bytes == null || bytes.isEmpty()) null else Blob(mime, bytes)
    } catch (_: Throwable) { null }

    private companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 24L * 1024 * 1024
        const val MAX_FILES = 10
        const val MAX_TEXT = 100_000
    }
}
