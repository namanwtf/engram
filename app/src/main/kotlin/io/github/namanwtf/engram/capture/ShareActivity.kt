package io.github.namanwtf.engram.capture

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture

/**
 * The share sheet target. It has no screen: it seals what was shared into the inbox and closes, so it works while Engram is locked and
 * takes well under a second. Shared text is stored as data only; nothing in it is ever treated as an instruction.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = intent
        val outcome = try { handle(intent) } catch (e: Exception) { Capturer.Outcome.Failed(e.javaClass.simpleName) }
        Capturer.toast(this, outcome)
        finish()
    }

    private fun handle(intent: Intent): Capturer.Outcome {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        val uris = streams(intent)
        // the app that shared it, when it says so (Android 14+ and some apps); never trusted for anything but a label
        val from = referrer?.host?.takeIf { it.isNotBlank() && it != packageName }

        val attachments = uris.mapNotNull { read(it) }
        if (text.isBlank() && attachments.isEmpty()) return Capturer.Outcome.Failed("empty")
        val isImage = attachments.any { it.mime.startsWith("image/") }
        val kind = when {
            isImage -> ItemKind.PHOTO
            text.startsWith("http://") || text.startsWith("https://") -> ItemKind.WEB
            else -> ItemKind.NOTE
        }
        return Capturer.submit(
            this,
            NewCapture(
                source = CaptureSource.SHARE, kind = kind, text = text, title = subject, createdAt = Capturer.now(),
                app = from, attachments = attachments.map { NewAttachment(if (it.mime.startsWith("image/")) "image" else "file", it.mime, it.bytes) },
                actor = "share",
            ),
        )
    }

    private class Blob(val mime: String, val bytes: ByteArray)

    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { out += it }
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { out += it }
        }
        val clip: ClipData? = intent.clipData
        if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { out += it }
        return out.take(MAX_FILES)
    }

    private fun read(uri: Uri): Blob? = try {
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        val bytes = contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_BYTES) }
        if (bytes == null || bytes.isEmpty()) null else Blob(mime, bytes)
    } catch (_: Exception) { null }

    private companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        const val MAX_FILES = 10
    }
}
