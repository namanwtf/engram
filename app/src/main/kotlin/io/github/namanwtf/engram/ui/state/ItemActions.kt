package io.github.namanwtf.engram.ui.state

import androidx.compose.ui.graphics.ImageBitmap
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.voice.TranscribeProgress
import kotlinx.coroutines.flow.StateFlow

/** What the item screen can do. [ItemModel] does it on the memory; the screenshot tests pass a stand-in. */
interface ItemActions {
    /** Items whose pictures are being read right now. */
    val reading: StateFlow<Set<String>>
    /** Voice notes being transcribed now, with how far each has got. */
    val transcribing: StateFlow<Map<String, TranscribeProgress>>

    fun retry()
    fun readTextNow(id: String)
    /** "Keep this image" on a screenshot ([keep] false: it may be offered for removal again once old). */
    fun keepImage(id: String, keep: Boolean) {}
    fun transcribeNow(id: String)
    fun correctTranscript(id: String, text: String)
    /** The decrypted bytes of an attachment, in memory only. Null when locked or gone. */
    suspend fun audio(attachmentId: String): ByteArray?
    /** A picture of the item, decoded no larger than [maxPx] on its long side. Null when locked, gone or not a picture. */
    suspend fun picture(attachmentId: String, maxPx: Int): ImageBitmap?
    fun confirmExtraction(e: StoredExtraction)
    fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>)
    fun restoreExtraction(e: StoredExtraction)
    fun rejectLink(l: Link)
    fun setCommitmentState(id: String, state: String)
    fun renameEntity(entityId: String, name: String)
    fun setSensitivity(id: String, s: Sensitivity)
    fun clearDue(id: String)
    /** The edit sheet: the person's title, one-line summary and text (D103: a title or summary they write is never replaced). */
    fun saveEdit(item: Item, title: String, summary: String, text: String)
    /** [then] runs only when the item was really forgotten. */
    fun forget(id: String, then: () -> Unit)
    /** "Remind me" at [at] (epoch ms), D104. */
    fun remind(item: Item, at: Long)
    fun cancelReminder(item: Item)
    /** "Add to calendar": the system's new-event screen, filled in; nothing is written by Engram. */
    fun addToCalendar(title: String, startMs: Long?)
    fun openLink(url: String)
    fun share(text: String)
    /** "Open in Atom" (D116): [text] to Atom's share screen in [packageName]. */
    fun openInAtom(item: Item, packageName: String, text: String) {}

    /** "Remind me" needs Android's notification permission first: why (EXPLAIN), or where to allow it (SETTINGS). */
    val notifyPrompt: StateFlow<NotifyPrompt?>
    fun notifyContinue()
    fun notifyDismiss()
}

enum class NotifyPrompt { EXPLAIN, SETTINGS }
