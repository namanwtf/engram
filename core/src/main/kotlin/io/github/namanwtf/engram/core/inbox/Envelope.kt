package io.github.namanwtf.engram.core.inbox

import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.NewSession
import io.github.namanwtf.engram.core.model.NewTodo
import io.github.namanwtf.engram.core.model.TodoDone
import io.github.namanwtf.engram.core.model.SensitiveClass
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.util.Collections
import java.nio.ByteBuffer

@Serializable
private data class AttachmentHeader(val kind: String, val mime: String, val size: Int)

@Serializable
private data class EventHeader(
    val calendarId: String,
    val eventId: Long,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val attendees: List<String> = emptyList(),
)

/** A fact sent while locked (D439); its fields are those of [NewFact], checked again when it is filed. */
@Serializable
private data class FactHeader(
    val text: String,
    val type: String = "fact",
    val about: String? = null,
    val validFrom: Long? = null,
    val validTo: Long? = null,
    val supersedes: List<String> = emptyList(),
    val confidence: Double? = null,
    val source: String? = null,
    val origin: String = "extracted",
    val sensitive: String? = null,
    val author: String,
    val canSupersede: Boolean = false,
    val at: Long,
)

/** A to-do sent while locked (D441); its fields are those of [NewTodo], checked again when it is filed. */
@Serializable
private data class TodoHeader(
    val text: String,
    val due: Long? = null,
    val remindAt: Long? = null,
    val label: String,
    val noteId: String? = null,
    val people: List<String> = emptyList(),
    val author: String,
    val readable: List<String> = emptyList(),
    val at: Long,
)

/** A session sent while locked (D441); its fields are those of [NewSession]. */
@Serializable
private data class SessionHeader(
    val label: String,
    val task: String,
    val outcome: String,
    val decided: List<String> = emptyList(),
    val learned: List<String> = emptyList(),
    val todo: List<String> = emptyList(),
    val at: Long,
    val workId: String? = null,
    val author: String,
)

/** A to-do ticked off while locked (D441). */
@Serializable
private data class TodoDoneHeader(val id: String, val author: String, val at: Long)

@Serializable
private data class OriginHeader(val fileUri: String? = null, val fileName: String? = null, val app: String? = null)

@Serializable
private data class Header(
    val v: Int = 1,
    val source: String,
    val kind: String,
    val text: String = "",
    val title: String = "",
    val createdAt: Long,
    val sensitivity: String? = null,
    val direction: String = "self",
    val sender: String? = null,
    val app: String? = null,
    val thread: String? = null,
    val dueAt: Long? = null,
    val people: List<String> = emptyList(),
    val actor: String = "user",
    val attachments: List<AttachmentHeader> = emptyList(),
    // optional fields added later: an older reader ignores them, a missing one reads as null
    val sourceKey: String? = null,
    val event: EventHeader? = null,
    /** The source key of the screenshot a note or voice note was written for (D320). */
    val attachTo: String? = null,
    /** What the source said about where the thing lives (D426); checked again by the store. */
    val origin: OriginHeader? = null,
    /** A fact to remember instead of a note to keep (D439). */
    val fact: FactHeader? = null,
    /** A to-do, a session or a tick from another app instead of a note to keep (D441). */
    val todo: TodoHeader? = null,
    val session: SessionHeader? = null,
    val todoDone: TodoDoneHeader? = null,
)

/**
 * A capture on its way into the memory while Engram is locked. Wire format (before sealing):
 * `[4 bytes: header length][header JSON][attachment 0 bytes][attachment 1 bytes]...`, then sealed with [SealedBox] to the inbox
 * public key. Anything that can write a file can add an envelope; only an unlocked Engram can open one.
 */
object Envelope {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    const val MAX_ATTACHMENT = 32 * 1024 * 1024
    /** The largest sealed envelope an inbox accepts. A 10-minute voice note (19.2 MB of WAV) fits in one envelope with room to spare. */
    const val MAX_SEALED_BYTES = 64L * 1024 * 1024

    private fun headerBytes(c: NewCapture): ByteArray {
        val header = Header(
            source = c.source.wire, kind = c.kind.wire, text = c.text, title = c.title, createdAt = c.createdAt,
            sensitivity = c.sensitivity?.wire, direction = c.direction.name.lowercase(), sender = c.sender, app = c.app, thread = c.thread,
            dueAt = c.dueAt, people = c.people, actor = c.actor,
            attachments = c.attachments.map { AttachmentHeader(it.kind, it.mime, it.bytes.size) },
            sourceKey = c.sourceKey,
            event = c.event?.let { EventHeader(it.calendarId, it.eventId, it.start, it.end, it.allDay, it.location, it.attendees) },
            attachTo = c.attachTo,
            origin = c.origin?.let { OriginHeader(it.fileUri, it.fileName, it.app) },
            fact = c.fact?.let { FactHeader(it.text, it.type.wire, it.about, it.validFrom, it.validTo, it.supersedes, it.confidence, it.source,
                it.origin.wire, it.sensitive?.wire, it.author, it.canSupersede, it.at) },
            todo = c.todo?.let { TodoHeader(it.text, it.due, it.remindAt, it.label, it.noteId, it.people, it.author, it.readable.map { r -> r.wire }.sorted(), it.at) },
            session = c.session?.let { SessionHeader(it.label, it.task, it.outcome, it.decided, it.learned, it.todo, it.at, it.workId, it.author) },
            todoDone = c.todoDone?.let { TodoDoneHeader(it.id, it.author, it.at) },
        )
        return json.encodeToString(header).toByteArray(Charsets.UTF_8)
    }

    /** The wire form as a stream over the capture's own arrays: the attachments are not copied. */
    fun encodeStream(c: NewCapture): InputStream {
        val h = headerBytes(c)
        val parts = listOf<InputStream>(ByteArrayInputStream(ByteBuffer.allocate(4).putInt(h.size).array() + h)) + c.attachments.map { ByteArrayInputStream(it.bytes) }
        return SequenceInputStream(Collections.enumeration(parts))
    }

    fun encodedSize(c: NewCapture): Long = 4L + headerBytes(c).size + c.attachments.sumOf { it.bytes.size.toLong() }

    fun encode(c: NewCapture): ByteArray {
        val h = headerBytes(c)
        val out = ByteArrayOutputStream(h.size + 4 + c.attachments.sumOf { it.bytes.size })
        out.write(ByteBuffer.allocate(4).putInt(h.size).array())
        out.write(h)
        c.attachments.forEach { out.write(it.bytes) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): NewCapture {
        val p = Parser(headerOnly = false, maxPlain = bytes.size.toLong())
        p.write(bytes)
        return p.result()
    }

    private fun toCapture(h: Header, atts: List<NewAttachment>) = NewCapture(
        source = CaptureSource.parse(h.source), kind = ItemKind.parse(h.kind), text = h.text, title = h.title, createdAt = h.createdAt,
        sensitivity = h.sensitivity?.let { Sensitivity.parse(it) },
        direction = Direction.entries.firstOrNull { it.name.equals(h.direction, true) } ?: Direction.SELF,
        sender = h.sender, app = h.app, thread = h.thread, dueAt = h.dueAt, people = h.people, attachments = atts, actor = h.actor,
        sourceKey = h.sourceKey,
        event = h.event?.let { EventDetails(it.calendarId, it.eventId, it.start, it.end, it.allDay, it.location, it.attendees) },
        attachTo = h.attachTo,
        origin = h.origin?.let { NewOrigin(it.fileUri, it.fileName, it.app) },
        fact = h.fact?.let { f ->
            // a type, origin or class this build does not know is damage, never read as a default
            NewFact(
                text = f.text, type = FactType.parse(f.type) ?: throw CryptoException("bad fact type"), about = f.about, validFrom = f.validFrom,
                validTo = f.validTo, supersedes = f.supersedes, confidence = f.confidence, source = f.source,
                origin = FactOrigin.parse(f.origin) ?: throw CryptoException("bad fact origin"),
                sensitive = f.sensitive?.let { SensitiveClass.parse(it) ?: throw CryptoException("bad fact class") },
                author = f.author, canSupersede = f.canSupersede, at = f.at,
            )
        },
        todo = h.todo?.let { t ->
            // a class this build does not know is damage, never read as one it may read
            NewTodo(t.text, t.due, t.remindAt, t.label, t.noteId, t.people, t.author,
                t.readable.map { r -> Sensitivity.entries.firstOrNull { it.wire == r } ?: throw CryptoException("bad class") }.toSet(), t.at)
        },
        session = h.session?.let { NewSession(it.label, it.task, it.outcome, it.decided, it.learned, it.todo, it.at, it.workId, it.author) },
        todoDone = h.todoDone?.let { TodoDone(it.id, it.author, it.at) },
    )

    fun seal(inboxPublic: ByteArray, c: NewCapture): ByteArray = SealedBox.seal(inboxPublic, encode(c))

    /** Seals [c] straight into [out]; nothing but the header is copied. */
    fun sealTo(inboxPublic: ByteArray, c: NewCapture, out: OutputStream) = SealedBox.seal(inboxPublic, encodeStream(c), out)

    /** The exact size of what [sealTo] writes. */
    fun sealedSize(c: NewCapture): Long = SealedBox.sealedSize(encodedSize(c))

    fun open(inboxPrivate: ByteArray, inboxPublic: ByteArray, sealed: ByteArray): NewCapture =
        open(inboxPrivate, inboxPublic, ByteArrayInputStream(sealed), sealed.size.toLong())

    /**
     * Opens an envelope from a stream. The decrypted bytes go straight into one array per attachment (allocated from the header), so a
     * 10-minute voice note is held once, not three or four times. A failure zeroes whatever was already decrypted. [sealedLength] is
     * the length of the sealed file when it is known: the sizes the header claims must fit in it before anything is allocated, so a
     * small envelope cannot make the parser allocate hundreds of megabytes.
     */
    fun open(inboxPrivate: ByteArray, inboxPublic: ByteArray, input: InputStream, sealedLength: Long = Long.MAX_VALUE): NewCapture {
        val p = Parser(headerOnly = false, maxPlain = sealedLength)
        try {
            SealedBox.open(inboxPrivate, inboxPublic, input, p)
            return p.result()
        } catch (t: Throwable) {
            p.wipe()
            throw t
        }
    }

    /**
     * The capture source of an envelope, read from its first authenticated bytes without decrypting the attachments. Used to find the
     * envelopes of one source for "forget". (A later chunk is not checked, so this says nothing about whether the rest is intact.)
     */
    fun peekSource(inboxPrivate: ByteArray, inboxPublic: ByteArray, input: InputStream): CaptureSource {
        val p = Parser(headerOnly = true)
        try {
            SealedBox.open(inboxPrivate, inboxPublic, input, p)
        } catch (_: HeaderRead) { }
        return CaptureSource.parse((p.header ?: throw CryptoException("bad envelope header")).source)
    }

    private class HeaderRead : RuntimeException(null, null, false, false)

    /** Takes the decrypted stream as it is written and splits it into the header and one exact array per attachment. */
    private class Parser(private val headerOnly: Boolean, private val maxPlain: Long = Long.MAX_VALUE) : OutputStream() {
        private val len = ByteArray(4)
        private var lenRead = 0
        private var headerLen = -1
        private var headerBuf: ByteArrayOutputStream? = null
        var header: Header? = null
            private set
        private var arrays: List<ByteArray> = emptyList()
        private var att = 0
        private var pos = 0

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, n: Int) {
            var o = off; var left = n
            while (left > 0) {
                when {
                    lenRead < 4 -> {
                        len[lenRead++] = b[o++]; left--
                        if (lenRead == 4) {
                            headerLen = ByteBuffer.wrap(len).int
                            if (headerLen <= 0 || headerLen > MAX_SEALED_BYTES) throw CryptoException("bad envelope header")
                            headerBuf = ByteArrayOutputStream(minOf(headerLen, 64 * 1024))
                        }
                    }
                    header == null -> {
                        val hb = headerBuf!!
                        val take = minOf(left, headerLen - hb.size())
                        hb.write(b, o, take); o += take; left -= take
                        if (hb.size() == headerLen) startAttachments(hb.toByteArray())
                    }
                    att < arrays.size -> {
                        val a = arrays[att]
                        val take = minOf(left, a.size - pos)
                        System.arraycopy(b, o, a, pos, take); o += take; left -= take; pos += take
                        if (pos == a.size) { att++; pos = 0 }
                    }
                    else -> return // bytes after the last attachment are ignored, as they always were
                }
            }
        }

        private fun startAttachments(bytes: ByteArray) {
            headerBuf = null
            val h = try { json.decodeFromString<Header>(String(bytes, Charsets.UTF_8)) } catch (e: Exception) { throw CryptoException("bad envelope header", e) }
            if (h.v != 1) throw CryptoException("unknown envelope version ${h.v}")
            var total = 0L
            for (a in h.attachments) {
                if (a.size < 0 || a.size > MAX_ATTACHMENT) throw CryptoException("bad attachment size")
                total += a.size
            }
            if (total > MAX_SEALED_BYTES) throw CryptoException("bad attachment size")
            // the plaintext is never longer than what holds it: claims beyond the rest of the file are refused before allocating
            if (4L + headerLen + total > maxPlain) throw CryptoException("attachment sizes exceed the envelope")
            header = h
            if (headerOnly) throw HeaderRead()
            arrays = h.attachments.map { ByteArray(it.size) }
            while (att < arrays.size && arrays[att].isEmpty()) att++
        }

        fun result(): NewCapture {
            if (lenRead < 4) throw CryptoException("envelope too short")
            val h = header ?: throw CryptoException("bad envelope header")
            if (att < arrays.size) throw CryptoException("bad attachment size")
            return toCapture(h, h.attachments.mapIndexed { i, a -> NewAttachment(a.kind, a.mime, arrays[i]) })
        }

        fun wipe() { arrays.forEach { it.fill(0) } }
    }
}
