package io.github.namanwtf.engram.ui.state

import androidx.compose.ui.graphics.ImageBitmap
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.NoteType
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

    // a person this capture mentions (D341): what their page offered, now under "Why Engram noticed this"
    /** "About someone else": this capture's mention of [personId] moves to [name]. */
    fun personIsSomeoneElse(personId: String, itemId: String, name: String) {}
    /** "This is not a person": hidden, and never made again. The captures that mention them stay. */
    fun notAPerson(personId: String) {}
    /** "Forget this person", and with [withItems] every capture that mentions them. */
    fun forgetPerson(personId: String, withItems: Boolean) {}
    /** How many captures "Forget this person" with its switch on would forget; null while it cannot be read (locked). */
    suspend fun capturesOf(personId: String): Int? = null
    fun setSensitivity(id: String, s: Sensitivity)
    /** "Pin" and "Unpin" on the Note screen (D419): the note comes first on the Memory screen. Nothing else reads a pin yet. */
    fun setPinned(id: String, pinned: Boolean) {}
    /** The type the person picked on the Note screen (D425): theirs from then on. Never a call's or a place's. */
    fun setType(id: String, type: NoteType) {}
    fun clearDue(id: String)
    /** The edit sheet: the person's title, one-line summary and text (D103: a title or summary they write is never replaced). */
    fun saveEdit(item: Item, title: String, summary: String, text: String)
    /** [then] runs only when the item was really forgotten. */
    fun forget(id: String, then: () -> Unit)
    /** "Add to calendar": the system's new-event screen, filled in; nothing is written by Engram. */
    fun addToCalendar(title: String, startMs: Long?)
    fun openLink(url: String)
    /** "Open where it came from" on the Note screen (D426): the web address, file or calendar event the note came from. */
    fun openOrigin(o: Origin) {}
    fun share(text: String)
    /** "Open in Atom" (D116): [text] to Atom's share screen in [packageName]. */
    fun openInAtom(item: Item, packageName: String, text: String) {}

    // note links the person makes by hand (D453)
    /** "Link a note": the person links [toId] from [fromId]; a backlink appears on [toId]. Ignored for a call, a stay, a local-only note or a missing one. */
    fun linkNote(fromId: String, toId: String) {}
    /** Removes a link the person made from [fromId] to [toId]. */
    fun unlinkNote(fromId: String, toId: String) {}
    /** Notes the person could link from [itemId]: a search by [query] (the most recent when blank), never itself, a call, a stay, an archived note or one already linked. */
    suspend fun linkCandidates(itemId: String, query: String): List<Item> = emptyList()

    // the to-dos of the capture (D281, D282)
    /** "+ Add a to-do": [what], written by hand on [itemId]. */
    fun addTodo(itemId: String, what: String) {}
    /** The circle of an open to-do: ticked off, with Undo on the message right after. */
    fun tickTodo(c: Commitment) {}
    /** The circle of a ticked-off to-do: open again. */
    fun reopenTodo(c: Commitment) {}
    /** A tap on its words: new words for it. */
    fun editTodo(c: Commitment, what: String) {}
    /** "Delete" in its menu: a hand-written one is deleted, a found one is "not a to-do" and does not come back. */
    fun deleteTodo(c: Commitment) {}
}
